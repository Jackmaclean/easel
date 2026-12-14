#ifndef EASEL_SPEEDPROBE_HPP
#define EASEL_SPEEDPROBE_HPP
// Easel 1.80: measures one SDXL UNet step in several engine settings (processor threads, graphics chip modes), each in
// this separate process, so a crash of the graphics driver cannot stop the picture engine. Started as
// "--convert <model dir>" when the folder holds probe.txt (one mode per line).
#include <chrono>
#include <cmath>
#include <fstream>
#include <iostream>
#include <random>
#include <string>
#include <vector>
#include <MNN/Interpreter.hpp>
#include "MnnUtils.hpp"

namespace easel_probe {
inline double now() { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); }

// mode: cpu<N> | cl_buffer | cl_image | cl_buffer_fp32 | cl_buffer_notune ; optional suffix "_normalmem"
inline void runOne(const std::string &dir, const std::string &mode) {
  std::cout << "PROBE begin mode=" << mode << std::endl;
  const std::string graph = dir + "/unet.mnn", weight = dir + "/unet.mnn.weight";
  double t0 = now();
  std::unique_ptr<MNN::Interpreter> net(createMnnInterpreterMmap(graph.c_str(), weight));
  if (!net) { std::cout << "PROBE mode=" << mode << " result=cannot_load" << std::endl; return; }
  MNN::ScheduleConfig config; MNN::BackendConfig backend;
  backend.memory = mode.find("normalmem") != std::string::npos ? MNN::BackendConfig::Memory_Normal : MNN::BackendConfig::Memory_Low;
  backend.precision = mode.find("fp32") != std::string::npos ? MNN::BackendConfig::Precision_High : MNN::BackendConfig::Precision_Low;
  backend.power = MNN::BackendConfig::Power_High;
  config.backendConfig = &backend;
  if (mode.rfind("cpu", 0) == 0) {
    config.type = MNN_FORWARD_CPU; config.numThread = std::max(1, atoi(mode.c_str() + 3));
  } else {
    config.type = MNN_FORWARD_OPENCL;
    int m = mode.find("image") != std::string::npos ? MNN_GPU_MEMORY_IMAGE : MNN_GPU_MEMORY_BUFFER;
    m |= mode.find("notune") != std::string::npos ? MNN_GPU_TUNING_NONE : MNN_GPU_TUNING_FAST;
    config.mode = m;  // mode and numThread share one field in MNN
    net->setCacheFile((dir + "/probe_" + mode + ".mnnc").c_str());
  }
  net->setSessionMode(MNN::Interpreter::Session_Resize_Defer);
  auto session = net->createSession(config);
  if (!session) { std::cout << "PROBE mode=" << mode << " result=no_session" << std::endl; return; }
  double t1 = now();
  net->resizeTensor(net->getSessionInput(session, "encoder_hidden_states"), {1, 77, 2048});
  net->resizeSession(session);
  double t2 = now();
  int used[2] = {-1, -1};
  net->getSessionInfo(session, MNN::Interpreter::BACKENDS, used);
  float mem = 0; net->getSessionInfo(session, MNN::Interpreter::MEMORY, &mem);
  std::cout << "PROBE mode=" << mode << " load_s=" << (t1 - t0) << " resize_s=" << (t2 - t1) << " backend_used=" << used[0]
            << " (0=processor, 3=graphics chip) session_mb=" << mem << std::endl;
  if (config.type == MNN_FORWARD_OPENCL && used[0] != MNN_FORWARD_OPENCL) {
    // 1.88: the driver did not load. Do not time the processor fallback under a graphics chip name.
    std::cout << "PROBE mode=" << mode << " result=graphics_chip_not_available" << std::endl; return;
  }
  if (config.type == MNN_FORWARD_OPENCL) net->updateCacheFile(session);
  std::mt19937 rng(7); std::normal_distribution<float> nd(0.f, 1.f);
  for (int run = 0; run < 2; ++run) {
    for (const auto &[name, input] : net->getSessionInputAll(session)) {
      MNN::Tensor host(input, MNN::Tensor::CAFFE);
      if (name == "timestamp") host.host<int32_t>()[0] = 500;
      else { float *p = host.host<float>(); const int n = host.elementSize(); for (int i = 0; i < n; ++i) p[i] = name == "time_ids" ? 1024.f : nd(rng) * 0.5f; }
      input->copyFromHostTensor(&host);
    }
    double a = now();
    const auto code = net->runSession(session);
    auto output = net->getSessionOutput(session, "output");
    double mean = 0; int bad = 0, n = 0;
    if (code == MNN::NO_ERROR && output) {
      MNN::Tensor host(output, MNN::Tensor::CAFFE);
      output->copyToHostTensor(&host);
      n = host.elementSize(); const float *p = host.host<float>();
      for (int i = 0; i < n; ++i) { if (std::isfinite(p[i])) mean += std::fabs(p[i]); else ++bad; }
      if (n > bad) mean /= (n - bad);
    }
    double b = now();
    std::cout << "PROBE mode=" << mode << " run=" << (run + 1) << " code=" << (int)code << " step_s=" << (b - a)
              << " out_mean_abs=" << mean << " bad_values=" << bad << " of " << n << std::endl;
    if (code != MNN::NO_ERROR) break;
  }
  std::cout << "PROBE end mode=" << mode << std::endl;
}

inline bool maybeRun(const std::string &dir) {
  std::ifstream f(dir + "/probe.txt");
  if (!f.good()) return false;
  std::vector<std::string> modes; std::string l;
  while (std::getline(f, l)) { while (!l.empty() && (l.back() == '\r' || l.back() == ' ')) l.pop_back(); if (!l.empty()) modes.push_back(l); }
  for (auto &m : modes) {
    try { runOne(dir, m); } catch (const std::exception &e) { std::cout << "PROBE mode=" << m << " result=exception " << e.what() << std::endl; }
  }
  return true;
}
}  // namespace easel_probe
#endif
