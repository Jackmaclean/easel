// Easel: build an SDXL MNN package from a plain SDXL checkpoint (.safetensors, e.g. from Civitai).
//
// An SDXL package that is already installed is the template: every SDXL checkpoint has the same
// layout, so its graphs (.mnn) and the slot offsets in its weight files are reused. A recipe
// (sdxl_recipe.tsv, made from the template layout) says, for every weight slot, which checkpoint
// tensor goes there and how it is packed. Packing matches MNN's weight quantization byte for byte
// (asymmetric min/max, full linear value set so every slot keeps its size).
#pragma once
#include <algorithm>
#include <cmath>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <functional>
#include <iostream>
#include <map>
#include <memory>
#include <sstream>
#include <string>
#include <vector>

#include "FloatConversion.hpp"
#include "MNN_generated.h"
#include "SafeTensorReader.hpp"

namespace easel_sdxl {

namespace fs = std::filesystem;

struct Source {
  SafeTensorReader reader;
  explicit Source(const std::string &path) : reader(path) {}
  bool has(const std::string &k) const { return !reader.shapeOf(k).empty(); }
  std::vector<int> shape(const std::string &k) const { return reader.shapeOf(k); }
  // Exact half to float (keeps subnormals; the shared reader flushes them).
  static float half(uint16_t h) {
    uint32_t s = (uint32_t)(h & 0x8000) << 16, e = (h >> 10) & 31, m = h & 1023, f;
    if (e == 0) {
      if (m == 0) f = s;
      else { e = 113; while (!(m & 1024)) { m <<= 1; --e; } f = s | (e << 23) | ((m & 1023) << 13); }
    } else if (e == 31) f = s | 0x7f800000u | (m << 13);
    else f = s | ((e + 112) << 23) | (m << 13);
    float out; std::memcpy(&out, &f, 4); return out;
  }
  // Raw tensor: fp16 bits when the file stores fp16, else float32.
  void load(const std::string &k, std::vector<uint16_t> &h16, std::vector<float> &f32) {
    reader.fp16_data.clear(); reader.data.clear();
    reader.read(k, false);  // F16 fills only fp16_data here; F32/BF16/F64 fill data (and a rounded fp16_data)
    if (reader.data.empty()) { h16 = std::move(reader.fp16_data); f32.clear(); }
    else { f32 = std::move(reader.data); h16.clear(); }
  }
  // Tensor as float32, with the recipe transform applied (q/k/v = a third of dim 0, T = transpose 2D).
  std::vector<float> get(const std::string &k, const std::string &xf = "copy") {
    std::vector<uint16_t> h; std::vector<float> v;
    load(k, h, v);
    if (!h.empty()) { v.resize(h.size()); for (size_t i = 0; i < h.size(); ++i) v[i] = half(h[i]); }
    auto sh = reader.shapeOf(k);
    if (xf == "q" || xf == "k" || xf == "v") {
      size_t part = v.size() / 3, i = xf == "q" ? 0 : xf == "k" ? 1 : 2;
      return std::vector<float>(v.begin() + i * part, v.begin() + (i + 1) * part);
    }
    if (xf == "T" && sh.size() == 2) {
      std::vector<float> t(v.size());
      int r = sh[0], c = sh[1];
      for (int i = 0; i < r; ++i)
        for (int j = 0; j < c; ++j) t[(size_t)j * r + i] = v[(size_t)i * c + j];
      return t;
    }
    return v;
  }
  // Raw fp16 bits (exact copy when the checkpoint is fp16).
  std::vector<uint16_t> get16(const std::string &k) {
    std::vector<uint16_t> h; std::vector<float> f;
    load(k, h, f);
    if (!h.empty()) { for (auto &x : h) if (x == 0x8000) x = 0; return h; }  // -0 -> 0, as MNN stores it
    std::vector<uint16_t> out(f.size());
    for (size_t i = 0; i < f.size(); ++i) out[i] = fp32_to_fp16(f[i]);
    return out;
  }
};

// MNN weight quantization (asymmetric, min/max per channel or block), written with the full
// linear value set so the size is fixed: [ndims][dims][count][valueset][packed indexes].
// channels == 0 in the recipe means symmetric (one scale per channel, no offset); pass sym=true.
inline void quantize(const std::vector<float> &w, int bits, int channels, std::string &buf,
                     std::vector<float> &alpha, bool sym = false) {
  const size_t area = w.size() / channels;
  const float threshold = float((1 << (bits - 1)) - 1), clampMin = -threshold - 1;
  const int offset = 1 << (bits - 1), minV = -offset, maxV = offset - 1;
  std::vector<uint8_t> idx(w.size());
  alpha.resize((size_t)channels * (sym ? 1 : 2));
  for (int c = 0; c < channels && sym; ++c) {
    const float *p = w.data() + (size_t)c * area;
    float amax = 0.f;
    for (size_t i = 0; i < area; ++i) amax = std::max(amax, std::fabs(p[i]));
    float scale = amax / threshold;
    alpha[c] = scale;
    for (size_t i = 0; i < area; ++i) {
      int v = 0;
      if (scale > 1e-6f) v = (int)std::fmax(std::fmin(std::round(p[i] / scale), maxV), minV);
      idx[(size_t)c * area + i] = (uint8_t)(v + offset);
    }
  }
  for (int c = 0; c < channels && !sym; ++c) {
    const float *p = w.data() + (size_t)c * area;
    float mn = p[0], mx = p[0];
    for (size_t i = 1; i < area; ++i) { mn = std::min(mn, p[i]); mx = std::max(mx, p[i]); }
    float scale = (mx - mn) / (threshold - clampMin);
    alpha[2 * c] = mn;
    alpha[2 * c + 1] = scale;
    for (size_t i = 0; i < area; ++i) {
      int v = minV;
      if (scale > 1e-6f) v = (int)std::fmax(std::fmin(std::round((p[i] - mn) / scale) + minV, maxV), minV);
      idx[(size_t)c * area + i] = (uint8_t)(v + offset);
    }
  }
  std::ostringstream out;
  const unsigned dims[2] = {(unsigned)channels, (unsigned)area};
  bool use32 = dims[0] > 65535 || dims[1] > 65535;
  out.put((char)2);
  for (unsigned d : dims) {
    if (use32) out.write((const char *)&d, 4);
    else { uint16_t s = (uint16_t)d; out.write((const char *)&s, 2); }
  }
  out.put((char)((1 << bits) & 0xff));
  for (int v = minV; v <= maxV; ++v) out.put((char)(v & 0xff));
  if (bits == 8) {
    out.write((const char *)idx.data(), idx.size());
  } else if (bits == 4) {
    std::string packed((idx.size() + 1) / 2, '\0');
    for (size_t i = 0; i < idx.size(); i += 2)
      packed[i / 2] = (char)((idx[i] << 4) | (i + 1 < idx.size() ? idx[i + 1] : 0));
    out.write(packed.data(), packed.size());
  } else {
    throw std::runtime_error("unsupported bits " + std::to_string(bits));
  }
  buf = out.str();
}

inline std::vector<std::string> split(const std::string &l) {
  std::vector<std::string> t;
  std::stringstream ss(l);
  std::string x;
  while (std::getline(ss, x, '\t')) t.push_back(x);
  return t;
}

struct Graph {
  std::unique_ptr<MNN::NetT> net;
  std::map<std::string, MNN::OpT *> ops;
  void load(const std::string &path) {
    std::ifstream f(path, std::ios::binary);
    std::vector<char> b((std::istreambuf_iterator<char>(f)), {});
    net = MNN::UnPackNet(b.data());
    for (auto &op : net->oplists) ops[op->name] = op.get();
  }
  void save(const std::string &path) {
    flatbuffers::FlatBufferBuilder fbb(1 << 20);
    fbb.Finish(MNN::Net::Pack(fbb, net.get()));
    std::ofstream o(path, std::ios::binary);
    o.write((const char *)fbb.GetBufferPointer(), fbb.GetSize());
  }
};

// progress(fraction, message)
inline void convert(const std::string &dir, const std::function<void(float, const std::string &)> &progress) {
  const fs::path d(dir);
  std::string tpl;
  { std::ifstream t(d / "sdxl_template.txt"); std::getline(t, tpl); }
  if (tpl.empty() || !fs::exists(fs::path(tpl) / "unet.mnn")) throw std::runtime_error("SDXL template package not found: " + tpl);
  const fs::path T(tpl);
  Source src((d / "model.safetensors").string());
  if (!src.has("model.diffusion_model.input_blocks.0.0.weight") || src.shape("model.diffusion_model.input_blocks.0.0.weight")[0] != 320 ||
      !src.has("model.diffusion_model.label_emb.0.0.weight"))
    throw std::runtime_error("This file is not an SDXL checkpoint.");

  std::vector<std::vector<std::string>> rows;
  { std::ifstream r(d / "sdxl_recipe.tsv"); std::string l; while (std::getline(r, l)) if (!l.empty()) rows.push_back(split(l)); }
  if (rows.empty()) throw std::runtime_error("SDXL recipe missing");

  // Files copied from the template unchanged
  // The VAE also comes from the template: packaged SDXL VAEs are the fp16-safe one; a checkpoint's own
  // VAE can overflow (black pictures) when the phone runs it in fp16.
  for (const char *f : {"tokenizer.json", "vae_tile_size.txt", "SDXL", "clip_2.mnn", "vae_decoder.mnn", "vae_encoder.mnn"})
    if (fs::exists(T / f)) fs::copy_file(T / f, d / f, fs::copy_options::overwrite_existing);

  // ---- external weight files: write slots in offset order
  std::map<std::string, std::vector<std::vector<std::string> *>> ext;
  for (auto &r : rows) if (r[0] == "E") ext[r[1]].push_back(&r);
  size_t total = rows.size(), done = 0;
  int missing = 0;
  for (auto &[file, list] : ext) {
    std::sort(list.begin(), list.end(), [](auto *a, auto *b) { return std::stoll((*a)[2]) < std::stoll((*b)[2]); });
    std::ifstream tw(T / file, std::ios::binary);  // template weights: used for parts the checkpoint lacks
    std::ofstream out(d / (file + ".part"), std::ios::binary);
    for (auto *rp : list) {
      auto &r = *rp;
      const long long off = std::stoll(r[2]);
      // Gaps hold model-independent data (CLIP-G: the 77x77 attention mask in each layer): copy from the template
      if ((long long)out.tellp() < off) {
        const long long at = out.tellp();
        std::string b(off - at, '\0');
        tw.clear(); tw.seekg(at);
        tw.read(&b[0], b.size());
        out.write(b.data(), b.size());
      }
      if ((long long)out.tellp() != off) throw std::runtime_error(file + ": slot offset mismatch at " + r[2]);
      const std::string &kind = r[3];
      auto copyTemplate = [&](size_t n) {
        std::string b(n, '\0');
        tw.clear(); tw.seekg(off);
        tw.read(&b[0], n);
        out.write(b.data(), n);
        ++missing;
      };
      if (kind == "conv") {
        int bits = std::stoi(r[4]), ch = std::stoi(r[5]);
        size_t wb = std::stoull(r[6]), ab = std::stoull(r[7]), bb = std::stoull(r[8]);
        const bool sym = ch == 0;
        if (sym) ch = (int)(ab / 4);
        if (!src.has(r[9])) { copyTemplate(wb + ab + bb); }
        else {
          std::string buf; std::vector<float> alpha;
          quantize(src.get(r[9], r[11]), bits, ch, buf, alpha, sym);
          if (buf.size() != wb || alpha.size() * 4 != ab) throw std::runtime_error("size mismatch for " + r[9]);
          out.write(buf.data(), buf.size());
          out.write((const char *)alpha.data(), ab);
          std::vector<float> bias(bb / 4, 0.f);
          if (r[10] != "-" && src.has(r[10])) {
            auto b = src.get(r[10], r[11]);
            if (b.size() * 4 != bb) throw std::runtime_error("bias size mismatch for " + r[10]);
            bias = b;
          }
          out.write((const char *)bias.data(), bb);
        }
      } else if (kind == "ln") {
        size_t gb = std::stoull(r[4]), bb = std::stoull(r[5]);
        if (!src.has(r[6])) copyTemplate(gb + bb);
        else {
          auto g = src.get(r[6]), b = src.get(r[7]);
          if (g.size() * 4 != gb || b.size() * 4 != bb) throw std::runtime_error("norm size mismatch for " + r[6]);
          out.write((const char *)g.data(), gb);
          out.write((const char *)b.data(), bb);
        }
      } else if (kind == "f32") {
        size_t n = std::stoull(r[4]);
        if (!src.has(r[5])) copyTemplate(n);
        else {
          auto v = src.get(r[5]);
          if (v.size() * 4 != n) throw std::runtime_error("size mismatch for " + r[5]);
          out.write((const char *)v.data(), n);
        }
      }
      if (++done % 25 == 0) progress(0.9f * done / total, "Converting " + file);
    }
    {
      const long long at = out.tellp(), end = (long long)fs::file_size(T / file);
      if (at < end) {
        std::string b(end - at, '\0');
        tw.clear(); tw.seekg(at);
        tw.read(&b[0], b.size());
        out.write(b.data(), b.size());
      }
    }
    out.close();
    if (fs::file_size(d / (file + ".part")) != fs::file_size(T / file)) throw std::runtime_error(file + ": size differs from the template");
    fs::rename(d / (file + ".part"), d / file);
  }

  // ---- graphs with weights inside: load the template graph, swap weights, save
  std::map<std::string, std::vector<std::vector<std::string> *>> gr;
  for (auto &r : rows) if (r[0] == "G") gr[r[1]].push_back(&r);
  for (const char *g : {"unet.mnn", "clip.mnn"}) {
    Graph G;
    G.load((T / g).string());
    for (auto *rp : gr[g]) {
      auto &r = *rp;
      auto it = G.ops.find(r[2]);
      if (it == G.ops.end()) throw std::runtime_error(std::string(g) + ": op not in template: " + r[2]);
      MNN::OpT *op = it->second;
      const std::string &kind = r[3];
      if (kind == "conv16") {
        if (!src.has(r[6])) { ++missing; continue; }
        auto c = op->main.AsConvolution2D();
        auto h = src.get16(r[6]);
        if (h.size() != std::stoull(r[4])) throw std::runtime_error("size mismatch for " + r[6]);
        c->quanParameter->buffer.assign((int8_t *)h.data(), (int8_t *)h.data() + h.size() * 2);
        if (r[7] != "-" && src.has(r[7])) {
          auto b = src.get(r[7]);
          if (b.size() != c->bias.size()) throw std::runtime_error("bias size mismatch for " + r[7]);
          c->bias = b;
        }
      } else if (kind == "ln") {
        if (!src.has(r[5])) { ++missing; continue; }
        auto l = op->main.AsLayerNorm();
        auto gm = src.get(r[5]), bt = src.get(r[6]);
        if (gm.size() != l->gamma.size() || bt.size() != l->beta.size()) throw std::runtime_error("norm size mismatch for " + r[5]);
        l->gamma = gm; l->beta = bt;
      } else if (kind == "blob16") {
        if (!src.has(r[5])) { ++missing; continue; }
        auto bl = op->main.AsBlob();
        auto h = src.get16(r[5]);
        if (h.size() * 2 != bl->uint8s.size()) throw std::runtime_error("size mismatch for " + r[5]);
        std::memcpy(bl->uint8s.data(), h.data(), bl->uint8s.size());
      } else if (kind == "blob32") {
        if (!src.has(r[5])) { ++missing; continue; }
        auto bl = op->main.AsBlob();
        auto v = src.get(r[5]);
        if (v.size() != bl->float32s.size()) throw std::runtime_error("size mismatch for " + r[5]);
        bl->float32s = v;
      }
      if (++done % 25 == 0) progress(0.9f * done / total, std::string("Converting ") + g);
    }
    G.save((d / (std::string(g) + ".part")).string());
    fs::rename(d / (std::string(g) + ".part"), d / g);
  }

  // ---- whole files: token and position embeddings
  for (auto &r : rows) {
    if (r[0] != "B") continue;
    const fs::path out = d / r[1];
    if (!src.has(r[3])) { fs::copy_file(T / r[1], out, fs::copy_options::overwrite_existing); ++missing; continue; }
    std::ofstream o(out, std::ios::binary);
    if (r[2] == "f16") { auto h = src.get16(r[3]); o.write((const char *)h.data(), h.size() * 2); }
    else { auto v = src.get(r[3]); o.write((const char *)v.data(), v.size() * 4); }
  }
  std::cout << "SDXL import: " << rows.size() << " slots, " << missing << " taken from the template" << std::endl;
  progress(1.f, "Done");
}

}  // namespace easel_sdxl
