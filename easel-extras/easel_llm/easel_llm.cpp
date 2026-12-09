// Easel offline prompt enhancer: tiny MNN-LLM runner.
// usage: libeasel_llm.so <config.json>   (reads JSON {"system","user","max_tokens"} from stdin)
// prints only the model's answer.
#include <llm/llm.hpp>
#include <iostream>
#include <iterator>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include "json.hpp"
using namespace MNN::Transformer;
int main(int argc, char **argv) {
  if (argc < 2) { std::cerr << "usage: easel_llm config.json < request.json\n"; return 2; }
  std::string in((std::istreambuf_iterator<char>(std::cin)), std::istreambuf_iterator<char>());
  auto req = nlohmann::json::parse(in);
  std::unique_ptr<Llm> llm(Llm::createLLM(argv[1]));
  if (!llm) { std::cerr << "cannot create llm\n"; return 1; }
  std::string cfg = argv[1];
  std::string dir = cfg.find('/') == std::string::npos ? std::string(".") : cfg.substr(0, cfg.rfind('/'));
  std::string tmp = dir + "/tmp";
  mkdir(tmp.c_str(), 0755);
  nlohmann::json extra = {{"tmp_path", tmp}, {"use_mmap", req.value("use_mmap", false)}, {"thread_num", 4},
                          {"precision", "low"}, {"prompt_template", "%s"},
                          {"sampler_type", "mixed"},
                          {"mixed_samplers", {"penalty", "topK", "temperature"}},
                          {"penalty", req.value("penalty", 1.35)}, {"topK", req.value("top_k", 4)},
                          {"temperature", req.value("temperature", 0.15)}};
  llm->set_config(extra.dump());
  if (!llm->load()) { std::cerr << "cannot load model\n"; return 1; }
  // Qwen chat format, built here so it works with old and new model configs.
  std::string prompt;
  if (req.contains("system"))
    prompt += "<|im_start|>system\n" + req["system"].get<std::string>() + "<|im_end|>\n";
  prompt += "<|im_start|>user\n" + req.value("user", std::string()) + "<|im_end|>\n<|im_start|>assistant\n";
  std::ostringstream os;
  llm->response(prompt, &os, nullptr, req.value("max_tokens", 120));
  std::cout << os.str() << std::flush;
  return 0;
}
