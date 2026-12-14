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
#include <thread>
#include <unistd.h>
#include <vector>
#include <MNN/Interpreter.hpp>
#include "MnnUtils.hpp"

namespace easel_probe {
inline double now() { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); }

// 1.89: every line also goes to probe_out.txt (flushed), so a crash or an Android restart does not lose it.
inline std::string &outPath() { static std::string p; return p; }
inline void say(const std::string &line) {
  std::cout << line << std::endl;
  if (!outPath().empty()) { std::ofstream f(outPath(), std::ios::app); f << line << "\n"; f.flush(); }
}
inline long memAvailMb() {
  std::ifstream f("/proc/meminfo"); std::string k; long v; std::string unit;
  while (f >> k >> v) { std::getline(f, unit); if (k == "MemAvailable:") return v / 1024; }
  return -1;
}
inline long rssMb() {
  std::ifstream f("/proc/self/status"); std::string l;
  while (std::getline(f, l)) if (l.rfind("VmRSS:", 0) == 0) return atol(l.c_str() + 6) / 1024;
  return -1;
}
inline std::string mem() { return " free_mb=" + std::to_string(memAvailMb()) + " own_mb=" + std::to_string(rssMb()); }

// mode: cpu<N> | cl_buffer | cl_image | cl_buffer_fp32 | cl_buffer_notune ; optional suffix "_normalmem"
inline void runOne(const std::string &dir, const std::string &mode) {
  const std::string P = "PROBE mode=" + mode + " ";
  say("PROBE begin mode=" + mode + mem());
  const std::string graph = dir + "/unet.mnn", weight = dir + "/unet.mnn.weight";
  double t0 = now();
  std::unique_ptr<MNN::Interpreter> net(createMnnInterpreterMmap(graph.c_str(), weight));
  if (!net) { say(P + "result=cannot_load"); return; }
  MNN::ScheduleConfig config; MNN::BackendConfig backend;
  backend.memory = mode.find("normalmem") != std::string::npos ? MNN::BackendConfig::Memory_Normal : MNN::BackendConfig::Memory_Low;
  backend.precision = mode.find("fp32") != std::string::npos ? MNN::BackendConfig::Precision_High : MNN::BackendConfig::Precision_Low;
  backend.power = MNN::BackendConfig::Power_High;
  config.backendConfig = &backend;
  const bool gpu = mode.rfind("cpu", 0) != 0;
  if (!gpu) {
    config.type = MNN_FORWARD_CPU; config.numThread = std::max(1, atoi(mode.c_str() + 3));
  } else {
    config.type = MNN_FORWARD_OPENCL;
    int m = mode.find("image") != std::string::npos ? MNN_GPU_MEMORY_IMAGE : MNN_GPU_MEMORY_BUFFER;
    m |= mode.find("notune") != std::string::npos ? MNN_GPU_TUNING_NONE : MNN_GPU_TUNING_FAST;
    config.mode = m;  // mode and numThread share one field in MNN
    net->setCacheFile((dir + "/probe_" + mode + ".mnnc").c_str());
  }
  net->setSessionMode(MNN::Interpreter::Session_Resize_Defer);
  say(P + "stage=create_session" + mem());
  auto session = net->createSession(config);
  if (!session) { say(P + "result=no_session"); return; }
  double t1 = now();
  say(P + "stage=resize" + mem());
  net->resizeTensor(net->getSessionInput(session, "encoder_hidden_states"), {1, 77, 2048});
  // 1.90: "_small" = a 512 picture (a quarter of the work and memory), to see if the graphics chip works at all
  if (mode.find("small") != std::string::npos) net->resizeTensor(net->getSessionInput(session, "sample"), {1, 4, 64, 64});
  net->resizeSession(session);
  double t2 = now();
  int used[2] = {-1, -1};
  net->getSessionInfo(session, MNN::Interpreter::BACKENDS, used);
  float memS = 0; net->getSessionInfo(session, MNN::Interpreter::MEMORY, &memS);
  say(P + "load_s=" + std::to_string(t1 - t0) + " resize_s=" + std::to_string(t2 - t1) + " backend_used=" + std::to_string(used[0]) +
      " (0 or 13=processor, 3=graphics chip) session_mb=" + std::to_string(memS) + mem());
  if (gpu && used[0] != MNN_FORWARD_OPENCL) { say(P + "result=graphics_chip_not_available"); return; }
  if (gpu) { say(P + "stage=update_cache"); net->updateCacheFile(session); }
  std::mt19937 rng(7); std::normal_distribution<float> nd(0.f, 1.f);
  for (int run = 0; run < 2; ++run) {
    const std::string R = P + "run=" + std::to_string(run + 1) + " ";
    say(R + "stage=fill_inputs" + mem());
    for (const auto &[name, input] : net->getSessionInputAll(session)) {
      MNN::Tensor host(input, MNN::Tensor::CAFFE);
      if (name == "timestamp") host.host<int32_t>()[0] = 500;
      else { float *p = host.host<float>(); const int n = host.elementSize(); for (int i = 0; i < n; ++i) p[i] = name == "time_ids" ? 1024.f : nd(rng) * 0.5f; }
      input->copyFromHostTensor(&host);
    }
    say(R + "stage=run");
    double a = now();
    const auto code = net->runSession(session);
    double a2 = now();
    say(R + "stage=read_output code=" + std::to_string((int)code) + " run_call_s=" + std::to_string(a2 - a) + mem());
    auto output = net->getSessionOutput(session, "output");
    double mean = 0; int bad = 0, n = 0; std::vector<float> vals;
    if (code == MNN::NO_ERROR && output) {
      output->wait(MNN::Tensor::MAP_TENSOR_READ, true);
      MNN::Tensor host(output, MNN::Tensor::CAFFE);
      output->copyToHostTensor(&host);
      n = host.elementSize(); const float *p = host.host<float>(); vals.assign(p, p + n);
      for (int i = 0; i < n; ++i) { if (std::isfinite(p[i])) mean += std::fabs(p[i]); else ++bad; }
      if (n > bad) mean /= (n - bad);
    }
    double b = now();
    say(R + "code=" + std::to_string((int)code) + " step_s=" + std::to_string(b - a) + " out_mean_abs=" + std::to_string(mean) +
        " bad_values=" + std::to_string(bad) + " of " + std::to_string(n));
    // processor runs store their answer; graphics chip runs compare with it (same input numbers)
    const std::string ref = dir + "/probe_ref" + (mode.find("small") != std::string::npos ? std::string("s") : std::string("")) + std::to_string(run + 1) + ".bin";
    if (!vals.empty() && !gpu && mode.find("normalmem") == std::string::npos) {
      std::ofstream f(ref, std::ios::binary); f.write((const char *)vals.data(), vals.size() * sizeof(float));
    } else if (!vals.empty() && gpu) {
      std::ifstream f(ref, std::ios::binary); std::vector<float> r(vals.size());
      if (f.good() && f.read((char *)r.data(), r.size() * sizeof(float))) {
        double maxd = 0, sumd = 0, sxy = 0, sxx = 0, syy = 0;
        for (size_t i = 0; i < r.size(); ++i) { if (!std::isfinite(vals[i])) continue; const double d = std::fabs(vals[i] - r[i]); maxd = std::max(maxd, d); sumd += d; sxy += vals[i] * r[i]; sxx += vals[i] * vals[i]; syy += r[i] * r[i]; }
        say(R + "compare_with_processor max_diff=" + std::to_string(maxd) + " mean_diff=" + std::to_string(sumd / r.size()) +
            " match=" + std::to_string(sxx > 0 && syy > 0 ? sxy / std::sqrt(sxx * syy) : 0.0) + " (1.0 = same picture data)");
      } else say(R + "compare_with_processor none (run a cpu mode first)");
    }
    if (code != MNN::NO_ERROR) break;
  }
  say("PROBE end mode=" + mode + mem());
}

inline bool maybeRun(const std::string &dir) {
  std::vector<std::string> modes;
  { std::ifstream f(dir + "/probe.txt");
    if (!f.good()) return false;
    std::string l;
    while (std::getline(f, l)) { while (!l.empty() && (l.back() == '\r' || l.back() == ' ')) l.pop_back(); if (!l.empty()) modes.push_back(l); } }
  std::remove((dir + "/probe.txt").c_str());  // 1.89: never leave it behind (a later model import must not start a speed test)
  outPath() = dir + "/probe_out.txt";
  // 1.89: stop this test before Android has to stop Easel
  std::thread([] { for (;;) { std::this_thread::sleep_for(std::chrono::milliseconds(300)); const long m = memAvailMb();
      if (m >= 0 && m < 1200) { say("PROBE result=stopped_low_memory free_mb=" + std::to_string(m) + " own_mb=" + std::to_string(rssMb())); _exit(77); } } }).detach();
  for (auto &m : modes) {
    try { runOne(dir, m); } catch (const std::exception &e) { say("PROBE mode=" + m + " result=exception " + e.what()); }
  }
  return true;
}
}  // namespace easel_probe
#endif
