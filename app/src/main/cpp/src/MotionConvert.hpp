#pragma once
// Easel Motion: builds motion.weight from ByteDance AnimateDiff-Lightning (diffusers safetensors)
// with a recipe proven byte-identical to MNNConvert (symmetric int8 blocks of 32,
// scale = absmax / 127, q = round-half-away(w / scale) + 128).
#include <cmath>
#include <cstdint>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>
#include "SafeTensorReader.hpp"
#include "json.hpp"

namespace easel_motion {

inline void writeQ8(std::ofstream &out, const std::vector<float> &w, int oc, int k, int block = 32) {
  const int rows = oc * (k / block);
  std::vector<uint8_t> hdr;
  hdr.push_back(2);
  auto put = [&](int v) {
    if (rows > 65535 || block > 65535) { uint32_t d = v; for (int i = 0; i < 4; ++i) hdr.push_back((d >> (8 * i)) & 0xFF); }
    else { uint16_t d = (uint16_t)v; hdr.push_back(d & 0xFF); hdr.push_back(d >> 8); }
  };
  put(rows); put(block);
  hdr.push_back(0);
  for (int v = -128; v <= 127; ++v) hdr.push_back((uint8_t)(int8_t)v);
  out.write(reinterpret_cast<const char *>(hdr.data()), hdr.size());
  std::vector<uint8_t> q((size_t)rows * block);
  std::vector<float> sc(rows);
  for (int r = 0; r < rows; ++r) {
    const float *p = w.data() + (size_t)r * block;
    float mx = 0.f;
    for (int i = 0; i < block; ++i) mx = std::max(mx, std::fabs(p[i]));
    float s = mx / 127.0f;
    sc[r] = s;
    for (int i = 0; i < block; ++i) {
      float f = s > 0.f ? p[i] / s : 0.f;
      float rq = f >= 0.f ? std::floor(f + 0.5f) : -std::floor(-f + 0.5f);
      int v = (int)std::max(-128.f, std::min(127.f, rq)) + 128;
      q[(size_t)r * block + i] = (uint8_t)v;
    }
  }
  out.write(reinterpret_cast<const char *>(q.data()), q.size());
  out.write(reinterpret_cast<const char *>(sc.data()), sc.size() * sizeof(float));
}

// dir holds motion.safetensors, motion_recipe.json, motion_pe.bin; writes motion.weight
inline void convert(const std::string &dir) {
  SafeTensorReader reader(dir + "/motion.safetensors");
  std::ifstream rf(dir + "/motion_recipe.json");
  nlohmann::json recipe = nlohmann::json::parse(rf);
  std::ifstream pf(dir + "/motion_pe.bin", std::ios::binary);
  std::vector<char> pe((std::istreambuf_iterator<char>(pf)), std::istreambuf_iterator<char>());
  if (pe.size() != (size_t)32 * (320 + 640 + 1280) * 4) throw std::runtime_error("motion_pe.bin size");
  std::ofstream out(dir + "/motion.weight.tmp", std::ios::binary);
  if (!out) throw std::runtime_error("cannot write motion.weight");
  auto writeF = [&](const std::vector<float> &v) { out.write(reinterpret_cast<const char *>(v.data()), v.size() * sizeof(float)); };
  size_t n = 0;
  for (const auto &e : recipe) {
    const std::string kind = e[0];
    if (kind == "q8") {
      const std::string wn = e[1], bn = e[2];
      const int oc = e[3], ic = e[4];
      reader.read(wn);
      if ((int)reader.data.size() != oc * ic) throw std::runtime_error("size mismatch: " + wn);
      writeQ8(out, reader.data, oc, ic);
      if (!bn.empty()) { reader.read(bn); writeF(reader.data); }
      else { std::vector<float> z(oc, 0.f); writeF(z); }
    } else if (kind == "ln") {
      reader.read(e[1].get<std::string>()); writeF(reader.data);
      reader.read(e[2].get<std::string>()); writeF(reader.data);
    } else if (kind == "raw") {
      reader.read(e[1].get<std::string>()); writeF(reader.data);
    } else if (kind == "pe") {
      const int c = e[1];
      size_t off = c == 320 ? 0 : (c == 640 ? (size_t)32 * 320 * 4 : (size_t)32 * (320 + 640) * 4);
      out.write(pe.data() + off, (size_t)32 * c * 4);
    } else throw std::runtime_error("unknown recipe kind " + kind);
    if (++n % 30 == 0) std::cout << "Motion " << n << "/" << recipe.size() << std::endl;
  }
  out.close();
  std::rename((dir + "/motion.weight.tmp").c_str(), (dir + "/motion.weight").c_str());
  std::cout << "Motion done" << std::endl;
}

}  // namespace easel_motion
