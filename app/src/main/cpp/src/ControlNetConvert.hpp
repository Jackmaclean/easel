#pragma once
// Easel: builds controlnet.mnn.weight from an official SD 1.5 ControlNet
// (diffusers safetensors) using the proven weight map in ControlNetStructure.hpp.
#include <cmath>
#include <cstdint>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>
#include "ControlNetStructure.hpp"
#include "SafeTensorReader.hpp"

namespace easel_cn {

// MNN asymmetric block int8 (same bytes MNNConvert writes):
// [header + indices] then [min, step] per block, step = (max - min) / 255,
// index = floor((w - min) / step + 0.5).
inline void writeConv(std::ofstream &out, const std::vector<float> &w, int oc, int k, int block) {
  const int bn = k / block;
  const int rows = oc * bn;
  std::vector<uint8_t> hdr;
  hdr.push_back(2);
  auto put = [&](int v) {
    if (rows > 65535 || block > 65535) { uint32_t d = v; for (int i = 0; i < 4; ++i) hdr.push_back((d >> (8 * i)) & 0xFF); }
    else { uint16_t d = (uint16_t)v; hdr.push_back(d & 0xFF); hdr.push_back(d >> 8); }
  };
  put(rows); put(block);
  hdr.push_back(0);  // 256 values
  for (int v = -128; v <= 127; ++v) hdr.push_back((uint8_t)(int8_t)v);
  out.write(reinterpret_cast<const char *>(hdr.data()), hdr.size());
  std::vector<uint8_t> q((size_t)rows * block);
  std::vector<float> alpha((size_t)rows * 2);
  for (int r = 0; r < rows; ++r) {
    const float *p = w.data() + (size_t)r * block;
    float mn = p[0], mx = p[0];
    for (int i = 1; i < block; ++i) { mn = std::min(mn, p[i]); mx = std::max(mx, p[i]); }
    float sc = (mx - mn) / 255.f;
    alpha[r * 2] = mn; alpha[r * 2 + 1] = sc;
    for (int i = 0; i < block; ++i) {
      int v = sc > 0.f ? (int)std::floor((p[i] - mn) / sc + 0.5f) : 0;
      q[(size_t)r * block + i] = (uint8_t)std::max(0, std::min(255, v));
    }
  }
  out.write(reinterpret_cast<const char *>(q.data()), q.size());
  out.write(reinterpret_cast<const char *>(alpha.data()), alpha.size() * sizeof(float));
}

inline void convert(const std::string &dir) {
  SafeTensorReader reader(dir + "/controlnet.safetensors");
  std::ofstream out(dir + "/controlnet.mnn.weight.tmp", std::ios::binary);
  if (!out) throw std::runtime_error("cannot write weight file");
  int n = 0;
  const auto &st = controlnetStructure();
  for (const auto &e : st) {
    if (e.conv) {
      reader.read(e.w);
      std::vector<float> w = reader.data;
      if ((int)w.size() != e.oc * e.k) throw std::runtime_error(std::string("size mismatch: ") + e.w);
      if (e.transpose) {  // stored [k, oc] -> [oc, k]
        std::vector<float> t(w.size());
        for (int i = 0; i < e.k; ++i)
          for (int o = 0; o < e.oc; ++o) t[(size_t)o * e.k + i] = w[(size_t)i * e.oc + o];
        w.swap(t);
      }
      writeConv(out, w, e.oc, e.k, e.block);
      if (e.bias_bytes > 0) {
        reader.read(e.b);
        out.write(reinterpret_cast<const char *>(reader.data.data()), reader.data.size() * sizeof(float));
      }
    } else {
      for (const auto &name : e.raw) {
        reader.read(name);
        out.write(reinterpret_cast<const char *>(reader.data.data()), reader.data.size() * sizeof(float));
      }
    }
    if (++n % 20 == 0) std::cout << "ControlNet " << n << "/" << st.size() << std::endl;
  }
  out.close();
  std::rename((dir + "/controlnet.mnn.weight.tmp").c_str(), (dir + "/controlnet.mnn.weight").c_str());
  std::ofstream(dir + "/finished").close();
  std::cout << "ControlNet converted" << std::endl;
}

}  // namespace easel_cn
