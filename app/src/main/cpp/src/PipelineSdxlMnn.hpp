#ifndef PIPELINESDXLMNN_HPP
#define PIPELINESDXLMNN_HPP

#include <array>
#include <filesystem>
#include <fstream>
#include "PipelineSdxl.hpp"

// FancyAi SDXL MNN package: dynamic UNet context, dual CLIP, and fixed
// 640px (default) or 1024px VAEs. The shared Pipeline owns tiling/scheduling.
class PipelineSdxlMnn : public PipelineSdxl {
 public:
  using PipelineSdxl::PipelineSdxl;

  bool initialize() override {
    std::ifstream tile_file(model_dir_ + "/vae_tile_size.txt");
    // A failed extraction zeroes the target since C++11, so parse into a
    // scratch value and keep the default when the file is empty or garbage.
    int tile_pixels = 0;
    if (tile_file >> tile_pixels && tile_pixels > 0) tile_pixels_ = tile_pixels;
    // Easel: on Tensor G4 (Mali-G715) the OpenCL SDXL UNet fails with CL error -36
    // (queue lost) and kills the engine, so SDXL runs on CPU unless a "gpu_ok" file
    // is put in the model folder.
    // Easel 1.98: SDXL on the graphics chip does not work on the Pixel 9 Pro XL (Tensor G4, Mali): the 1.89/1.90 speed
    // test gave all-zero output, OpenCL error -36 on every operation, and a crash on the second step. Some ready-made
    // packages (for example the WaiIllustrious zip) carry a "gpu_ok" file, which made the engine try the graphics chip
    // and crash. Only Easel's own marker "gpu_ok_easel" (written after a passing test) turns the graphics chip on now.
    gpu_ok_ = std::ifstream(model_dir_ + "/gpu_ok_easel").good();
    if (!lowram_) loadClipsIfNeeded();
    return true;
  }

  bool supportsImg2Img() const override { return !vae_encoder_path_.empty(); }

  void setSdxlUnetWeight(const std::string &w) override {
    if (w == unet_weight_) return;
    unet_weight_ = w;
    nets_[0].reset();   // next step reloads the UNet with the new weights
    mnn_unet_tokens_ = 0;
  }

 protected:
  int vaeTilePixelSize() const override { return tile_pixels_; }

  void beginDenoise(const GenerationRequest &req) override {
    const int tokens = text_encoder_.contextLength(req.prompt, req.negative_prompt);
    // The session is resized once at load and the model is released right
    // after, so a live UNet can only serve the context length and backend it
    // was built for. Everything else reuses it: beginDenoise runs once per
    // request and twice per ultrafix pass, and a rebuild costs a multi-GB
    // reload.
    const bool gpu = req.use_opencl && gpu_ok_;
    // Easel 1.75: pose control (T2I-Adapter). The request carries a skeleton picture and the adapter folder; the model
    // folder must hold unet_t2i.mnn (the same UNet graph with four more inputs). The adapter runs once per picture.
    adapter_on_ = false;
    const std::string t2i_unet = model_dir_ + "/unet_t2i.mnn";
    const std::string t2i_model = req.control_dir + "/t2i_pose.mnn";
    g_easel_pose_status.clear();
    if (req.controlnet && !req.control_dir.empty() && std::ifstream(t2i_model).good()) {
      // the graph with the adapter inputs is made from this model's own unet.mnn, once
      try {
        std::error_code ec;
        const bool stale = !std::filesystem::exists(t2i_unet) ||
            std::filesystem::last_write_time(t2i_unet, ec) < std::filesystem::last_write_time(unet_path_, ec);
        if (stale && g_easel_make_t2i) { g_easel_make_t2i(unet_path_, t2i_unet); std::cout << "Pose: made " << t2i_unet << std::endl; }
      } catch (const std::exception &e) { g_easel_pose_status = std::string("not used: this model's graph could not take the pose inputs (") + e.what() + ")"; }
      if (!g_easel_pose_status.empty()) {}
      else if (!std::ifstream(t2i_unet).good()) g_easel_pose_status = "not used: no pose graph for this model";
      else if (req.control_image.size() != (size_t)3 * 1024 * 1024) g_easel_pose_status = "not used: the repaint is not 1024x1024";
      else {
        try { runAdapter(req, t2i_model); adapter_on_ = true; g_easel_pose_status = "held"; }
        catch (const std::exception &e) { g_easel_pose_status = std::string("not used: the pose adapter failed (") + e.what() + ")"; }
      }
      std::cout << "Pose: " << g_easel_pose_status << std::endl;
    }
    adapter_scale_ = req.control_scale;
    adapter_tmin_ = 1000.f * (1.f - std::min(1.f, std::max(0.f, req.control_end)));
    const bool t2i = adapter_on_;
    if (nets_[0] && mnn_unet_tokens_ == tokens && mnn_unet_opencl_ == gpu && mnn_unet_t2i_ == t2i) return;
    nets_[0].reset();
    mnn_unet_t2i_ = t2i;
    if (t2i) std::cout << "Pose: UNet with adapter inputs, scale " << adapter_scale_ << std::endl;
    auto &net = loadStage(0, t2i ? t2i_unet : unet_path_, req);
    auto context = net.getSessionInput(sessions_[0], "encoder_hidden_states");
    net.resizeTensor(context, {1, tokens, 2048});
    net.resizeSession(sessions_[0]);
    if (t2i && net.getSessionInput(sessions_[0], "adapter_0") == nullptr) throw std::runtime_error("the pose graph has no adapter inputs");
    if (gpu) net.updateCacheFile(sessions_[0]);
    net.releaseModel();
    mnn_unet_tokens_ = tokens;
    mnn_unet_opencl_ = gpu;
  }

  void runUnetStep(const GenerationRequest &, const float *latents_batch2,
                   float timestep, bool skip_uncond, Conditioning &cond,
                   float *out_batch2) override {
    auto &net = *nets_[0];
    auto session = sessions_[0];
    const int latent_count = 4 * sample_width * sample_height;
    for (int side = skip_uncond ? 1 : 0; side < 2; ++side) {
      for (const auto &[name, input] : net.getSessionInputAll(session)) {
        MNN::Tensor host(input, MNN::Tensor::CAFFE);
        if (name == "timestamp") {
          host.host<int32_t>()[0] = static_cast<int32_t>(timestep);
        } else {
          const float *source = nullptr;
          if (name == "sample") source = latents_batch2 + side * latent_count;
          else if (name == "encoder_hidden_states") source = side ? cond.posHidden() : cond.negHidden();
          else if (name == "text_embeds") source = side ? cond.posPooled() : cond.negPooled();
          else if (name == "time_ids") source = cond.time_ids.data() + side * 6;
          else if (name.rfind("adapter_", 0) == 0) {
            const int k = name[8] - '0';
            float *dst = host.host<float>(); const size_t n = host.elementSize();
            if (adapter_on_ && k >= 0 && k < 4 && adapter_[k].size() == n && timestep >= adapter_tmin_)
              for (size_t i = 0; i < n; ++i) dst[i] = adapter_[k][i] * adapter_scale_;
            else memset(dst, 0, n * sizeof(float));
            input->copyFromHostTensor(&host);
            continue;
          }
          else throw std::runtime_error(name);
          memcpy(host.host<float>(), source, host.size());
        }
        input->copyFromHostTensor(&host);
      }
      const auto code = net.runSession(session);
      if (code != MNN::NO_ERROR) throw std::runtime_error(std::to_string(code));
      auto output = net.getSessionOutput(session, "output");
      MNN::Tensor host(output, MNN::Tensor::CAFFE);
      output->copyToHostTensor(&host);
      memcpy(out_batch2 + side * latent_count, host.host<float>(), latent_count * sizeof(float));
    }
  }

  void endDenoise() override {
    if (lowram_) nets_[0].reset();
  }

  void vaeEncode(const GenerationRequest &req, const float *image, float *mean,
                 float *std_dev) override {
    // Easel 2.2: the fast encoder (TAESDXL, about 2.4 MB): same contract as the real one (pixels -1..1 in, unscaled
    // latent mean and std out; its std is 0). Checked on the host: through the fast decoder it gives the picture back
    // at the same quality as in torch. About 1 s per 640 px tile instead of 5 to 13 s.
    const std::string fast_path = model_dir_ + "/taesdxl_encoder.mnn";
    const bool fast = req.fast_encode && tile_pixels_ == 640 && std::ifstream(fast_path).good();
    if (nets_[1] && enc_fast_ != fast) nets_[1].reset();
    const bool fresh = !nets_[1];
    auto &net = loadStage(1, fast ? fast_path : vae_encoder_path_, req);
    enc_fast_ = fast;
    if (fast && fresh) std::cout << "VAE: fast encoder (TAESDXL)" << std::endl;
    auto input = net.getSessionInput(sessions_[1], "input");
    MNN::Tensor host(input, MNN::Tensor::CAFFE);
    memcpy(host.host<float>(), image, host.size());
    input->copyFromHostTensor(&host);
    const auto code = net.runSession(sessions_[1]);
    if (code != MNN::NO_ERROR) throw std::runtime_error(std::to_string(code));
    for (const auto &[name, destination] : std::array<std::pair<const char *, float *>, 2>{{
             {"mean", mean}, {"std", std_dev}}}) {
      auto output = net.getSessionOutput(sessions_[1], name);
      MNN::Tensor output_host(output, MNN::Tensor::CAFFE);
      output->copyToHostTensor(&output_host);
      memcpy(destination, output_host.host<float>(), output_host.size());
    }
  }

  void vaeDecode(const GenerationRequest &req, const float *latents,
                 float *pixels) override {
    // Easel 1.62: the fast decoder (TAESDXL, about 2 MB) has the same contract as the real one (latents / scale in,
    // pixels -1..1 out) and is many times quicker. Used when the request asks for it and the file is in the model folder.
    const std::string fast_path = model_dir_ + "/taesdxl_decoder.mnn";
    const bool fast = req.fast_decode && tile_pixels_ == 640 && std::ifstream(fast_path).good();  // the file is made for 640 px tiles
    if (nets_[2] && dec_fast_ != fast) nets_[2].reset();
    const bool fresh = !nets_[2];
    auto &net = loadStage(2, fast ? fast_path : vae_decoder_path_, req);
    dec_fast_ = fast;
    auto input = net.getSessionInput(sessions_[2], "input");
    if (fast && fresh) std::cout << "VAE: fast decoder (TAESDXL)" << std::endl;
    MNN::Tensor host(input, MNN::Tensor::CAFFE);
    memcpy(host.host<float>(), latents, host.size());
    input->copyFromHostTensor(&host);
    const auto code = net.runSession(sessions_[2]);
    if (code != MNN::NO_ERROR) throw std::runtime_error(std::to_string(code));
    auto output = net.getSessionOutput(sessions_[2], "output");
    MNN::Tensor output_host(output, MNN::Tensor::CAFFE);
    output->copyToHostTensor(&output_host);
    memcpy(pixels, output_host.host<float>(), output_host.size());
  }

  void releaseTransientModels() override {
    if (!lowram_) return;
    releaseClips();
    for (auto &net : nets_) net.reset();
  }

 private:
  // Runs the pose adapter once: skeleton picture [3,1024,1024] in 0..1 -> four feature maps kept for the UNet steps.
  void runAdapter(const GenerationRequest &req, const std::string &path) {
    std::unique_ptr<MNN::Interpreter> net(createMnnInterpreterMmap(path.c_str(), path + ".weight"));
    if (!net) throw std::runtime_error("cannot load " + path);
    MNN::ScheduleConfig config; MNN::BackendConfig backend;
    backend.memory = MNN::BackendConfig::Memory_Low; backend.precision = MNN::BackendConfig::Precision_Low;
    config.backendConfig = &backend; config.type = MNN_FORWARD_CPU; config.numThread = 4;
    auto session = net->createSession(config);
    if (!session) throw std::runtime_error("cannot start " + path);
    auto input = net->getSessionInput(session, "control");
    MNN::Tensor host(input, MNN::Tensor::CAFFE);
    if ((size_t)host.elementSize() != req.control_image.size()) throw std::runtime_error("control size");
    memcpy(host.host<float>(), req.control_image.data(), req.control_image.size() * sizeof(float));
    input->copyFromHostTensor(&host);
    const auto code = net->runSession(session);
    if (code != MNN::NO_ERROR) throw std::runtime_error("adapter run " + std::to_string(code));
    const char *names[4] = {"f0", "f1", "f2", "f3"};
    for (int k = 0; k < 4; ++k) {
      auto out = net->getSessionOutput(session, names[k]);
      if (!out) throw std::runtime_error(std::string("adapter output ") + names[k]);
      MNN::Tensor oh(out, MNN::Tensor::CAFFE);
      out->copyToHostTensor(&oh);
      adapter_[k].assign(oh.host<float>(), oh.host<float>() + oh.elementSize());
    }
    std::cout << "Pose: adapter features ready" << std::endl;
  }

  MNN::Interpreter &loadStage(size_t stage, const std::string &path,
                              const GenerationRequest &req) {
    if (nets_[stage]) return *nets_[stage];
    if (lowram_) {
      releaseClips();
      for (size_t i = 0; i < nets_.size(); ++i)
        if (i != stage) nets_[i].reset();
    }
    // The pose graph (unet_t2i.mnn) shares the weights of unet.mnn. Without a name MNN would look for
    // "unet_t2i.mnn.weight", which does not exist (1.77 failed with run error 3 for this reason).
    std::string weight = stage == 0 ? unet_weight_ : std::string();
    if (stage == 0 && weight.empty() && path != unet_path_) weight = unet_path_ + ".weight";
    nets_[stage].reset(createMnnInterpreterMmap(path.c_str(), weight));
    if (!nets_[stage]) throw std::runtime_error(path);
    auto &net = *nets_[stage];
    MNN::ScheduleConfig config;
    MNN::BackendConfig backend;
    backend.memory = MNN::BackendConfig::Memory_Low;
    backend.precision = MNN::BackendConfig::Precision_Low;
    backend.power = MNN::BackendConfig::Power_High;
    config.backendConfig = &backend;
    config.type = stage == 0 && req.use_opencl && gpu_ok_ ? MNN_FORWARD_OPENCL : MNN_FORWARD_CPU;
    config.numThread = 4;
    if (config.type == MNN_FORWARD_OPENCL) {
      config.mode = MNN_GPU_MEMORY_BUFFER | MNN_GPU_TUNING_FAST;
      net.setCacheFile((model_dir_ + "/unet.mnnc").c_str());
    }
    if (stage == 0) net.setSessionMode(MNN::Interpreter::Session_Resize_Defer);
    sessions_[stage] = net.createSession(config);
    if (!sessions_[stage]) throw std::runtime_error(path);
    if (stage != 0) net.releaseModel();
    return net;
  }

  int tile_pixels_ = 640;
  bool dec_fast_ = false;
  bool enc_fast_ = false;
  std::string unet_weight_;
  bool gpu_ok_ = false;
  // Only meaningful while nets_[0] is live; every reset path goes through the
  // null check in beginDenoise.
  int mnn_unet_tokens_ = 0;
  bool mnn_unet_opencl_ = false;
  bool mnn_unet_t2i_ = false;
  bool adapter_on_ = false;
  float adapter_scale_ = 1.f, adapter_tmin_ = 0.f;
  std::array<std::vector<float>, 4> adapter_;
  std::array<std::unique_ptr<MNN::Interpreter>, 3> nets_;
  std::array<MNN::Session *, 3> sessions_{};
};

#endif  // PIPELINESDXLMNN_HPP
