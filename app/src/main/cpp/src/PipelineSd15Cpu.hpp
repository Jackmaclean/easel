#include <filesystem>
#ifndef PIPELINESD15CPU_HPP
#define PIPELINESD15CPU_HPP

#include <MNN/Interpreter.hpp>
#include <memory>
#include <stdexcept>
#include <string>

#include "Config.hpp"
#include "MnnUtils.hpp"
#include "Pipeline.hpp"

// sd15cpu: the whole pipeline runs on MNN (CPU or OpenCL). Nothing stays
// resident between requests -- every stage creates its interpreter from the
// mmap'd model, runs, and releases, keeping idle memory minimal.
class PipelineSd15Cpu : public Pipeline {
 public:
  PipelineSd15Cpu(TextEncoder &text_encoder, const std::string &model_dir,
                  std::string clip_path, std::string unet_path,
                  std::string vae_decoder_path, std::string vae_encoder_path,
                  bool use_v_pred)
      : Pipeline(text_encoder, model_dir, /*sdxl=*/false, use_v_pred),
        clip_path_(std::move(clip_path)),
        unet_path_(std::move(unet_path)),
        vae_decoder_path_(std::move(vae_decoder_path)),
        vae_encoder_path_(std::move(vae_encoder_path)),
        model_dir_cn_(model_dir),
        inpaint_(std::filesystem::exists(model_dir + "/inpaint")) {}

  // Easel: SD 1.5 inpainting checkpoint (converter writes the "inpaint" marker).
  int unetInChannels() const override { return inpaint_ ? 9 : 4; }

  bool initialize() override { return true; }

  bool supportsImg2Img() const override { return !vae_encoder_path_.empty(); }

  // Easel runtime LoRA: use patched weight files instead of the base ones.
  // Empty strings = base weights.
  bool supportsRuntimeLora() const override { return true; }
  std::string loraClipPath() const override { return clip_path_; }
  std::string loraUnetPath() const override { return unet_path_; }
  void setLoraWeights(const std::string &clip_weight, const std::string &unet_weight) override {
    clip_weight_ = clip_weight;
    unet_weight_ = unet_weight;
  }

 protected:
  bool canSkipUncond() const override { return true; }
  bool previewSupported() const override { return false; }
  bool fastPreviewSupported() const override { return true; }
  // The disk prompt cache is keyed by prompt only; a text-encoder LoRA changes
  // the CLIP output, so skip the cache while one is active.
  bool promptCacheSupported() const override { return clip_weight_.empty(); }

  void encodeText(const ProcessedPromptPair &prompts, bool need_negative,
                  bool need_positive, Conditioning &cond) override {
    MNN::Interpreter *interpreter =
        createMnnInterpreterMmap(clip_path_.c_str(), clip_weight_);
    if (!interpreter)
      throw std::runtime_error(
          "Failed to create temporary MNN CLIP interpreter!");

    MnnSessionOptions opts;  // CLIP always runs on CPU
    MNN::Session *session = createMnnSession(interpreter, opts);
    if (!session) {
      delete interpreter;
      throw std::runtime_error("Failed to create temporary MNN CLIP session!");
    }

    auto input = interpreter->getSessionInput(session, "input_embedding");
    interpreter->resizeTensor(input, {1, 77, text_embedding_size});
    interpreter->resizeSession(session);
    interpreter->releaseModel();

    auto run_side = [&](const std::vector<float> &embeddings, float *dst) {
      const size_t chunk_size = 77 * text_embedding_size;
      for (size_t offset = 0; offset < embeddings.size(); offset += chunk_size) {
        memcpy(input->host<float>(), embeddings.data() + offset,
               chunk_size * sizeof(float));
        interpreter->runSession(session);
        auto out = interpreter->getSessionOutput(session, "last_hidden_state");
        memcpy(dst + offset, out->host<float>(), chunk_size * sizeof(float));
      }
    };

    if (need_negative) run_side(prompts.negative_embeddings, cond.negHidden());
    if (need_positive) run_side(prompts.positive_embeddings, cond.posHidden());

    interpreter->releaseSession(session);
    delete interpreter;
  }

  void vaeEncode(const GenerationRequest &req, const float *image, float *mean,
                 float *std_dev) override {
    MNN::Interpreter *interpreter =
        createMnnInterpreterMmap(vae_encoder_path_.c_str());
    if (!interpreter) throw std::runtime_error("Failed MNN VAE Enc create");

    MNN::Session *session =
        createMnnSession(interpreter, sessionOptions(req, "vae_enc_cache"));
    if (!session) {
      delete interpreter;
      throw std::runtime_error("Failed create temp MNN VAE Enc session!");
    }

    auto input = interpreter->getSessionInput(session, "input");
    interpreter->resizeTensor(input, {1, 3, req.height, req.width});
    interpreter->resizeSession(session);
    if (req.use_opencl) interpreter->updateCacheFile(session);
    interpreter->releaseModel();

    auto input_nchw_tensor = new MNN::Tensor(input, MNN::Tensor::CAFFE);
    auto mean_t = interpreter->getSessionOutput(session, "mean");
    auto std_t = interpreter->getSessionOutput(session, "std");
    auto mean_nchw_tensor = new MNN::Tensor(mean_t, MNN::Tensor::CAFFE);
    auto std_nchw_tensor = new MNN::Tensor(std_t, MNN::Tensor::CAFFE);

    size_t image_count = (size_t)3 * req.height * req.width;
    size_t latent_count = (size_t)4 * (req.height / 8) * (req.width / 8);
    memcpy(input_nchw_tensor->host<float>(), image,
           image_count * sizeof(float));
    input->copyFromHostTensor(input_nchw_tensor);
    interpreter->runSession(session);

    mean_t->copyToHostTensor(mean_nchw_tensor);
    std_t->copyToHostTensor(std_nchw_tensor);
    memcpy(mean, mean_nchw_tensor->host<float>(), latent_count * sizeof(float));
    memcpy(std_dev, std_nchw_tensor->host<float>(),
           latent_count * sizeof(float));

    delete input_nchw_tensor;
    delete mean_nchw_tensor;
    delete std_nchw_tensor;

    interpreter->releaseSession(session);
    delete interpreter;
  }

  void beginDenoise(const GenerationRequest &req) override {
    use_cn_ = req.controlnet;
    if (use_cn_) {
      // ControlNet: the unet_cn graph (13 hint inputs) over the same weights
      std::string cn_unet = model_dir_cn_ + "/unet_cn.mnn";
      if (!std::filesystem::exists(cn_unet)) throw std::runtime_error("unet_cn.mnn missing for this model");
      unet_interpreter_ = createMnnInterpreterMmap(cn_unet.c_str(), unet_weight_.empty() ? unet_path_ + ".weight" : unet_weight_);
    } else
    unet_interpreter_ = createMnnInterpreterMmap(unet_path_.c_str(), unet_weight_);
    if (!unet_interpreter_)
      throw std::runtime_error(
          "Failed to create temporary MNN UNET interpreter!");

    unet_interpreter_->setSessionMode(MNN::Interpreter::Session_Resize_Defer);
    if (use_cn_) std::cout << memLine("before ControlNet UNet") << std::endl;
    // ControlNet UNet is a different graph: never share the plain UNet's GPU cache file
    auto uopts = sessionOptions(req, use_cn_ ? (req.unet_low_memory ? "unet_cn_lm_cache" : "unet_cn_cache") : "unet_cache");
    if (use_cn_) { uopts.low_memory = req.unet_low_memory; uopts.winograd = req.unet_winograd; }
    unet_session_ = createMnnSession(unet_interpreter_, uopts);
    if (!unet_session_)
      throw std::runtime_error("Failed to create temporary MNN UNET session!");

    auto samp = unet_interpreter_->getSessionInput(unet_session_, "sample");
    auto ts = unet_interpreter_->getSessionInput(unet_session_, "timestep");
    auto enc = unet_interpreter_->getSessionInput(unet_session_,
                                                  "encoder_hidden_states");

    const int batch = req.cfg == 1.0f ? 1 : 2;
    const int tokens = text_encoder_.contextLength(req.prompt, req.negative_prompt);
    unet_interpreter_->resizeTensor(samp,
                                    {batch, unetInChannels(), req.height / 8, req.width / 8});
    unet_interpreter_->resizeTensor(ts, {1});
    unet_interpreter_->resizeTensor(enc, {batch, tokens, text_embedding_size});
    if (use_cn_) {
      const int lh = req.height / 8, lw = req.width / 8;
      for (int i = 0; i < 13; ++i) {
        auto t = unet_interpreter_->getSessionInput(unet_session_, cnName(i, true).c_str());
        unet_interpreter_->resizeTensor(t, {batch, cnCh(i), lh / cnDiv(i), lw / cnDiv(i)});
      }
      cn_interpreter_ = createMnnInterpreterMmap((req.control_dir + "/controlnet.mnn").c_str());
      if (!cn_interpreter_) throw std::runtime_error("cannot load ControlNet");
      cn_interpreter_->setSessionMode(MNN::Interpreter::Session_Resize_Defer);
      std::cout << memLine("before ControlNet") << std::endl;
      auto copts = sessionOptions(req, req.cn_low_memory ? "cn_lm_cache" : "cn_cache");
      copts.low_memory = req.cn_low_memory;
      copts.winograd = req.cn_winograd;
      std::cout << "ControlNet session: " << (req.cn_cpu ? "CPU" : "GPU") << ", low_memory " << req.cn_low_memory
                << ", winograd " << req.cn_winograd << "; UNet winograd " << req.unet_winograd << std::endl;
      if (req.cn_cpu) { copts.use_opencl = false; copts.cache_file.clear(); }
      cn_session_ = createMnnSession(cn_interpreter_, copts);
      if (!cn_session_) throw std::runtime_error("cannot create ControlNet session");
      // The ControlNet runs one batch item at a time: half the activation memory (its 4096x4096
      // attention maps are the biggest buffers), same total work.
      cn_batch_ = req.cn_split ? 1 : batch;
      const int cb = cn_batch_;
      cn_interpreter_->resizeTensor(cn_interpreter_->getSessionInput(cn_session_, "sample"), {cb, 4, lh, lw});
      cn_interpreter_->resizeTensor(cn_interpreter_->getSessionInput(cn_session_, "timestep"), {1});
      cn_interpreter_->resizeTensor(cn_interpreter_->getSessionInput(cn_session_, "encoder_hidden_states"), {cb, tokens, text_embedding_size});
      cn_interpreter_->resizeTensor(cn_interpreter_->getSessionInput(cn_session_, "controlnet_cond"), {cb, 3, req.height, req.width});
      cn_interpreter_->resizeTensor(cn_interpreter_->getSessionInput(cn_session_, "conditioning_scale"), {1});
      cn_interpreter_->resizeSession(cn_session_);
      if (copts.use_opencl) cn_interpreter_->updateCacheFile(cn_session_);
      cn_interpreter_->releaseModel();
      std::cout << memLine("ControlNet ready") << std::endl;
    }
    unet_interpreter_->resizeSession(unet_session_);
    if (req.use_opencl) unet_interpreter_->updateCacheFile(unet_session_);

    unet_interpreter_->releaseModel();
    if (use_cn_) std::cout << memLine("ControlNet UNet ready") << std::endl;
  }

  void runUnetStep(const GenerationRequest &req, const float *latents_batch2,
                   float timestep_f, bool skip_uncond, Conditioning &cond,
                   float *out_batch2) override {
    const int timestep = static_cast<int>(timestep_f);
    auto samp = unet_interpreter_->getSessionInput(unet_session_, "sample");
    auto ts = unet_interpreter_->getSessionInput(unet_session_, "timestep");
    auto enc = unet_interpreter_->getSessionInput(unet_session_,
                                                  "encoder_hidden_states");

    auto samp_nchw_tensor = new MNN::Tensor(samp, MNN::Tensor::CAFFE);
    auto ts_nchw_tensor = new MNN::Tensor(ts, MNN::Tensor::CAFFE);
    auto enc_nchw_tensor = new MNN::Tensor(enc, MNN::Tensor::CAFFE);

    const size_t hw = (size_t)(req.height / 8) * (req.width / 8);
    const size_t latent_count = (size_t)4 * hw;
    const size_t in_count = (size_t)unetInChannels() * hw;
    const size_t output_count = (skip_uncond ? 1 : 2) * latent_count;
    memcpy(samp_nchw_tensor->host<float>(),
           latents_batch2 + (skip_uncond ? in_count : 0),
           (skip_uncond ? 1 : 2) * in_count * sizeof(float));
    memcpy(ts_nchw_tensor->host<int>(), &timestep, sizeof(int));
    memcpy(enc_nchw_tensor->host<float>(),
           skip_uncond ? cond.posHidden() : cond.hidden.data(),
           (skip_uncond ? cond.hidden.size() / 2 : cond.hidden.size()) * sizeof(float));

    samp->copyFromHostTensor(samp_nchw_tensor);
    ts->copyFromHostTensor(ts_nchw_tensor);
    enc->copyFromHostTensor(enc_nchw_tensor);

    if (use_cn_) {
      // run the ControlNet on the same latents, then hand its 13 hints to the UNet
      const int nb = skip_uncond ? 1 : 2;
      const int cb = std::min(cn_batch_, nb);
      const size_t enc_per = (cond.hidden.size() / 2);
      auto put = [&](const char *name, const float *src, size_t n) {
        auto t = cn_interpreter_->getSessionInput(cn_session_, name);
        MNN::Tensor h(t, MNN::Tensor::CAFFE);
        memcpy(h.host<float>(), src, std::min(n * sizeof(float), (size_t)h.size()));
        t->copyFromHostTensor(&h);
      };
      std::vector<std::vector<float>> hints(13);
      for (int pass = 0; pass * cb < nb; ++pass) {
        put("sample", samp_nchw_tensor->host<float>() + (size_t)pass * cb * latent_count, (size_t)cb * latent_count);
        {
          auto t = cn_interpreter_->getSessionInput(cn_session_, "timestep");
          MNN::Tensor h(t, MNN::Tensor::CAFFE); memcpy(h.host<int>(), &timestep, sizeof(int)); t->copyFromHostTensor(&h);
        }
        put("encoder_hidden_states", enc_nchw_tensor->host<float>() + (size_t)pass * cb * enc_per, (size_t)cb * enc_per);
        {
          std::vector<float> img; img.reserve(req.control_image.size() * cb);
          for (int b = 0; b < cb; ++b) img.insert(img.end(), req.control_image.begin(), req.control_image.end());
          put("controlnet_cond", img.data(), img.size());
        }
        put("conditioning_scale", &req.control_scale, 1);
        cn_interpreter_->runSession(cn_session_);
        for (int i = 0; i < 13; ++i) {
          auto o = cn_interpreter_->getSessionOutput(cn_session_, cnName(i, false).c_str());
          MNN::Tensor oh(o, MNN::Tensor::CAFFE); o->copyToHostTensor(&oh);
          const float *op = oh.host<float>();
          hints[i].insert(hints[i].end(), op, op + oh.elementSize());
        }
      }
      for (int i = 0; i < 13; ++i) {
        auto in = unet_interpreter_->getSessionInput(unet_session_, cnName(i, true).c_str());
        MNN::Tensor ih(in, MNN::Tensor::CAFFE);
        memcpy(ih.host<float>(), hints[i].data(), std::min((size_t)ih.size(), hints[i].size() * sizeof(float)));
        in->copyFromHostTensor(&ih);
      }
    }

    // CFG=1 runs only the positive batch.
    unet_interpreter_->runSession(unet_session_);

    auto output =
        unet_interpreter_->getSessionOutput(unet_session_, "out_sample");
    auto out_nchw_tensor = new MNN::Tensor(output, MNN::Tensor::CAFFE);
    output->copyToHostTensor(out_nchw_tensor);
    memcpy(out_batch2 + (skip_uncond ? latent_count : 0),
           out_nchw_tensor->host<float>(), output_count * sizeof(float));
    delete out_nchw_tensor;

    delete samp_nchw_tensor;
    delete ts_nchw_tensor;
    delete enc_nchw_tensor;
  }

  void endDenoise() override {
    if (cn_session_) cn_interpreter_->releaseSession(cn_session_);
    cn_session_ = nullptr;
    delete cn_interpreter_;
    cn_interpreter_ = nullptr;
    if (unet_session_) unet_interpreter_->releaseSession(unet_session_);
    unet_session_ = nullptr;
    delete unet_interpreter_;
    unet_interpreter_ = nullptr;
  }

  void releaseTransientModels() override { endDenoise(); }

  // ---- Easel Motion: one session over all frames (batch = frames)
  void beginMotion(const GenerationRequest &req, int tokens) override {
    if (req.motion_graph.empty() || !std::filesystem::exists(req.motion_graph))
      throw std::runtime_error("motion graph missing for this model");
    mo_interpreter_ = createMnnInterpreterMmap(req.motion_graph.c_str(), req.motion_weight);
    if (!mo_interpreter_) throw std::runtime_error("cannot load motion UNet");
    mo_interpreter_->setSessionMode(MNN::Interpreter::Session_Resize_Defer);
    mo_session_ = createMnnSession(mo_interpreter_, sessionOptions(req, "motion_cache"));
    if (!mo_session_) throw std::runtime_error("cannot create motion session");
    const int F = req.num_frames;
    mo_interpreter_->resizeTensor(mo_interpreter_->getSessionInput(mo_session_, "sample"), {F, 4, req.height / 8, req.width / 8});
    mo_interpreter_->resizeTensor(mo_interpreter_->getSessionInput(mo_session_, "timestep"), {1});
    mo_interpreter_->resizeTensor(mo_interpreter_->getSessionInput(mo_session_, "encoder_hidden_states"), {F, tokens, text_embedding_size});
    mo_interpreter_->resizeSession(mo_session_);
    if (req.use_opencl) mo_interpreter_->updateCacheFile(mo_session_);
    mo_interpreter_->releaseModel();
    mo_tokens_ = tokens;
  }

  void runMotionStep(const GenerationRequest &req, const float *lat, int timestep,
                     const float *enc, float *out) override {
    const int F = req.num_frames;
    const size_t n = (size_t)F * 4 * (req.height / 8) * (req.width / 8);
    auto put = [&](const char *name, const void *src, size_t bytes) {
      auto t = mo_interpreter_->getSessionInput(mo_session_, name);
      MNN::Tensor h(t, MNN::Tensor::CAFFE);
      memcpy(h.host<void>(), src, bytes);
      t->copyFromHostTensor(&h);
    };
    put("sample", lat, n * sizeof(float));
    put("timestep", &timestep, sizeof(int));
    put("encoder_hidden_states", enc, (size_t)F * mo_tokens_ * text_embedding_size * sizeof(float));
    mo_interpreter_->runSession(mo_session_);
    auto o = mo_interpreter_->getSessionOutput(mo_session_, "out_sample");
    MNN::Tensor oh(o, MNN::Tensor::CAFFE);
    o->copyToHostTensor(&oh);
    memcpy(out, oh.host<float>(), n * sizeof(float));
  }

  void endMotion() override {
    if (mo_session_) mo_interpreter_->releaseSession(mo_session_);
    mo_session_ = nullptr;
    delete mo_interpreter_;
    mo_interpreter_ = nullptr;
  }

  void vaeDecode(const GenerationRequest &req, const float *latents,
                 float *pixels) override {
    MNN::Interpreter *interpreter =
        createMnnInterpreterMmap(vae_decoder_path_.c_str());
    if (!interpreter)
      throw std::runtime_error(
          "Failed to create temporary MNN VAE Decoder interpreter!");

    MNN::Session *session =
        createMnnSession(interpreter, sessionOptions(req, "vae_dec_cache"));
    if (!session) {
      delete interpreter;
      throw std::runtime_error("Failed create temp MNN VAE Dec session!");
    }

    auto input = interpreter->getSessionInput(session, "latent_sample");
    interpreter->resizeTensor(input, {1, 4, req.height / 8, req.width / 8});
    interpreter->resizeSession(session);
    if (req.use_opencl) interpreter->updateCacheFile(session);
    interpreter->releaseModel();

    auto input_nchw_tensor = new MNN::Tensor(input, MNN::Tensor::CAFFE);
    auto output = interpreter->getSessionOutput(session, "sample");
    auto output_nchw_tensor = new MNN::Tensor(output, MNN::Tensor::CAFFE);

    size_t latent_count = (size_t)4 * (req.height / 8) * (req.width / 8);
    size_t pixel_count = (size_t)3 * req.height * req.width;
    memcpy(input_nchw_tensor->host<float>(), latents,
           latent_count * sizeof(float));
    input->copyFromHostTensor(input_nchw_tensor);

    interpreter->runSession(session);

    output->copyToHostTensor(output_nchw_tensor);
    memcpy(pixels, output_nchw_tensor->host<float>(),
           pixel_count * sizeof(float));

    delete input_nchw_tensor;
    delete output_nchw_tensor;

    interpreter->releaseSession(session);
    delete interpreter;
  }

 private:
  // OpenCL tuning caches are kept per stage and per width, matching the
  // historical "<stage>.mnnc.<width>" naming so existing caches stay valid.
  MnnSessionOptions sessionOptions(const GenerationRequest &req,
                                   const char *stage) const {
    MnnSessionOptions opts;
    opts.use_opencl = req.use_opencl;
    if (req.use_opencl) {
      auto cache_dir = ensureCacheDir(model_dir_);
      opts.cache_file = (cache_dir.empty() ? model_dir_ : cache_dir) + "/" +
                        stage + ".mnnc." + std::to_string(req.width);
    }
    return opts;
  }

  const std::string clip_path_;
  const std::string unet_path_;
  const std::string vae_decoder_path_;
  const std::string vae_encoder_path_;

  MNN::Interpreter *unet_interpreter_ = nullptr;
  const std::string model_dir_cn_;
  const bool inpaint_;
  // Easel: ControlNet
  bool use_cn_ = false;
  int cn_batch_ = 2;
  MNN::Interpreter *cn_interpreter_ = nullptr;
  MNN::Interpreter *mo_interpreter_ = nullptr;
  MNN::Session *mo_session_ = nullptr;
  int mo_tokens_ = 77;
  MNN::Session *cn_session_ = nullptr;
  static std::string cnName(int i, bool unet_side) {
    if (i == 12) return unet_side ? "ctrl_mid" : "mid";
    return (unet_side ? "ctrl_" : "down_") + std::to_string(i);
  }
  static int cnCh(int i) { return i < 4 ? 320 : i < 7 ? 640 : 1280; }
  static int cnDiv(int i) { return i < 3 ? 1 : i < 6 ? 2 : i < 9 ? 4 : 8; }
  std::string clip_weight_, unet_weight_;
  MNN::Session *unet_session_ = nullptr;
};

#endif  // PIPELINESD15CPU_HPP
