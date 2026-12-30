#include <algorithm>
#include <chrono>
#include <filesystem>
#include <optional>
#include <atomic>
#include <functional>
#include <fstream>
#include <iostream>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "Config.hpp"
#include "MnnUtils.hpp"
#include "Pipeline.hpp"
#include "PipelineAnima.hpp"
#include "PipelineDit.hpp"
#include "PipelineSd15Cpu.hpp"
#include "PipelineSd15Npu.hpp"
#include "PipelineSdxlMnn.hpp"
#include "QnnRuntime.hpp"
#include "RequestParser.hpp"
#include "SDUtils.hpp"
#include "SafeTensor2MNN.hpp"
#include "LoraRuntime.hpp"
#include "SdxlImport.hpp"
#include "SpeedProbe.hpp"
#include "EaselRemoveBg.hpp"
#include "EaselSegment.hpp"
#include "ControlNetConvert.hpp"
#include "MotionConvert.hpp"
#include "TextEncoder.hpp"
#include "Upscaler.hpp"

// QNN Headers
#include "BuildId.hpp"
#include "Logger.hpp"
#include "PAL/GetOpt.hpp"
#include "QnnSampleAppUtils.hpp"

// External Libraries
#include "httplib.h"
#include "json.hpp"

// The server runs exactly one of three fixed model formats, selected by
// --type. Each format implies the full file layout under --model_dir, the
// diffusion backend (MNN vs QNN), and the CLIP pipeline; nothing else is
// configurable per component.
//   sd15cpu: tokenizer.json clip_v2.mnn pos_emb.bin token_emb.bin
//            unet.mnn vae_encoder.mnn vae_decoder.mnn
//   sd15npu: tokenizer.json clip_v2.mnn pos_emb.bin token_emb.bin
//            unet.bin vae_encoder.bin vae_decoder.bin [+resolution patches]
//   sdxl:    tokenizer.json clip.mnn pos_emb.bin token_emb.bin clip_2.mnn
//            pos_emb_2.bin token_emb_2.bin unet.bin vae_encoder.bin
//            vae_decoder.bin
//   anima:   tokenizer.json tokenizer_t5.json token_emb.bin clip.bin
//            unet_part1.bin unet_part2.bin vae_decoder.bin
//            [vae_encoder.bin] (optional; enables img2img/inpaint)
//   zimage/klein: tokenizer.json dit.safetensors (or dit.gguf) llm.gguf vae.safetensors
//   qwen21:  tokenizer.json dit.safetensors llm.gguf llm_vision.gguf vae.safetensors
//   krea2turbo: tokenizer.json dit.gguf llm.gguf llm_vision.gguf vae.safetensors
// SD15/SDXL CLIP runs on MNN (CPU); Anima's CLIP (clip.bin) runs on QNN/HTP
// (the C++ side still does the qwen token_emb lookup -> input_embedding).
struct ServerOptions {
  enum class ModelType {
    kSd15Cpu,
    kSd15Npu,
    kSdxl,
    kSdxlMnn,
    kAnima,
    kZImage,
    kFlux2Klein,
    kQwenImage21,
    kKrea2Turbo,
  };

  int port = 8081;
  std::string listen_address = "127.0.0.1";
  ModelType type = ModelType::kSd15Npu;
  std::string model_dir;
  std::string lib_dir;
  // Optional second library directory for DiT processes: --lib_dir keeps
  // pointing at libdit_engine.so while this one supplies the QNN runtime used
  // by the shared /upscale endpoint.
  std::string qnn_lib_dir;
  std::string patch_path;
  std::string safety_checker_path;
  float nsfw_threshold = 0.5f;
  bool use_v_pred = false;
  // Modular pipelines skip their separate VAE encoder; DiT uses a monolithic
  // VAE file, so the same switch gates img2img/inpaint requests there.
  bool no_img2img = false;
  bool lowram = false;
  bool anima_seq_dit = false;  // (anima+lowram) never co-resident DiT halves
  bool upscaler_mode = false;
  bool convert_mode = false;
  // Run all three DiT modules on the Hexagon NPU.
  std::string dit_backend = "diffusion=HTP0,te=HTP0,vae=HTP0";
  bool dit_convrot = false;
  // Load a component lazily and discard its parameters at runner_end(). This
  // keeps TE, DiT and VAE weights from remaining co-resident between stages;
  // intra-component segment prefetch remains enabled for throughput.
  std::string dit_params_backend = "all=disk";
  int dit_threads = 4;
  int dit_vae_tile_size = 64;
  bool convert_clip_skip_2 = false;

  bool isSdxl() const { return type == ModelType::kSdxl || type == ModelType::kSdxlMnn; }
  bool isAnima() const { return type == ModelType::kAnima; }
  bool isMnn() const { return type == ModelType::kSd15Cpu || type == ModelType::kSdxlMnn; }
  // DiT formats served by libdit_engine.so: no fixed canvas, no QNN contexts.
  bool isDit() const {
    return type == ModelType::kZImage || type == ModelType::kFlux2Klein ||
           type == ModelType::kQwenImage21 || type == ModelType::kKrea2Turbo;
  }
};

static void showHelp() {
  std::cout
      << "Usage:\n"
         "  stable_diffusion_core --type "
         "<sd15cpu|sd15npu|sdxl|sdxlmnn|anima|zimage|klein|qwen21|krea2turbo> "
         "--model_dir <dir> [--lib_dir <dir>] [options]\n"
         "  stable_diffusion_core --upscaler_mode [--lib_dir <dir>] "
         "[options]\n"
         "  stable_diffusion_core --convert <dir> [--clip_skip_2]\n"
         "\n"
         "Modes:\n"
         "  --type <type>          Model format: sd15cpu (MNN), sd15npu "
         "(QNN), sdxl (QNN), sdxlmnn (MNN), anima (QNN), "
         "zimage/klein/qwen21/krea2turbo "
         "(DiT engine)\n"
         "  --upscaler_mode        Upscale-only server, no diffusion model\n"
         "  --convert <dir>        Convert model.safetensors in <dir> to MNN "
         "and exit\n"
         "\n"
         "Paths:\n"
         "  --model_dir <dir>      Directory with the fixed per-type model "
         "files\n"
         "  --lib_dir <dir>        Directory with libQnnHtp.so / "
         "libQnnSystem.so (QNN types), or libdit_engine.so (DiT)\n"
         "  --qnn_lib_dir <dir>    QNN runtime directory for upscaling from a "
         "DiT process\n"
         "  --patch <file>         zstd resolution patch for unet.bin "
         "(sd15npu)\n"
         "  --safety_checker <f>   NSFW checker MNN model\n"
         "\n"
         "Options:\n"
         "  --port <n>             HTTP port (default 8081)\n"
         "  --listen_all           Listen on 0.0.0.0 instead of 127.0.0.1\n"
         "  --no_img2img           Disable img2img/inpaint; modular backends\n"
         "                         also skip the VAE encoder\n"
         "  --use_v_pred           v-prediction model\n"
         "  --lowram               (sdxl/anima) load/release models per stage\n"
         "  --anima_seq_dit        (anima+lowram) never keep both DiT halves "
         "resident; for 12GB devices\n"
         "  --dit_convrot          Use dit-convrot.safetensors with TE on disk\n"
         "  --clip_skip_2          (convert) export CLIP with skip 2\n"
         "  --log_level <n>        QNN log level\n"
         "  --version              Print QNN SDK build id\n"
         "  --help                 Show this help\n";
}

static void showHelpAndExit(std::string &&error) {
  std::cerr << "ERROR: " << error << "\n";
  showHelp();
  std::exit(EXIT_FAILURE);
}

static ServerOptions processCommandLine(int argc, char **argv) {
  using namespace qnn::tools;
  enum OPTIONS {
    OPT_HELP = 0,
    OPT_VERSION,
    OPT_TYPE,
    OPT_MODEL_DIR,
    OPT_LIB_DIR,
    OPT_QNN_LIB_DIR,
    OPT_PORT,
    OPT_LISTEN_ALL,
    OPT_NO_IMG2IMG,
    OPT_USE_V_PRED,
    OPT_SAFETY_CHECKER,
    OPT_CONVERT,
    OPT_CONVERT_CLIP_SKIP_2,
    OPT_PATCH,
    OPT_UPSCALER_MODE,
    OPT_LOWRAM,
    OPT_ANIMA_SEQ_DIT,
    OPT_DIT_CONVROT,
    OPT_LOG_LEVEL
  };
  static struct pal::Option s_longOptions[] = {
      {"help", pal::no_argument, NULL, OPT_HELP},
      {"version", pal::no_argument, NULL, OPT_VERSION},
      {"type", pal::required_argument, NULL, OPT_TYPE},
      {"model_dir", pal::required_argument, NULL, OPT_MODEL_DIR},
      {"lib_dir", pal::required_argument, NULL, OPT_LIB_DIR},
      {"qnn_lib_dir", pal::required_argument, NULL, OPT_QNN_LIB_DIR},
      {"port", pal::required_argument, NULL, OPT_PORT},
      {"listen_all", pal::no_argument, NULL, OPT_LISTEN_ALL},
      {"no_img2img", pal::no_argument, NULL, OPT_NO_IMG2IMG},
      {"use_v_pred", pal::no_argument, NULL, OPT_USE_V_PRED},
      {"safety_checker", pal::required_argument, NULL, OPT_SAFETY_CHECKER},
      {"convert", pal::required_argument, NULL, OPT_CONVERT},
      {"clip_skip_2", pal::no_argument, NULL, OPT_CONVERT_CLIP_SKIP_2},
      {"patch", pal::required_argument, NULL, OPT_PATCH},
      {"upscaler_mode", pal::no_argument, NULL, OPT_UPSCALER_MODE},
      {"lowram", pal::no_argument, NULL, OPT_LOWRAM},
      {"anima_seq_dit", pal::no_argument, NULL, OPT_ANIMA_SEQ_DIT},
      {"dit_convrot", pal::no_argument, NULL, OPT_DIT_CONVROT},
      {"log_level", pal::required_argument, NULL, OPT_LOG_LEVEL},
      {NULL, 0, NULL, 0}};

  ServerOptions opts;
  std::string typeStr;
  QnnLog_Level_t logLevel = QNN_LOG_LEVEL_ERROR;
  int longIndex = 0, opt = 0;
  while ((opt = pal::getOptLongOnly(argc, argv, "", s_longOptions,
                                    &longIndex)) != -1) {
    switch (opt) {
      case OPT_HELP:
        showHelp();
        std::exit(EXIT_SUCCESS);
        break;
      case OPT_VERSION:
        std::cout << "QNN SDK " << qnn::tools::getBuildId() << "\n";
        std::exit(EXIT_SUCCESS);
        break;
      case OPT_TYPE:
        typeStr = pal::g_optArg;
        break;
      case OPT_MODEL_DIR:
        opts.model_dir = pal::g_optArg;
        break;
      case OPT_LIB_DIR:
        opts.lib_dir = pal::g_optArg;
        break;
      case OPT_QNN_LIB_DIR:
        opts.qnn_lib_dir = pal::g_optArg;
        break;
      case OPT_PORT:
        opts.port = std::stoi(pal::g_optArg);
        break;
      case OPT_LISTEN_ALL:
        opts.listen_address = "0.0.0.0";
        break;
      case OPT_NO_IMG2IMG:
        opts.no_img2img = true;
        break;
      case OPT_USE_V_PRED:
        opts.use_v_pred = true;
        break;
      case OPT_SAFETY_CHECKER:
        opts.safety_checker_path = pal::g_optArg;
        break;
      case OPT_CONVERT:
        opts.convert_mode = true;
        opts.model_dir = pal::g_optArg;
        break;
      case OPT_CONVERT_CLIP_SKIP_2:
        opts.convert_clip_skip_2 = true;
        break;
      case OPT_PATCH:
        opts.patch_path = pal::g_optArg;
        break;
      case OPT_UPSCALER_MODE:
        opts.upscaler_mode = true;
        break;
      case OPT_LOWRAM:
        opts.lowram = true;
        break;
      case OPT_ANIMA_SEQ_DIT:
        opts.anima_seq_dit = true;
        break;
      case OPT_DIT_CONVROT:
        opts.dit_convrot = true;
        break;
      case OPT_LOG_LEVEL:
        logLevel = sample_app::parseLogLevel(pal::g_optArg);
        if (logLevel != QNN_LOG_LEVEL_MAX) {
          if (!qnn::log::setLogLevel(logLevel))
            showHelpAndExit("Unable to set log level.");
        }
        break;
      default:
        showHelpAndExit("Invalid argument passed.");
    }
  }

  if (opts.upscaler_mode || opts.convert_mode) return opts;

  if (typeStr == "sd15cpu")
    opts.type = ServerOptions::ModelType::kSd15Cpu;
  else if (typeStr == "sdxlmnn")
    opts.type = ServerOptions::ModelType::kSdxlMnn;
  else if (typeStr == "sdxl")
    opts.type = ServerOptions::ModelType::kSdxl;
  else if (typeStr == "sd15npu")
    opts.type = ServerOptions::ModelType::kSd15Npu;
  else if (typeStr == "anima")
    opts.type = ServerOptions::ModelType::kAnima;
  else if (typeStr == "zimage")
    opts.type = ServerOptions::ModelType::kZImage;
  else if (typeStr == "klein")
    opts.type = ServerOptions::ModelType::kFlux2Klein;
  else if (typeStr == "qwen21")
    opts.type = ServerOptions::ModelType::kQwenImage21;
  else if (typeStr == "krea2turbo")
    opts.type = ServerOptions::ModelType::kKrea2Turbo;
  else
    showHelpAndExit(typeStr.empty() ? "Missing --type"
                                    : "Invalid --type: " + typeStr);
  if (opts.model_dir.empty()) showHelpAndExit("Missing --model_dir");
  return opts;
}

// Converts model.safetensors (plus any lora.N.safetensors next to it) in the
// model directory to MNN format, then exits.
static void runConvertMode(const ServerOptions &opts) {
  if (!std::filesystem::exists(opts.model_dir)) {
    showHelpAndExit("Model directory does not exist: " + opts.model_dir);
  }
  // Easel: a folder with probe.txt is a speed probe, not a conversion (SpeedProbe.hpp)
  if (easel_probe::maybeRun(opts.model_dir)) return;
  // Easel 1.101: a folder with bake_lora.txt (line 1: LoRA file, line 2: weight) gets that LoRA merged into its own
  // UNet weights for good, for example a DMD2 speed LoRA that makes a normal SDXL model a 4-8 step model.
  {
    namespace fs = std::filesystem;
    const fs::path md(opts.model_dir), bf = md / "bake_lora.txt";
    if (fs::exists(bf)) {
      // Easel 1.111: several LoRAs in one bake: every line "path<TAB>weight". Old form: line 1 path, line 2 weight.
      std::vector<lora_rt::LoraSpec> specs;
      {
        std::ifstream f(bf.string()); std::vector<std::string> ls; std::string l;
        while (std::getline(f, l)) { while (!l.empty() && (l.back() == '\r' || l.back() == ' ')) l.pop_back(); if (!l.empty()) ls.push_back(l); }
        bool tabbed = !ls.empty() && ls[0].find('\t') != std::string::npos;
        if (tabbed) for (auto &x : ls) { auto t = x.find('\t'); specs.push_back(lora_rt::LoraSpec{x.substr(0, t), t == std::string::npos ? 1.f : std::stof(x.substr(t + 1))}); }
        else if (!ls.empty()) specs.push_back(lora_rt::LoraSpec{ls[0], ls.size() > 1 ? std::stof(ls[1]) : 1.f});
      }
      fs::remove(bf);
      std::string lora; float w = 1.f;
      if (!specs.empty()) { lora = specs[0].path; w = specs[0].weight; }
      try {
        int patched = 0;
        if (specs.empty()) { std::cout << "BAKE result=error no LoRA given" << std::endl; return; }
        std::string work = easel_sdxl::loraPatch(opts.model_dir, specs,
            [](const std::string &m) { std::cout << "BAKE status " << m << std::endl; }, patched);
        if (work.empty() || patched == 0) { std::cout << "BAKE result=nothing_patched" << std::endl; return; }
        const fs::path base = md / "unet.mnn.weight", wk(work), dir = wk.parent_path();
        // rename, not copy: an engine that has the old file open keeps reading its own copy
        fs::rename(wk, base);
        // the LoRA working state and saved sets were made from the old weights: drop them
        std::error_code ec;
        fs::remove(dir / "sdxl_unet.mnn.weight.state", ec);
        for (auto &e : fs::directory_iterator(dir, ec)) {
          auto n = e.path().filename().string();
          if (n.rfind("set_", 0) == 0) fs::remove(e.path(), ec);
        }
        { std::ofstream f((md / "baked_loras.txt").string(), std::ios::app); for (auto &sp : specs) f << sp.path << "\t" << sp.weight << "\n"; }
        std::cout << "BAKE result=ok patched=" << patched << std::endl;
      } catch (const std::exception &e) { std::cout << "BAKE result=error " << e.what() << std::endl; }
      return;
    }
  }
  // Easel: a ControlNet folder (controlnet.safetensors) converts to controlnet.mnn.weight.
  if (std::filesystem::exists(std::filesystem::path(opts.model_dir) / "motion.safetensors")) {
    easel_motion::convert(opts.model_dir);
    return;
  }
  if (std::filesystem::exists(std::filesystem::path(opts.model_dir) / "controlnet.safetensors")) {
    easel_cn::convert(opts.model_dir);
    return;
  }
  // Easel: an SDXL checkpoint becomes an SDXL MNN package (template package + recipe).
  if (std::filesystem::exists(std::filesystem::path(opts.model_dir) / "sdxl_template.txt")) {
    try {
      easel_sdxl::convert(opts.model_dir, [](float f, const std::string &m) {
        std::cout << "SDXLPROG " << int(f * 100) << " " << m << std::endl;
      });
      std::cout << "SDXLDONE" << std::endl;
    } catch (const std::exception &e) {
      std::cout << "SDXLFAIL " << e.what() << std::endl;
      std::exit(1);
    }
    return;
  }
  std::string model_name = "model.safetensors";
  auto model_path = std::filesystem::path(opts.model_dir) / model_name;
  if (!std::filesystem::exists(model_path)) {
    showHelpAndExit("Model file does not exist");
  }

  std::vector<std::string> loras;
  std::vector<float> lora_weights;
  for (int i = 1;; ++i) {
    std::string lora_filename = "lora." + std::to_string(i) + ".safetensors";
    auto lora_path = std::filesystem::path(opts.model_dir) / lora_filename;
    if (!std::filesystem::exists(lora_path)) {
      break;
    }
    loras.push_back(lora_filename);

    std::string weight_filename = "lora." + std::to_string(i) + ".weight";
    auto weight_path = std::filesystem::path(opts.model_dir) / weight_filename;
    float weight = 1.0f;

    if (std::filesystem::exists(weight_path)) {
      std::ifstream weight_file(weight_path);
      if (weight_file.is_open()) {
        weight_file >> weight;
        weight_file.close();
      }
    }
    lora_weights.push_back(weight);
  }

  generateMNNModels(opts.model_dir, model_name, opts.convert_clip_skip_2, loras,
                    lora_weights);
}

// Verifies the fixed per-type file layout under --model_dir and constructs
// the matching pipeline (not yet initialized).
static std::unique_ptr<Pipeline> createPipeline(const ServerOptions &opts,
                                                TextEncoder &text_encoder) {
  const std::filesystem::path dir(opts.model_dir);
  const bool sdxl = opts.isSdxl();
  const bool anima = opts.isAnima();

  // DiT models: the engine reads the weights itself, so the core
  // only checks that the package is complete and hands over the paths. The
  // engine .so ships in the APK's native library directory. Its FastRPC skels
  // are copied from assets into the shared runtime directory at app startup.
  if (opts.isDit()) {
    std::string dit_path =
        (dir / (opts.dit_convrot ? "dit-convrot.safetensors" : "dit.safetensors"))
            .string();
    if (!opts.dit_convrot && !std::filesystem::exists(dit_path))
      dit_path = (dir / "dit.gguf").string();
    std::string llm_path = (dir / "llm.gguf").string();
    std::string llm_vision_path =
        (opts.type == ServerOptions::ModelType::kQwenImage21 ||
         opts.type == ServerOptions::ModelType::kKrea2Turbo)
            ? (dir / "llm_vision.gguf").string()
            : "";
    std::string vae_path = (dir / "vae.safetensors").string();
    for (const auto &p : {dit_path, llm_path, vae_path}) {
      if (!std::filesystem::exists(p)) showHelpAndExit("File not found: " + p);
    }
    if (!llm_vision_path.empty() && !std::filesystem::exists(llm_vision_path))
      showHelpAndExit("File not found: " + llm_vision_path);
    if (opts.lib_dir.empty()) showHelpAndExit("Missing --lib_dir for DiT");
    const std::string engine_path =
        (std::filesystem::path(opts.lib_dir) / "libdit_engine.so").string();
    if (!std::filesystem::exists(engine_path))
      showHelpAndExit("DiT engine not installed: " + engine_path);
    const dit_model_kind kind =
        opts.type == ServerOptions::ModelType::kZImage
            ? DIT_MODEL_Z_IMAGE
            : opts.type == ServerOptions::ModelType::kFlux2Klein
                  ? DIT_MODEL_FLUX2_KLEIN
                  : opts.type == ServerOptions::ModelType::kKrea2Turbo
                        ? DIT_MODEL_KREA_2_TURBO
                        : DIT_MODEL_QWEN_IMAGE_2_1;
    return std::make_unique<PipelineDit>(
        text_encoder, opts.model_dir, engine_path, dit_path, llm_path,
        llm_vision_path, vae_path, kind, opts.dit_backend,
        opts.dit_convrot ? "te=disk" : opts.dit_params_backend,
        opts.dit_threads, opts.dit_vae_tile_size, !opts.no_img2img);
  }

  // Anima: Qwen "CLIP" (clip.bin, QNN) + split DiT (unet_part1/2.bin) + 16-ch
  // VAE. The Qwen text encoder uses RoPE internally, so there is no
  // pos_emb.bin.
  if (anima) {
    std::string clip_path = (dir / "clip.bin").string();
    std::string unet_part1_path = (dir / "unet_part1.bin").string();
    std::string unet_part2_path = (dir / "unet_part2.bin").string();
    std::string vae_decoder_path = (dir / "vae_decoder.bin").string();
    std::string vae_encoder_path =
        opts.no_img2img ? "" : (dir / "vae_encoder.bin").string();

    std::vector<std::string> required = {
        (dir / "tokenizer.json").string(),
        (dir / "tokenizer_t5.json").string(),
        clip_path,
        unet_part1_path,
        unet_part2_path,
        vae_decoder_path,
        (dir / "token_emb.bin").string(),
    };
    if (!vae_encoder_path.empty()) required.push_back(vae_encoder_path);
    for (const auto &p : required) {
      if (!std::filesystem::exists(p)) showHelpAndExit("File not found: " + p);
    }
    return std::make_unique<PipelineAnima>(
        text_encoder, opts.model_dir, clip_path, unet_part1_path,
        unet_part2_path, vae_decoder_path, vae_encoder_path, opts.lowram,
        opts.anima_seq_dit);
  }

  const std::string ext = opts.isMnn() ? ".mnn" : ".bin";
  std::string clip_path = (dir / (sdxl ? "clip.mnn" : "clip_v2.mnn")).string();
  std::string clip2_path = sdxl ? (dir / "clip_2.mnn").string() : "";
  std::string unet_path = (dir / ("unet" + ext)).string();
  std::string vae_decoder_path = (dir / ("vae_decoder" + ext)).string();
  std::string vae_encoder_path =
      opts.no_img2img ? "" : (dir / ("vae_encoder" + ext)).string();

  std::vector<std::string> required = {
      (dir / "tokenizer.json").string(),
      clip_path,
      unet_path,
      vae_decoder_path,
      (dir / "pos_emb.bin").string(),
      (dir / "token_emb.bin").string(),
  };
  if (!vae_encoder_path.empty()) required.push_back(vae_encoder_path);
  if (sdxl) {
    required.push_back(clip2_path);
    required.push_back((dir / "pos_emb_2.bin").string());
    required.push_back((dir / "token_emb_2.bin").string());
  }
  for (const auto &p : required) {
    if (!std::filesystem::exists(p)) showHelpAndExit("File not found: " + p);
  }

  switch (opts.type) {
    case ServerOptions::ModelType::kSd15Cpu:
      return std::make_unique<PipelineSd15Cpu>(
          text_encoder, opts.model_dir, clip_path, unet_path, vae_decoder_path,
          vae_encoder_path, opts.use_v_pred);
    case ServerOptions::ModelType::kSd15Npu:
      return std::make_unique<PipelineSd15Npu>(
          text_encoder, opts.model_dir, clip_path, unet_path, vae_decoder_path,
          vae_encoder_path, opts.patch_path, opts.use_v_pred);
    case ServerOptions::ModelType::kSdxlMnn:
      return std::make_unique<PipelineSdxlMnn>(
          text_encoder, opts.model_dir, clip_path, clip2_path, unet_path,
          vae_decoder_path, vae_encoder_path, opts.use_v_pred, opts.lowram);
    case ServerOptions::ModelType::kSdxl:
    default:
      return std::make_unique<PipelineSdxl>(
          text_encoder, opts.model_dir, clip_path, clip2_path, unet_path,
          vae_decoder_path, vae_encoder_path, opts.use_v_pred, opts.lowram);
  }
}

// Encodes the final image per the requested wire format and wraps it base64.
static std::string encodeResultImage(const GenerationResult &result,
                                     const std::string &format) {
  if (format == "jpeg") {
    auto jpeg = encodeJPEG(result.image_data, result.width, result.height, 95,
                           result.channels);
    return base64_encode(std::string(jpeg.begin(), jpeg.end()));
  }
  if (format == "png") {
    auto png = encodePNG(result.image_data, result.width, result.height,
                         result.channels);
    return base64_encode(std::string(png.begin(), png.end()));
  }
  return base64_encode(
      std::string(result.image_data.begin(), result.image_data.end()));
}

// Serializes accelerator work. Besides sharing pipeline state, DiT generation
// and QNN upscaling must not compete for HTP memory in the same process.
static std::mutex g_generation_mutex;

// Easel runtime LoRA. Patches working copies of the UNet and CLIP weight files
// with the requested LoRAs (no-op when the set is unchanged) and points the
// pipeline at them. Empty list = base weights.
static void applyRuntimeLoras(Pipeline *pipeline, const std::vector<lora_rt::LoraSpec> &specs,
                              const std::function<void(const std::string &)> &status) {
  Pipeline *p = pipeline;
  if (!p->supportsRuntimeLora()) {
    if (!specs.empty())
      throw std::runtime_error("LoRAs at generate time need an SD 1.5 CPU/GPU model");
    return;
  }
  if (specs.empty()) {
    p->setLoraWeights("", "");
    return;
  }
  for (const auto &sp : specs)
    if (!std::filesystem::exists(sp.path)) throw std::runtime_error("LoRA file not found: " + sp.path);
  namespace fs = std::filesystem;
  // One shared working copy for all models (models/<id>/unet.mnn -> lora_work).
  fs::path model_dir = fs::path(p->loraUnetPath()).parent_path();
  fs::path dir = model_dir.parent_path().parent_path() / "lora_work";
  std::error_code rm_ec;
  fs::remove_all(model_dir / "lora_work", rm_ec);  // old per-model copy (Easel 0.3)
  fs::create_directories(dir);
  std::string unet_base = p->loraUnetPath() + ".weight";
  std::string clip_base = p->loraClipPath() + ".weight";
  std::string unet_work = (dir / "unet.mnn.weight").string();
  std::string clip_work = (dir / "clip_v2.mnn.weight").string();
  auto t0 = std::chrono::steady_clock::now();
  status("applying LoRAs");
  // inpainting models have a wider conv_in; pick the layout that matches the file
  const std::vector<std::vector<std::string>> *unet_st = &unet_structure;
  {
    std::error_code ec;
    size_t sz = std::filesystem::file_size(unet_base, ec);
    std::vector<lora_rt::Entry> l; std::string e2;
    if (!ec && lora_rt::buildLayout(unetInpaintStructure(), l, e2) && lora_rt::layoutBytes(l) == sz)
      unet_st = &unetInpaintStructure();
  }
  auto r = lora_rt::patchWeights(unet_base, unet_work, *unet_st, specs);
  if (!r.ok) throw std::runtime_error("LoRA (UNet): " + r.error);
  std::string clip_use;
  if (const auto *cs = lora_rt::clipStructureFor(clip_base)) {
    auto rc = lora_rt::patchWeights(clip_base, clip_work, *cs, specs);
    if (!rc.ok) throw std::runtime_error("LoRA (CLIP): " + rc.error);
    clip_use = clip_work;
  } else {
    std::cout << "LoRA: CLIP layout not recognised, text-encoder part skipped" << std::endl;
  }
  p->setLoraWeights(clip_use, unet_work);
  std::cout << "LoRA: applied " << specs.size() << " file(s), " << r.tensors << " UNet tensors in "
            << std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count()
            << " ms" << std::endl;
}

// POST /motion: Easel Motion (AnimateDiff-Lightning). Same fields as /generate plus
// motion_graph, motion_weight, num_frames. Returns {"frames": [b64 jpeg...]}.
static void registerMotionEndpoint(httplib::Server &svr, Pipeline *pipeline) {
  svr.Post("/motion", [pipeline](const httplib::Request &request, httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      GenerationRequest req = parseGenerationRequest(
          json, pipeline->isSdxl(), pipeline->isAnima(), pipeline->supportsImg2Img(),
          pipeline->supportsReferenceEditing(), pipeline->supportsUltrafix());
      req.motion = true;
      req.num_frames = json.value("num_frames", 16);
      req.motion_graph = json.value("motion_graph", std::string());
      req.motion_weight = json.value("motion_weight", std::string());
      std::cout << "Motion req: P:" << req.prompt << " F:" << req.num_frames << " S:" << req.steps
                << " Size:" << req.width << "x" << req.height << " Img:" << req.img2img << std::endl;
      std::lock_guard<std::mutex> lock(g_generation_mutex);
      auto t0 = std::chrono::high_resolution_clock::now();
      auto frames = pipeline->generateMotion(req, [](int s, int t, const std::string &) {
        std::cout << "Motion step " << s << "/" << t << std::endl;
      });
      nlohmann::json out = nlohmann::json::array();
      for (auto &f : frames) {
        GenerationResult r{f, req.width, req.height, 3, 0, 0};
        out.push_back(encodeResultImage(r, "jpeg"));
      }
      long ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::high_resolution_clock::now() - t0).count();
      res.set_content(nlohmann::json({{"frames", out}, {"width", req.width}, {"height", req.height},
                                      {"seed", req.seed}, {"time_ms", ms}}).dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 500;
      res.set_content(nlohmann::json({{"error", e.what()}}).dump(), "application/json");
    }
  });
}

static void registerGenerateEndpoint(httplib::Server &svr, Pipeline *pipeline) {
  svr.Post("/generate", [pipeline](const httplib::Request &request,
                                   httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      auto req = std::make_shared<GenerationRequest>(parseGenerationRequest(
          json, pipeline->isSdxl(), pipeline->isAnima(),
          pipeline->supportsImg2Img(), pipeline->supportsReferenceEditing(),
          pipeline->supportsUltrafix()));
      std::vector<lora_rt::LoraSpec> loras;
      if (json.contains("loras") && json["loras"].is_array()) {
        for (const auto &l : json["loras"]) {
          lora_rt::LoraSpec sp;
          sp.path = l.value("path", std::string());
          sp.weight = l.value("weight", 1.0f);
          if (!sp.path.empty()) loras.push_back(sp);
        }
      }
      // Easel: SDXL LoRAs are merged into a working copy of the UNet weights (SdxlImport.hpp), so the
      // SD 1.5 runtime LoRA path below never sees them.
      std::vector<lora_rt::LoraSpec> sdxlLoras;
      if (pipeline->isSdxl()) { sdxlLoras.swap(loras); }

      std::cout << "Req Rcvd: P:" << req->prompt
                << " NP:" << req->negative_prompt << " S:" << req->steps
                << " CFG:" << req->cfg << " Seed:" << req->seed
                << " Size:" << req->width << "x" << req->height
                << " Img2Img:" << req->img2img << " Mask:" << req->has_mask
                << " Ultrafix:" << req->ultrafix
                << " Denoise:" << req->denoise_strength
                << " ShowProcess:" << req->show_diffusion_process
                << " Stride:" << req->show_diffusion_stride << std::endl;
      res.set_header("Content-Type", "text/event-stream");
      res.set_header("Cache-Control", "no-cache");
      res.set_header("Connection", "keep-alive");
      res.set_chunked_content_provider(
          "text/event-stream",
          [pipeline, req, loras, sdxlLoras](intptr_t, httplib::DataSink &sink) -> bool {
            try {
              std::lock_guard<std::mutex> generation_lock(g_generation_mutex);
              auto st = [&sink](const std::string &msg) {
                nlohmann::json p = {{"type", "status"}, {"message", msg}};
                std::string ev = "event: status\ndata: " + p.dump() + "\n\n";
                if (sink.is_writable()) sink.write(ev.c_str(), ev.size());
              };
              // 2.30: free memory is checked before the model loads, with a clear message instead of a crash deep inside
              if (pipeline->isSdxl()) {
                long availMb = -1;
                if (FILE *mf = fopen("/proc/meminfo", "r")) { char ln[256]; while (fgets(ln, sizeof ln, mf)) if (!strncmp(ln, "MemAvailable:", 13)) { availMb = atol(ln + 13) / 1024; break; } fclose(mf); }
                if (availMb >= 0 && availMb < 1200)
                  throw std::runtime_error("Not enough free memory to load the picture model: " + std::to_string(availMb) +
                                           " MB free, about 1200 MB needed. Close other apps, then try again.");
              }
              pipeline->setCacheContext(pipeline->isSdxl() ? lora_rt::signature(sdxlLoras) : std::string());
              std::atomic<bool> sawProgress{false};
              std::string loraNote;
              auto attempt = [&](bool useLoras) {
                if (pipeline->isSdxl()) {
                  int n = 0;
                  auto t0 = std::chrono::steady_clock::now();
                  const std::vector<lora_rt::LoraSpec> none;
                  const auto &ls = useLoras ? sdxlLoras : none;
                  std::string w = easel_sdxl::loraPatch(pipeline->modelDir(), ls, st, n);
                  pipeline->setSdxlUnetWeight(w);
                  if (n) std::cout << "LoRA (SDXL): " << ls.size() << " file(s), " << n << " slots in "
                                   << std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count() << " ms" << std::endl;
                } else {
                  applyRuntimeLoras(pipeline, loras, st);
                }
                return pipeline->generate(
                  *req, [&sink, &req, &sawProgress](int s, int t, const std::string &img) {
                    sawProgress = true;
                    nlohmann::json p = {
                        {"type", "progress"}, {"step", s}, {"total_steps", t}};
                    if (!img.empty()) {
                      p["image"] = img;
                      p["format"] = req->preview_format;
                    }
                    std::string ev =
                        "event: progress\ndata: " + p.dump() + "\n\n";
                    // A failed write means the client hung up (cancelled).
                    // Abort the generation right away instead of burning
                    // NPU/CPU on a result nobody will receive.
                    if (!sink.is_writable() ||
                        !sink.write(ev.c_str(), ev.size()))
                      throw std::runtime_error(
                          "Client disconnected, generation aborted");
                  });
              };
              // a load failure of the merged copy (before the first step): delete the copy and build it again; if that
              // fails too, paint without LoRAs and say so
              auto loadFail = [](std::string m) {
                for (auto &ch : m) ch = (char)tolower((unsigned char)ch);
                return m.find("memory not enough") != std::string::npos || m.find("weight data") != std::string::npos ||
                       m.find("invalid") != std::string::npos || m.find("working copy") != std::string::npos ||
                       m.find("restoring layers") != std::string::npos;
              };
              std::optional<std::decay_t<decltype(attempt(true))>> resultOpt;
              try {
                resultOpt = attempt(true);
              } catch (const std::exception &e1) {
                if (!pipeline->isSdxl() || sdxlLoras.empty() || sawProgress || !loadFail(e1.what())) throw;
                std::cout << "LoRA copy failed to load (" << e1.what() << "): deleting it" << std::endl;
                st(std::string("The merged LoRA copy did not load (") + e1.what() + "). Deleting it and building it again.");
                easel_sdxl::dropWorkCopy(pipeline->modelDir());
                pipeline->setSdxlUnetWeight("");
                try {
                  resultOpt = attempt(true);
                  loraNote = "The merged LoRA copy was broken. It was deleted and built again.";
                } catch (const std::exception &e2) {
                  if (sawProgress || !loadFail(e2.what())) throw;
                  std::cout << "LoRA copy failed again (" << e2.what() << "): painting without LoRAs" << std::endl;
                  st("The LoRA copy would not load again. Painting WITHOUT the LoRAs.");
                  easel_sdxl::dropWorkCopy(pipeline->modelDir());
                  pipeline->setSdxlUnetWeight("");
                  resultOpt = attempt(false);
                  loraNote = std::string("LoRAs were left out: the merged copy would not load (") + e2.what() + "). Use Clear LoRA cache, then try again.";
                }
              }
              auto &result = *resultOpt;
              auto enc_start = std::chrono::high_resolution_clock::now();
              std::string enc_img =
                  encodeResultImage(result, req->output_format);
              auto enc_end = std::chrono::high_resolution_clock::now();
              std::cout
                  << "Enc time: "
                  << std::chrono::duration_cast<std::chrono::milliseconds>(
                         enc_end - enc_start)
                         .count()
                  << "ms\n";
              nlohmann::json c = {
                  {"type", "complete"},
                  {"image", enc_img},
                  {"format", req->output_format},
                  {"seed", req->seed},
                  {"width", result.width},
                  {"height", result.height},
                  {"channels", result.channels},
                  {"generation_time_ms", result.generation_time_ms},
                  {"first_step_time_ms", result.first_step_time_ms},
                  {"pose", g_easel_pose_status}, {"lora_note", loraNote}};
              std::string ev = "event: complete\ndata: " + c.dump() + "\n\n";
              auto send_start = std::chrono::high_resolution_clock::now();
              sink.write(ev.c_str(), ev.size());
              auto send_end = std::chrono::high_resolution_clock::now();
              std::cout
                  << "Image send time: "
                  << std::chrono::duration_cast<std::chrono::milliseconds>(
                         send_end - send_start)
                         .count()
                  << "ms, size: " << ev.size() << " bytes\n";
              sink.done();
              return true;
            } catch (const std::exception &e) {
              nlohmann::json err = {{"type", "error"}, {"message", e.what()}};
              std::string ev = "event: error\ndata: " + err.dump() + "\n\n";
              sink.write(ev.c_str(), ev.size());
              sink.done();
              return false;
            }
          });
    } catch (const nlohmann::json::parse_error &e) {
      nlohmann::json err = {
          {"error",
           {{"message", "Invalid JSON: " + std::string(e.what())},
            {"type", "request_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    } catch (const std::invalid_argument &e) {
      nlohmann::json err = {
          {"error",
           {{"message", "Invalid Arg: " + std::string(e.what())},
            {"type", "request_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", "Server Err: " + std::string(e.what())},
            {"type", "server_error"}}}};
      res.status = 500;
      res.set_content(err.dump(), "application/json");
    }
  });
}

// Binary protocol upscale endpoint - optimized for performance.
// Easel: background removal (U2-Net family, e.g. silueta) on MNN CPU.
// POST /remove_bg {"image": base64 PNG/JPEG, "model": path to .mnn}
// -> {"image": base64 RGBA PNG, "width", "height", "time_ms"}
static void registerRemoveBgEndpoint(httplib::Server &svr) {
  svr.Post("/remove_bg", [](const httplib::Request &request, httplib::Response &res) {
    try {
      auto t0 = std::chrono::steady_clock::now();
      auto json = nlohmann::json::parse(request.body);
      std::string model = json.value("model", std::string());
      std::string b64 = json.value("image", std::string());
      if (model.empty() || b64.empty()) throw std::invalid_argument("need image and model");
      int w = 0, h = 0;
      std::vector<uint8_t> rgba = easelRemoveBg(b64, model, w, h);
      auto png = encodePNG(rgba, w, h, 4);
      nlohmann::json r = {
          {"image", base64_encode(std::string(png.begin(), png.end()))},
          {"width", w}, {"height", h},
          {"time_ms", std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count()}};
      res.set_content(r.dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 400;
      res.set_content(nlohmann::json({{"error", e.what()}}).dump(), "application/json");
    }
  });
}

// POST /segment {"image": b64, "points": [[x, y, label], ...], "enc": path, "dec": path}
// -> {"mask": b64 gray PNG (255 = selected), "score", "width", "height", "time_ms"}
// The image embedding is cached, so more taps on the same picture are fast.
static void registerSegmentEndpoint(httplib::Server &svr) {
  svr.Post("/segment", [](const httplib::Request &request, httplib::Response &res) {
    try {
      auto t0 = std::chrono::steady_clock::now();
      auto json = nlohmann::json::parse(request.body);
      std::vector<std::array<float, 3>> pts;
      for (auto &p : json.at("points")) pts.push_back({p.at(0).get<float>(), p.at(1).get<float>(), p.size() > 2 ? p.at(2).get<float>() : 1.f});
      if (pts.empty()) throw std::invalid_argument("need at least one point");
      int w = 0, h = 0; float score = 0;
      auto mask = easel_seg::segment(json.at("image").get<std::string>(), json.at("enc").get<std::string>(),
                                     json.at("dec").get<std::string>(), pts, w, h, score);
      auto png = encodePNG(mask, w, h, 1);
      nlohmann::json r = {{"mask", base64_encode(std::string(png.begin(), png.end()))}, {"score", score},
                          {"width", w}, {"height", h},
                          {"time_ms", std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count()}};
      res.set_content(r.dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 400;
      res.set_content(nlohmann::json({{"error", e.what()}}).dump(), "application/json");
    }
  });
}

// POST /erase {"image": b64, "mask": b64 (non-zero = erase), "model": path} -> {"image": b64 RGB PNG}
static void registerEraseEndpoint(httplib::Server &svr) {
  svr.Post("/erase", [](const httplib::Request &request, httplib::Response &res) {
    try {
      auto t0 = std::chrono::steady_clock::now();
      auto json = nlohmann::json::parse(request.body);
      int w = 0, h = 0;
      auto rgb = easel_seg::erase(json.at("image").get<std::string>(), json.at("mask").get<std::string>(),
                                  json.at("model").get<std::string>(), w, h);
      auto png = encodePNG(rgb, w, h, 3);
      nlohmann::json r = {{"image", base64_encode(std::string(png.begin(), png.end()))}, {"width", w}, {"height", h},
                          {"time_ms", std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count()}};
      res.set_content(r.dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 400;
      res.set_content(nlohmann::json({{"error", e.what()}}).dump(), "application/json");
    }
  });
}

// POST /detect {"image": b64, "model": path, "min_score": 0.3} -> {"detections": [{"box": [x1,y1,x2,y2], "score", "class"}]}
static void registerDetectEndpoint(httplib::Server &svr) {
  svr.Post("/detect", [](const httplib::Request &request, httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      int w = 0, h = 0;
      auto dets = easel_seg::detect(json.at("image").get<std::string>(), json.at("model").get<std::string>(),
                                    json.value("min_score", 0.3f), w, h);
      nlohmann::json arr = nlohmann::json::array();
      for (auto &d : dets) arr.push_back({{"box", {d.x1, d.y1, d.x2, d.y2}}, {"score", d.score}, {"class", d.cls}});
      res.set_content(nlohmann::json({{"detections", arr}, {"width", w}, {"height", h}}).dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 400;
      res.set_content(nlohmann::json({{"error", e.what()}}).dump(), "application/json");
    }
  });
}

// POST /pose {"image": b64, "model": path, "min_score": 0.35} -> {"people": [{"box": [...], "score", "keypoints": [[x, y, visible] x 17]}]}
static void registerPoseEndpoint(httplib::Server &svr) {
  svr.Post("/pose", [](const httplib::Request &request, httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      int w = 0, h = 0;
      auto people = easel_seg::pose(json.at("image").get<std::string>(), json.at("model").get<std::string>(), json.value("min_score", 0.35f), w, h);
      nlohmann::json arr = nlohmann::json::array();
      for (auto &p : people) {
        nlohmann::json kp = nlohmann::json::array();
        for (int k = 0; k < 17; ++k) kp.push_back({p.kp[k][0], p.kp[k][1], p.kp[k][2]});
        arr.push_back({{"box", {p.x1, p.y1, p.x2, p.y2}}, {"score", p.score}, {"keypoints", kp}});
      }
      res.set_content(nlohmann::json({{"people", arr}, {"width", w}, {"height", h}}).dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 400;
      res.set_content(nlohmann::json({{"error", e.what()}}).dump(), "application/json");
    }
  });
}

// POST /depth {"image": b64, "model": path, "size": 392} -> {"depth": gray PNG b64}  (Easel 1.96)
static void registerDepthEndpoint(httplib::Server &svr) {
  svr.Post("/depth", [](const httplib::Request &request, httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      auto png = easel_seg::depthPng(json.at("image").get<std::string>(), json.at("model").get<std::string>(), json.value("size", 392));
      res.set_content(nlohmann::json({{"depth", png}}).dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 400;
      res.set_content(nlohmann::json({{"error", e.what()}}).dump(), "application/json");
    }
  });
}

// POST /clothes {"image": b64, "model": path, "width", "height"} -> {"labels": gray PNG b64}  (Easel 2.38)
static void registerClothesEndpoint(httplib::Server &svr) {
  svr.Post("/clothes", [](const httplib::Request &request, httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      auto png = easel_seg::clothesPng(json.at("image").get<std::string>(), json.at("model").get<std::string>(), json.at("width").get<int>(), json.at("height").get<int>());
      res.set_content(nlohmann::json({{"labels", png}}).dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 400;
      res.set_content(nlohmann::json({{"error", e.what()}}).dump(), "application/json");
    }
  });
}

// POST /embed {"image": b64, "model": path} -> {"embedding": [512 floats, unit length]}
static void registerEmbedEndpoint(httplib::Server &svr) {
  svr.Post("/embed", [](const httplib::Request &request, httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      auto e = easel_seg::embedImage(json.at("image").get<std::string>(), json.at("model").get<std::string>());
      res.set_content(nlohmann::json({{"embedding", e}}).dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 400;
      res.set_content(nlohmann::json({{"error", e.what()}}).dump(), "application/json");
    }
  });
}

static void registerUpscaleEndpoint(httplib::Server &svr) {
  svr.Post("/upscale", [](const httplib::Request &req, httplib::Response &res) {
    std::unique_ptr<QnnModel> tempUpscalerApp = nullptr;
    std::unique_lock<std::mutex> inference_lock;

    try {
      if (!req.has_header("X-Image-Width")) {
        throw std::invalid_argument("Missing 'X-Image-Width' header");
      }
      if (!req.has_header("X-Image-Height")) {
        throw std::invalid_argument("Missing 'X-Image-Height' header");
      }
      if (!req.has_header("X-Upscaler-Path")) {
        throw std::invalid_argument("Missing 'X-Upscaler-Path' header");
      }

      int original_width = std::stoi(req.get_header_value("X-Image-Width"));
      int original_height = std::stoi(req.get_header_value("X-Image-Height"));
      std::string upscaler_path = req.get_header_value("X-Upscaler-Path");

      // Check if use_opencl header is present (for MNN models).
      bool use_opencl = false;
      if (req.has_header("X-Use-OpenCL")) {
        std::string opencl_str = req.get_header_value("X-Use-OpenCL");
        use_opencl = (opencl_str == "true" || opencl_str == "1");
      }

      // Determine model type based on file extension.
      bool is_mnn_model = false;
      if (upscaler_path.size() >= 4) {
        std::string ext = upscaler_path.substr(upscaler_path.size() - 4);
        std::transform(ext.begin(), ext.end(), ext.begin(), ::tolower);
        is_mnn_model = (ext == ".mnn");
      }

      QNN_INFO("Binary upscale request: %dx%d, upscaler: %s, type: %s%s",
               original_width, original_height, upscaler_path.c_str(),
               is_mnn_model ? "MNN" : "QNN",
               is_mnn_model && use_opencl ? " (OpenCL)" : "");

      if (!is_mnn_model && !qnn_runtime::isInitialized()) {
        throw std::runtime_error(
            "QNN runtime is not initialized for upscaling");
      }

      // Keep QNN upscaling and generation mutually exclusive. The upscaler is
      // released at the end of this request, so it does not stay resident when
      // the user returns to generation.
      inference_lock = std::unique_lock<std::mutex>(g_generation_mutex);

      std::vector<uint8_t> image_data(req.body.begin(), req.body.end());

      if (image_data.size() != (size_t)original_width * original_height * 3) {
        throw std::invalid_argument(
            "Image data size mismatch. Expected " +
            std::to_string(original_width * original_height * 3) +
            " bytes, got " + std::to_string(image_data.size()) + " bytes");
      }

      // Pre-process: resize if shortest edge < 192.
      const int min_size = 192;
      int process_width = original_width;
      int process_height = original_height;
      std::vector<uint8_t> process_image = image_data;

      if (std::min(original_width, original_height) < min_size) {
        QNN_INFO("Image too small (%dx%d), resizing to min edge %d",
                 original_width, original_height, min_size);
        process_image =
            resizeImageToMinSize(image_data, original_width, original_height,
                                 min_size, process_width, process_height);
        QNN_INFO("Resized to %dx%d for processing", process_width,
                 process_height);
      }

      auto start_time = std::chrono::high_resolution_clock::now();

      xt::xarray<uint8_t> upscaled;

      if (is_mnn_model) {
        upscaled =
            upscaler::upscaleWithMnn(process_image, process_width,
                                     process_height, upscaler_path, use_opencl);
      } else {
        tempUpscalerApp = qnn_runtime::createModel(upscaler_path, "upscaler");
        if (!tempUpscalerApp) {
          throw std::runtime_error("Failed to create upscaler model from: " +
                                   upscaler_path);
        }

        auto status = qnn_runtime::initializeApp("Upscaler", tempUpscalerApp);
        if (status != EXIT_SUCCESS) {
          throw std::runtime_error("Failed to initialize upscaler model");
        }

        upscaled = upscaler::upscaleWithQnn(process_image, process_width,
                                            process_height, tempUpscalerApp);
      }

      auto end_time = std::chrono::high_resolution_clock::now();
      int duration = std::chrono::duration_cast<std::chrono::milliseconds>(
                         end_time - start_time)
                         .count();

      int upscaled_width = process_width * 4;
      int upscaled_height = process_height * 4;

      // Post-process: resize back to target dimensions if needed.
      int final_width = original_width * 4;
      int final_height = original_height * 4;
      std::vector<uint8_t> final_rgb(upscaled.begin(), upscaled.end());

      if (upscaled_width != final_width || upscaled_height != final_height) {
        QNN_INFO("Resizing output from %dx%d to %dx%d", upscaled_width,
                 upscaled_height, final_width, final_height);
        final_rgb =
            resizeImageToTarget(final_rgb, upscaled_width, upscaled_height,
                                final_width, final_height);
      }

      auto encode_start = std::chrono::high_resolution_clock::now();
      std::vector<uint8_t> output_jpeg =
          encodeJPEG(final_rgb, final_width, final_height, 95);
      auto encode_end = std::chrono::high_resolution_clock::now();
      int encode_duration =
          std::chrono::duration_cast<std::chrono::milliseconds>(encode_end -
                                                                encode_start)
              .count();

      QNN_INFO("Upscaling completed in %d ms: %dx%d -> %dx%d", duration,
               original_width, original_height, final_width, final_height);
      QNN_INFO("JPEG encoding time: %d ms, size: %zu KB", encode_duration,
               output_jpeg.size() / 1024);

      res.status = 200;
      res.set_content(std::string(output_jpeg.begin(), output_jpeg.end()),
                      "image/jpeg");
      res.set_header("X-Output-Width", std::to_string(final_width));
      res.set_header("X-Output-Height", std::to_string(final_height));
      res.set_header("X-Duration-Ms", std::to_string(duration));
      res.set_header("Access-Control-Expose-Headers",
                     "X-Output-Width,X-Output-Height,X-Duration-Ms");

      if (tempUpscalerApp) {
        tempUpscalerApp.reset();
        QNN_INFO("Upscaler model released");
      }

    } catch (const std::invalid_argument &e) {
      tempUpscalerApp.reset();
      nlohmann::json err = {
          {"error",
           {{"message", "Invalid Arg: " + std::string(e.what())},
            {"type", "request_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    } catch (const std::exception &e) {
      tempUpscalerApp.reset();
      nlohmann::json err = {
          {"error",
           {{"message", "Server Err: " + std::string(e.what())},
            {"type", "server_error"}}}};
      res.status = 500;
      res.set_content(err.dump(), "application/json");
    }
  });
}

static void registerTokenizeEndpoint(httplib::Server &svr,
                                     TextEncoder *text_encoder) {
  svr.Post("/tokenize", [text_encoder](const httplib::Request &req,
                                       httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(req.body);
      std::string text = json.value("prompt", std::string());
      // Anima counts with the T5 tokenizer against the context length (512),
      // far longer than CLIP's 77.
      const int chunks = text_encoder->max_chunks_ == 0
          ? text_encoder->contextLength(text) / 77 : text_encoder->max_chunks_;
      const int max_len = text_encoder->isAnima() ? anima_text_seq_len
          : chunks * 75 + 2;

      TokenizeInfo info = text_encoder->tokenizeInfo(text, max_len);

      nlohmann::json resp = {{"count", info.count},
                             {"max_length", text_encoder->max_chunks_ == 0 ? 0 : max_len},
                             {"overflow_offset", info.overflow_offset}};
      res.status = 200;
      res.set_content(resp.dump(), "application/json");
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", std::string(e.what())}, {"type", "tokenize_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    }
  });
}

int main(int argc, char **argv) {
  if (!qnn::log::initializeLogging()) {
    std::cerr << "ERROR: Init logging failed!\n";
    return EXIT_FAILURE;
  }
  ServerOptions opts = processCommandLine(argc, argv);

  if (opts.convert_mode) {
    runConvertMode(opts);
    return EXIT_SUCCESS;
  }

  std::unique_ptr<TextEncoder> text_encoder;
  std::unique_ptr<Pipeline> pipeline;
  MNN::Interpreter *safety_interpreter = nullptr;
  MNN::Session *safety_session = nullptr;

  if (opts.upscaler_mode) {
    QNN_INFO("Upscaler mode - skipping MNN and QNN model initialization");
    // QNN upscalers need --lib_dir; MNN-only upscaling runs without it.
    if (!opts.lib_dir.empty() && !qnn_runtime::init(opts.lib_dir))
      showHelpAndExit("Failed get QNN system func ptrs.");
  } else {
    const std::filesystem::path model_dir(opts.model_dir);
    const bool fixed_chunks = opts.isSdxl() && !opts.isMnn() &&
        std::ifstream(model_dir / "qnn_context.txt").peek() != std::ifstream::traits_type::eof();
    // The DiT models use the Qwen3 tokenizer with no 77-token chunking, so
    // /tokenize should count the prompt whole like the MNN formats do.
    int max_chunks = (opts.isMnn() || opts.isDit()) ? 0 : 1;
    if (opts.isSdxl()) {
      if (opts.isMnn()) max_chunks = 0;
      else if (fixed_chunks) max_chunks = 3;
      else if (std::filesystem::exists(model_dir / "154.patch"))
        max_chunks = std::filesystem::exists(model_dir / "231.patch") ? 3 : 2;
    }
    text_encoder = std::make_unique<TextEncoder>(opts.isSdxl(), opts.isAnima(), max_chunks, fixed_chunks);
    try {
      const std::filesystem::path mdir(opts.model_dir);
      text_encoder->loadTokenizer((mdir / "tokenizer.json").string());
      // Anima's LLM adapter is fed by a second (T5) tokenizer.
      if (opts.isAnima())
        text_encoder->loadT5Tokenizer((mdir / "tokenizer_t5.json").string());
    } catch (const std::exception &e) {
      std::cerr << "Failed load tokenizer: " << e.what() << std::endl;
      return EXIT_FAILURE;
    }

    pipeline = createPipeline(opts, *text_encoder);
    // The embedding tables and textual inversions belong to the CLIP encoders
    // the core runs itself; a DiT package ships neither, and its text encoder
    // lives inside the engine.
    if (!opts.isDit()) text_encoder->loadEmbeddingTables(opts.model_dir);

    // Textual-inversion embeddings live two levels above the model dir.
    std::filesystem::path embeddingsPath =
        std::filesystem::path(opts.model_dir).parent_path().parent_path() /
        "embeddings";
    if (opts.isDit()) {
      // no-op: see above
    } else if (std::filesystem::exists(embeddingsPath)) {
      try {
        text_encoder->loadTextualInversions(embeddingsPath.string());
        QNN_INFO("Loaded %zu embeddings (SDXL=%d) from %s",
                 text_encoder->embeddingCount(), opts.isSdxl() ? 1 : 0,
                 embeddingsPath.string().c_str());
      } catch (const std::exception &e) {
        QNN_WARN("Failed to load embeddings: %s", e.what());
      }
    } else {
      QNN_INFO("Embeddings directory not found: %s",
               embeddingsPath.string().c_str());
    }

    if (!opts.safety_checker_path.empty()) {
      safety_interpreter =
          createMnnInterpreterMmap(opts.safety_checker_path.c_str());
      if (!safety_interpreter)
        showHelpAndExit("Failed load Safety MNN: " + opts.safety_checker_path);
      MnnSessionOptions safety_opts;
      safety_opts.num_threads = 1;
      safety_session = createMnnSession(safety_interpreter, safety_opts);
      if (!safety_session) {
        QNN_ERROR("Failed create persistent MNN Safety session!");
      } else {
        QNN_INFO("Persistent MNN Safety session created.");
        auto input =
            safety_interpreter->getSessionInput(safety_session, nullptr);
        safety_interpreter->resizeTensor(input, {1, 224, 224, 3});
        safety_interpreter->resizeSession(safety_session);
        safety_interpreter->releaseModel();
      }
      pipeline->setSafetyChecker(safety_interpreter, safety_session,
                                 opts.nsfw_threshold);
    }

    if (!opts.isMnn() && (!opts.isDit() || !opts.qnn_lib_dir.empty())) {
      const std::string &qnn_lib_dir =
          opts.qnn_lib_dir.empty() ? opts.lib_dir : opts.qnn_lib_dir;
      if (qnn_lib_dir.empty()) showHelpAndExit("Missing QNN library directory");
      if (!qnn_runtime::init(qnn_lib_dir))
        showHelpAndExit("Failed get QNN system func ptrs.");
    }

    if (!pipeline->initialize()) {
      std::cerr << "ERROR: Pipeline initialization failed!\n";
      return EXIT_FAILURE;
    }
  }

  // --- HTTP Server ---
  httplib::Server svr;
  svr.set_default_headers({
      {"Access-Control-Allow-Origin", "*"},
      {"Access-Control-Allow-Methods", "GET, POST, OPTIONS"},
      {"Access-Control-Allow-Headers", "Content-Type, Authorization"},
      {"Access-Control-Max-Age", "86400"},
  });
  svr.Options(R"(.*)", [](const httplib::Request &, httplib::Response &res) {
    res.status = 204;
  });
  svr.Get("/health", [](const httplib::Request &, httplib::Response &res) {
    res.status = 200;
  });

  if (pipeline) registerGenerateEndpoint(svr, pipeline.get());
  if (pipeline) registerMotionEndpoint(svr, pipeline.get());
  registerUpscaleEndpoint(svr);
  registerRemoveBgEndpoint(svr);
  registerSegmentEndpoint(svr);
  registerEraseEndpoint(svr);
  registerDetectEndpoint(svr);
  registerEmbedEndpoint(svr);
  registerPoseEndpoint(svr);
  registerDepthEndpoint(svr);
  registerClothesEndpoint(svr);
  g_easel_make_t2i = [](const std::string &a, const std::string &b) { easel_sdxl::makeT2iUnet(a, b); };
  if (text_encoder) registerTokenizeEndpoint(svr, text_encoder.get());

  std::cout << "Server listening on " << opts.listen_address << ":" << opts.port
            << std::endl;
  svr.listen(opts.listen_address.c_str(), opts.port);

  // --- Cleanup ---
  pipeline.reset();
  if (safety_session) safety_interpreter->releaseSession(safety_session);
  delete safety_interpreter;

  return EXIT_SUCCESS;
}
