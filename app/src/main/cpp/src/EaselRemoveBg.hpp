// Easel: background removal core (U2-Net family on MNN CPU).
#pragma once
#include <MNN/Interpreter.hpp>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>
#include "MnnUtils.hpp"
#include "SDUtils.hpp"

// Returns RGBA pixels; sets w, h.
inline std::vector<uint8_t> easelRemoveBg(const std::string &b64, const std::string &model, int &w, int &h) {
  int ch = 0;
  std::string bin = base64_decode(b64);
  uint8_t *px = stbi_load_from_memory(reinterpret_cast<const uint8_t *>(bin.data()), (int)bin.size(),
                                      &w, &h, &ch, 3);
  if (!px) throw std::invalid_argument("cannot decode image");
  std::vector<uint8_t> rgb(px, px + (size_t)w * h * 3);
  stbi_image_free(px);

  const int S = 320;
  const float mean[3] = {0.485f, 0.456f, 0.406f}, stdv[3] = {0.229f, 0.224f, 0.225f};
  std::vector<float> input((size_t)3 * S * S);
  for (int y = 0; y < S; ++y) {
    float fy = (y + 0.5f) * h / S - 0.5f;
    int y0 = std::max(0, std::min(h - 1, (int)std::floor(fy))), y1 = std::min(h - 1, y0 + 1);
    float wy = std::max(0.f, std::min(1.f, fy - y0));
    for (int x = 0; x < S; ++x) {
      float fx = (x + 0.5f) * w / S - 0.5f;
      int x0 = std::max(0, std::min(w - 1, (int)std::floor(fx))), x1 = std::min(w - 1, x0 + 1);
      float wx = std::max(0.f, std::min(1.f, fx - x0));
      for (int c = 0; c < 3; ++c) {
        auto at = [&](int yy, int xx) { return rgb[((size_t)yy * w + xx) * 3 + c] / 255.0f; };
        float v = (1 - wy) * ((1 - wx) * at(y0, x0) + wx * at(y0, x1)) + wy * ((1 - wx) * at(y1, x0) + wx * at(y1, x1));
        input[(size_t)c * S * S + (size_t)y * S + x] = (v - mean[c]) / stdv[c];
      }
    }
  }

  std::unique_ptr<MNN::Interpreter> net(createMnnInterpreterMmap(model.c_str()));
  if (!net) throw std::runtime_error("cannot load model " + model);
  MnnSessionOptions opts;
  MNN::Session *session = createMnnSession(net.get(), opts);
  if (!session) throw std::runtime_error("cannot create session");
  auto in = net->getSessionInput(session, nullptr);
  net->resizeTensor(in, {1, 3, S, S});
  net->resizeSession(session);
  MNN::Tensor in_host(in, MNN::Tensor::CAFFE);
  memcpy(in_host.host<float>(), input.data(), input.size() * sizeof(float));
  in->copyFromHostTensor(&in_host);
  net->runSession(session);
  auto outs = net->getSessionOutputAll(session);
  MNN::Tensor *out = nullptr;
  if (outs.count("1959")) out = outs["1959"];
  if (!out && !outs.empty()) {
    std::string best;
    for (auto &kv : outs)
      if (best.empty() || kv.first < best) best = kv.first;
    out = outs[best];
  }
  if (!out) throw std::runtime_error("model has no output");
  MNN::Tensor out_host(out, MNN::Tensor::CAFFE);
  out->copyToHostTensor(&out_host);
  const float *m = out_host.host<float>();
  float mn = 1e9f, mx = -1e9f;
  for (int i = 0; i < S * S; ++i) { mn = std::min(mn, m[i]); mx = std::max(mx, m[i]); }
  float rng = std::max(1e-8f, mx - mn);
  // Easel: fill small enclosed holes (a figure turned hollow). Holes under 3%
  // of the picture count as part of the subject; bigger gaps stay cut out.
  std::vector<float> al((size_t)S * S);
  for (int i = 0; i < S * S; ++i) al[i] = (m[i] - mn) / rng;
  {
    std::vector<int> comp((size_t)S * S, -1);
    std::vector<int> stack;
    int id = 0;
    for (int start = 0; start < S * S; ++start) {
      if (al[start] >= 0.5f || comp[start] >= 0) continue;
      bool border = false;
      std::vector<int> members;
      stack.push_back(start); comp[start] = id;
      while (!stack.empty()) {
        int p = stack.back(); stack.pop_back(); members.push_back(p);
        int x = p % S, y = p / S;
        if (x == 0 || y == 0 || x == S - 1 || y == S - 1) border = true;
        const int nb[4] = {p - 1, p + 1, p - S, p + S};
        const bool ok[4] = {x > 0, x < S - 1, y > 0, y < S - 1};
        for (int k = 0; k < 4; ++k)
          if (ok[k] && comp[nb[k]] < 0 && al[nb[k]] < 0.5f) { comp[nb[k]] = id; stack.push_back(nb[k]); }
      }
      if (!border && members.size() < (size_t)(S * S * 0.03f))
        for (int q : members) al[q] = 1.f;
      ++id;
    }
  }
  std::vector<uint8_t> rgba((size_t)w * h * 4);
  for (int y = 0; y < h; ++y) {
    float fy = (y + 0.5f) * S / h - 0.5f;
    int y0 = std::max(0, std::min(S - 1, (int)std::floor(fy))), y1 = std::min(S - 1, y0 + 1);
    float wy = std::max(0.f, std::min(1.f, fy - y0));
    for (int x = 0; x < w; ++x) {
      float fx = (x + 0.5f) * S / w - 0.5f;
      int x0 = std::max(0, std::min(S - 1, (int)std::floor(fx))), x1 = std::min(S - 1, x0 + 1);
      float wx = std::max(0.f, std::min(1.f, fx - x0));
      auto at = [&](int yy, int xx) { return al[yy * S + xx]; };
      float a = (1 - wy) * ((1 - wx) * at(y0, x0) + wx * at(y0, x1)) + wy * ((1 - wx) * at(y1, x0) + wx * at(y1, x1));
      size_t i = (size_t)y * w + x;
      rgba[i * 4 + 0] = rgb[i * 3 + 0];
      rgba[i * 4 + 1] = rgb[i * 3 + 1];
      rgba[i * 4 + 2] = rgb[i * 3 + 2];
      rgba[i * 4 + 3] = (uint8_t)std::lround(std::max(0.f, std::min(1.f, a)) * 255.f);
    }
  }
  net->releaseSession(session);
  return rgba;
}
