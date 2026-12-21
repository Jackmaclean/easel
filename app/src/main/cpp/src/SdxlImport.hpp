// Easel: build an SDXL MNN package from a plain SDXL checkpoint (.safetensors, e.g. from Civitai).
//
// An SDXL package that is already installed is the template: every SDXL checkpoint has the same
// layout, so its graphs (.mnn) and the slot offsets in its weight files are reused. A recipe
// (sdxl_recipe.tsv, made from the template layout) says, for every weight slot, which checkpoint
// tensor goes there and how it is packed. Packing matches MNN's weight quantization byte for byte
// (asymmetric min/max, full linear value set so every slot keeps its size).
#pragma once
#include <thread>
#include <mutex>
#include <atomic>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <filesystem>
#include <set>
#include <chrono>
#include <fcntl.h>
#include <unistd.h>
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
// needs LoraRuntime.hpp included first (main.cpp)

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
    // Easel 1.111: multiply by the inverse and clamp as integers (was a divide, fmin and fmax per weight)
    uint8_t *q = idx.data() + (size_t)c * area;
    if (scale > 1e-6f) {
      const float inv = 1.f / scale;
      for (size_t i = 0; i < area; ++i) {
        int v = (int)std::round(p[i] * inv);
        v = v < minV ? minV : (v > maxV ? maxV : v);
        q[i] = (uint8_t)(v + offset);
      }
    } else std::memset(q, offset, area);
  }
  for (int c = 0; c < channels && !sym; ++c) {
    const float *p = w.data() + (size_t)c * area;
    float mn = p[0], mx = p[0];
    for (size_t i = 1; i < area; ++i) { mn = std::min(mn, p[i]); mx = std::max(mx, p[i]); }
    float scale = (mx - mn) / (threshold - clampMin);
    alpha[2 * c] = mn;
    alpha[2 * c + 1] = scale;
    uint8_t *q = idx.data() + (size_t)c * area;
    if (scale > 1e-6f) {
      const float inv = 1.f / scale;
      for (size_t i = 0; i < area; ++i) {
        int v = (int)std::round((p[i] - mn) * inv) + minV;
        v = v < minV ? minV : (v > maxV ? maxV : v);
        q[i] = (uint8_t)(v + offset);
      }
    } else std::memset(q, minV + offset, area);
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

// Easel 1.76: makes the UNet graph that takes a T2I-Adapter (pose control). It is the same graph with four more
// inputs, each added to one tensor of the down path / middle block. Nothing else changes, so the weights file is shared.
// Works on any SDXL unet.mnn that kept the usual tensor names.
inline void makeT2iUnet(const std::string &src, const std::string &dst) {
  Graph g; g.load(src);
  if (!g.net) throw std::runtime_error("cannot read " + src);
  auto &net = *g.net;
  struct Point { const char *input; const char *tensor; std::vector<int32_t> dims; };
  const Point pts[4] = {
      {"adapter_0", "/unet/down_blocks.0/downsamplers.0/conv/Conv_output_0", {1, 320, 64, 64}},
      {"adapter_1", "/unet/down_blocks.1/attentions.1/Add_output_0", {1, 640, 64, 64}},
      {"adapter_2", "/unet/down_blocks.2/attentions.1/Add_output_0", {1, 1280, 32, 32}},
      {"adapter_3", "/unet/mid_block/resnets.1/Add_1_output_0", {1, 1280, 32, 32}}};
  auto addTensor = [&](const std::string &n) { net.tensorName.push_back(n); return (int)net.tensorName.size() - 1; };
  for (auto &p : pts) {
    int t = -1;
    for (size_t i = 0; i < net.tensorName.size(); ++i) if (net.tensorName[i] == p.tensor) { t = (int)i; break; }
    if (t < 0) throw std::runtime_error(std::string("this graph has no tensor ") + p.tensor);
    size_t pos = net.oplists.size(); bool c4 = false;
    for (size_t i = 0; i < net.oplists.size() && pos == net.oplists.size(); ++i)
      for (int o : net.oplists[i]->outputIndexes) if (o == t) { pos = i; c4 = net.oplists[i]->type == MNN::OpType_Convolution; }
    if (pos == net.oplists.size()) throw std::runtime_error(std::string("no op makes ") + p.tensor);
    const auto fmt = net.oplists[pos]->defaultDimentionFormat;
    std::vector<std::unique_ptr<MNN::OpT>> fresh;
    const int tin = addTensor(p.input);
    {
      auto op = std::make_unique<MNN::OpT>();
      op->type = MNN::OpType_Input; op->name = p.input; op->outputIndexes = {tin}; op->defaultDimentionFormat = fmt;
      auto *ip = new MNN::InputT; ip->dims = p.dims; ip->dtype = MNN::DataType_DT_FLOAT; ip->dformat = MNN::MNN_DATA_FORMAT_NCHW;
      op->main.type = MNN::OpParameter_Input; op->main.value = ip;
      fresh.push_back(std::move(op));
    }
    int addend = tin;
    if (c4) {   // a convolution output is in the packed layout: bring the new input to the same layout first
      const int tc = addTensor(std::string(p.input) + "___tr4");
      auto op = std::make_unique<MNN::OpT>();
      op->type = MNN::OpType_ConvertTensor; op->name = std::string(p.input) + "___tr4"; op->inputIndexes = {tin}; op->outputIndexes = {tc}; op->defaultDimentionFormat = fmt;
      auto *cp = new MNN::TensorConvertInfoT; cp->source = MNN::MNN_DATA_FORMAT_NCHW; cp->dest = MNN::MNN_DATA_FORMAT_NC4HW4;
      op->main.type = MNN::OpParameter_TensorConvertInfo; op->main.value = cp;
      fresh.push_back(std::move(op));
      addend = tc;
    }
    const std::string sum_name = std::string(p.tensor) + "__plus_" + p.input;
    const int tout = addTensor(sum_name);
    int rewired = 0;
    for (auto &op : net.oplists) for (auto &ix : op->inputIndexes) if (ix == t) { ix = tout; ++rewired; }
    if (rewired == 0) throw std::runtime_error(std::string("nothing reads ") + p.tensor);
    {
      auto op = std::make_unique<MNN::OpT>();
      op->type = MNN::OpType_BinaryOp; op->name = sum_name; op->inputIndexes = {t, addend}; op->outputIndexes = {tout}; op->defaultDimentionFormat = fmt;
      auto *bp = new MNN::BinaryOpT; bp->opType = MNN::BinaryOpOperation_ADD; bp->T = MNN::DataType_DT_FLOAT;
      op->main.type = MNN::OpParameter_BinaryOp; op->main.value = bp;
      fresh.push_back(std::move(op));
    }
    net.oplists.insert(net.oplists.begin() + pos + 1, std::make_move_iterator(fresh.begin()), std::make_move_iterator(fresh.end()));
  }
  net.tensorNumber = (int)net.tensorName.size();
  g.save(dst + ".tmp");
  fs::rename(dst + ".tmp", dst);
}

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


// ---------------------------------------------------------------- SDXL LoRAs at paint time
// The UNet weights are packed per slot (see quantize). A LoRA set is applied to a working copy of
// unet.mnn.weight: slots changed by the previous set are restored from the base file, then every slot a
// LoRA touches is unpacked, gets up*down*scale added, and is packed back into the same bytes.

// Unpacks one slot's weights (MNN quant blob + scales) to floats.
inline std::vector<float> dequantize(const std::string &buf, const std::vector<float> &alpha, int bits, int channels, bool sym) {
  const int n = 1 << bits;
  auto parse = [&](bool use32, size_t &elements, size_t &hdr) {
    hdr = 1 + (use32 ? 8 : 4) + 1 + n;
    if (buf.size() < hdr) return false;
    elements = (buf.size() - hdr) * 8 / bits;
    return elements % channels == 0;
  };
  size_t elements = 0, hdr = 0;
  bool use32 = false;
  if (!parse(false, elements, hdr) || elements / channels > 65535 || channels > 65535) { use32 = true; parse(true, elements, hdr); }
  const int8_t *vs = (const int8_t *)buf.data() + hdr - n;
  const uint8_t *pk = (const uint8_t *)buf.data() + hdr;
  const int offset = 1 << (bits - 1), minV = -offset;
  const size_t area = elements / channels;
  std::vector<float> w(elements);
  // Easel 1.111: one lookup table per channel (was a divide and a branch per weight)
  float lut[256];
  for (size_t c = 0, i = 0; c < (size_t)channels; ++c) {
    for (int k = 0; k < n; ++k) lut[k] = sym ? vs[k] * alpha[c] : (vs[k] - minV) * alpha[2 * c + 1] + alpha[2 * c];
    float *o = w.data() + c * area;
    if (bits == 8) { const uint8_t *src = pk + i; for (size_t j = 0; j < area; ++j) o[j] = lut[src[j]]; }
    else for (size_t j = 0; j < area; ++j) { size_t e = i + j; o[j] = lut[(e & 1) ? (pk[e / 2] & 15) : (pk[e / 2] >> 4)]; }
    i += area;
  }
  return w;
}

struct LoraSlot { long long off; size_t wb, ab; int bits, ch; bool sym; std::vector<std::string> names; };

inline std::vector<LoraSlot> loraSlots(const std::string &recipe) {
  std::vector<LoraSlot> out;
  std::ifstream r(recipe); std::string l;
  auto under = [](std::string s) { for (auto &ch : s) if (ch == '.') ch = '_'; return s; };
  while (std::getline(r, l)) {
    auto t = split(l);
    if (t.size() < 12 || t[0] != "E" || t[1] != "unet.mnn.weight" || t[3] != "conv") continue;
    LoraSlot s;
    s.off = std::stoll(t[2]); s.bits = std::stoi(t[4]); s.ch = std::stoi(t[5]);
    s.wb = std::stoull(t[6]); s.ab = std::stoull(t[7]);
    s.sym = s.ch == 0; if (s.sym) s.ch = (int)(s.ab / 4);
    std::string ldm = t[9];
    const std::string pre = "model.diffusion_model.";
    if (ldm.rfind(pre, 0) == 0) ldm = ldm.substr(pre.size());
    if (ldm.size() > 7 && ldm.compare(ldm.size() - 7, 7, ".weight") == 0) ldm.resize(ldm.size() - 7);
    s.names.push_back("lora_unet_" + under(ldm));                       // kohya, checkpoint names
    if (t.size() > 12) {
      std::string df = t[12];
      if (df.size() > 7 && df.compare(df.size() - 7, 7, ".weight") == 0) df.resize(df.size() - 7);
      s.names.push_back("lora_unet_" + under(df));                       // kohya, diffusers names
      s.names.push_back("unet." + df);                                   // diffusers / PEFT
    }
    out.push_back(s);
  }
  return out;
}

// 2.30: deletes the merged copy of the model + LoRAs (the working file, its state and the saved sets). The next
// request builds it again from the original model. Used when a copy is broken, and by "Clear LoRA cache".
inline void dropWorkCopy(const std::string &model_dir) {
  namespace fs = std::filesystem;
  std::error_code ec;
  const fs::path dir = fs::path(model_dir).parent_path().parent_path() / "lora_work";
  if (!fs::exists(dir, ec)) return;
  for (auto &e : fs::directory_iterator(dir, ec)) {
    auto n = e.path().filename().string();
    if (n.rfind("sdxl_unet", 0) == 0 || n.rfind("set_", 0) == 0) fs::remove(e.path(), ec);
  }
}

// Returns the working weight file to load ("" = no LoRAs), and how many slots were patched.
inline std::string loraPatch(const std::string &model_dir, const std::vector<lora_rt::LoraSpec> &specs,
                             const std::function<void(const std::string &)> &status, int &patched) {
  namespace fs = std::filesystem;
  patched = 0;
  if (specs.empty()) return "";
  const fs::path md(model_dir);
  const std::string base = (md / "unet.mnn.weight").string();
  const std::string recipe = (md / "sdxl_recipe.tsv").string();
  if (!fs::exists(recipe)) throw std::runtime_error("SDXL LoRAs need sdxl_recipe.tsv in the model folder");
  const fs::path dir = md.parent_path().parent_path() / "lora_work";
  fs::create_directories(dir);
  const std::string work = (dir / "sdxl_unet.mnn.weight").string(), state = work + ".state";
  auto slots = loraSlots(recipe);
  std::map<long long, const LoraSlot *> byOff;
  for (auto &s : slots) byOff[s.off] = &s;
  // previous state: base file and the slots that were changed
  std::string prevBase, prevSig; std::vector<long long> prev;
  { std::ifstream f(state); std::getline(f, prevBase); std::getline(f, prevSig); std::string x; while (std::getline(f, x)) if (!x.empty()) prev.push_back(std::stoll(x)); }
  const std::string sig = lora_rt::signature(specs);
  // 2.30: a copy is reused only if it is whole: the right size, finished (the state file is written after the last write,
  // so a work file newer than its state was changed or cut short) and the state is not "dirty".
  bool copyOk = prevBase == base && fs::exists(work) && fs::file_size(work) == fs::file_size(base) && prevSig != "dirty";
  if (copyOk) { std::error_code te; auto wt = fs::last_write_time(work, te), st = fs::last_write_time(state, te); if (!te && wt > st + std::chrono::seconds(2)) copyOk = false; }
  if (copyOk && prevSig == sig) { patched = (int)prev.size(); return work; }
  if (!copyOk && fs::exists(work)) { std::cout << "LoRA working copy is not whole: building it again" << std::endl; status("the merged LoRA copy was not whole: building it again"); fs::remove(work); fs::remove(state); prev.clear(); }
  if (prevBase != base || !fs::exists(work) || fs::file_size(work) != fs::file_size(base)) {
    status("making the LoRA working copy (first time for this model)");
    fs::remove(state);
    auto tc0 = std::chrono::steady_clock::now();
    fs::copy_file(base, work, fs::copy_options::overwrite_existing);
    std::cout << "LoRA working copy made: " << fs::file_size(base) / 1000000 << " MB in "
              << std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - tc0).count() << " ms" << std::endl;
    prev.clear();
  }
  std::fstream wf(work, std::ios::in | std::ios::out | std::ios::binary);
  std::ifstream bf(base, std::ios::binary);
  auto readAt = [](std::istream &f, long long off, size_t n) { std::string b(n, '\0'); f.clear(); f.seekg(off); f.read(&b[0], n); return b; };
  // Easel 2.0: the previous set is NOT undone first. The new set reads every layer it changes from the original
  // model, so those layers need no undo. After the new set is written, only the old layers it did not touch are
  // put back (restoreFromBase, parallel). Measured before: the undo copied all 722 layers one by one, about 110 s.
  // Which layers the new set will change (headers only):
  std::set<long long> willPatch;
  {
    std::vector<std::unique_ptr<SafeTensorReader>> rd;
    for (auto &sp : specs) rd.emplace_back(new SafeTensorReader(sp.path));
    for (auto &sl : slots) {
      bool hit = false;
      for (auto &r : rd) { for (auto &nm : sl.names) if (r->has_tensor(nm + ".lora_down.weight") || r->has_tensor(nm + ".lora_A.weight")) { hit = true; break; } if (hit) break; }
      if (hit) willPatch.insert(sl.off);
    }
  }
  // while dirty, the state lists every layer that may differ from the original (old set and new set), so a crash
  // half way is still undone on the next run
  {
    std::set<long long> mayDiffer(prev.begin(), prev.end()); mayDiffer.insert(willPatch.begin(), willPatch.end());
    std::ofstream f(state, std::ios::trunc); f << base << "\n" << "dirty" << "\n"; for (auto o : mayDiffer) f << o << "\n";
  }
  // copies the given layers from the original model into the working file: 4 threads, positional reads and writes
  auto restoreFromBase = [&](const std::vector<long long> &offs) {
    std::vector<std::pair<long long, size_t>> jobs;
    for (long long off : offs) { auto it = byOff.find(off); if (it != byOff.end()) jobs.push_back({off, it->second->wb + it->second->ab}); }
    if (jobs.empty()) return;
    wf.flush();
    const int bfd = ::open(base.c_str(), O_RDONLY), ofd = ::open(work.c_str(), O_RDWR);
    if (bfd < 0 || ofd < 0) { if (bfd >= 0) ::close(bfd); if (ofd >= 0) ::close(ofd); throw std::runtime_error("cannot open the model files to restore layers"); }
    std::atomic<size_t> ni{0}; std::atomic<bool> bad{false};
    auto rw = [&]() {
      std::vector<char> buf(8u << 20);
      for (;;) {
        size_t i = ni.fetch_add(1); if (i >= jobs.size() || bad) break;
        long long at = jobs[i].first; size_t left = jobs[i].second;
        while (left > 0) {
          size_t n = std::min(left, buf.size());
          ssize_t r = ::pread(bfd, buf.data(), n, (off_t)at);
          if (r <= 0) { bad = true; break; }
          size_t w = 0;
          while (w < (size_t)r) { ssize_t k = ::pwrite(ofd, buf.data() + w, (size_t)r - w, (off_t)(at + w)); if (k <= 0) { bad = true; break; } w += (size_t)k; }
          if (bad) break;
          at += r; left -= (size_t)r;
        }
      }
    };
    std::vector<std::thread> th; for (int t = 0; t < 4; ++t) th.emplace_back(rw); for (auto &t : th) t.join();
    ::close(bfd); ::close(ofd);
    if (bad) throw std::runtime_error("restoring layers from the model failed");
  };
  auto restoreLeftovers = [&](const std::vector<long long> &written) {
    std::set<long long> w(written.begin(), written.end());
    std::vector<long long> left; for (long long o : prev) if (!w.count(o)) left.push_back(o);
    auto t0 = std::chrono::steady_clock::now();
    restoreFromBase(left);
    if (!left.empty()) std::cout << "LoRA restore: " << left.size() << " old layers put back in "
        << std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count() << " ms" << std::endl;
  };

  // 1.61: a cache of finished LoRA sets. A set that was applied before is written straight from its cache file
  // (seconds) and is not computed again (minutes). The newest sets are kept; older ones are deleted.
  const std::string cacheKey = std::to_string(std::hash<std::string>{}(base + "\n" + sig + "\n" + std::to_string(fs::file_size(base))));
  const std::string cacheFile = (dir / ("set_" + cacheKey + ".cache")).string();
  const char MAGIC[8] = {'E', 'S', 'L', 'C', 'A', 'C', 'H', '1'};
  std::vector<long long> now;
  if (fs::exists(cacheFile)) {
    status("applying saved LoRA set");
    auto ta0 = std::chrono::steady_clock::now();
    std::vector<char> cfBuf(16u << 20);
    std::ifstream cf;
    cf.rdbuf()->pubsetbuf(cfBuf.data(), (std::streamsize)cfBuf.size());
    cf.open(cacheFile, std::ios::binary);
    char m[8] = {0}; uint64_t count = 0; cf.read(m, 8); cf.read((char *)&count, 8);
    bool ok = cf.good() && std::memcmp(m, MAGIC, 8) == 0;
    wf.flush();
    const int afd = ::open(work.c_str(), O_RDWR);
    if (afd < 0) ok = false;
    std::string b;
    for (uint64_t i = 0; ok && i < count; ++i) {
      long long off = 0; uint64_t len = 0; cf.read((char *)&off, 8); cf.read((char *)&len, 8);
      auto it = byOff.find(off);
      if (!cf.good() || it == byOff.end() || len != it->second->wb + it->second->ab) { ok = false; break; }
      b.resize(len); cf.read(&b[0], len);
      if (!cf.good()) { ok = false; break; }
      size_t w = 0;
      while (w < len) { ssize_t k = ::pwrite(afd, b.data() + w, len - w, (off_t)(off + w)); if (k <= 0) { ok = false; break; } w += (size_t)k; }
      if (!ok) break;
      now.push_back(off);
    }
    if (afd >= 0) ::close(afd);
    if (ok && !now.empty()) {
      restoreLeftovers(now);
      wf.close();
      std::cout << "LoRA saved set applied in " << std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - ta0).count() << " ms" << std::endl;
      std::error_code ec; fs::last_write_time(cacheFile, fs::file_time_type::clock::now(), ec);
      { std::ofstream f(state, std::ios::trunc); f << base << "\n" << sig << "\n"; for (auto o : now) f << o << "\n"; }
      patched = (int)now.size();
      std::cout << "LoRA (SDXL): " << patched << " slots from the saved set" << std::endl;
      return work;
    }
    // a broken cache: put the touched slots back and compute the set again
    restoreFromBase(now);
    now.clear(); cf.close(); fs::remove(cacheFile);
  }

  // compute the set: several slots at a time (each worker has its own file readers)
  const std::string cacheTmp = cacheFile + ".tmp";
  // Easel 1.113: the saved-set cache is a plain append; a big buffer makes it a few large writes
  std::vector<char> cwBuf(16u << 20);
  std::ofstream cw;
  cw.rdbuf()->pubsetbuf(cwBuf.data(), (std::streamsize)cwBuf.size());
  cw.open(cacheTmp, std::ios::binary | std::ios::trunc);
  { uint64_t zero = 0; cw.write(MAGIC, 8); cw.write((const char *)&zero, 8); }
  wf.flush();
  const int wfd = ::open(work.c_str(), O_RDWR);
  if (wfd < 0) throw std::runtime_error("cannot open the LoRA working copy");
  std::atomic<size_t> next{0}, done{0};
  std::mutex mu; std::string failure;
  // Easel 1.111: time per phase (summed over threads), printed at the end, to find where a merge spends its time
  std::atomic<long long> tRead{0}, tDeq{0}, tLora{0}, tMath{0}, tQuant{0}, tWrite{0}, tWork{0};
  auto nowNs = []() { return (long long)std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(); };
  const long long tStart = nowNs();
  unsigned nThreads = std::thread::hardware_concurrency(); if (nThreads == 0) nThreads = 4;
  nThreads = std::min<unsigned>(std::max<unsigned>(nThreads - 2, 2), 6);
  auto worker = [&]() {
    try {
      std::vector<std::unique_ptr<SafeTensorReader>> rd;
      for (auto &sp : specs) rd.emplace_back(new SafeTensorReader(sp.path));
      std::ifstream myBase(base, std::ios::binary);
      for (;;) {
        size_t i = next.fetch_add(1);
        if (i >= slots.size()) break;
        { std::lock_guard<std::mutex> lk(mu); if (!failure.empty()) break; }
        const LoraSlot &s = slots[i];
        size_t d = done.fetch_add(1) + 1;
        if (d % 60 == 0) { std::lock_guard<std::mutex> lk(mu); status("applying LoRAs " + std::to_string(d * 100 / slots.size()) + "%"); }
        std::vector<float> w; bool changed = false;
        for (size_t li = 0; li < specs.size(); ++li) {
          auto &r = *rd[li];
          for (auto &nm : s.names) {
            std::string dk = nm + ".lora_down.weight", uk = nm + ".lora_up.weight";
            if (!r.has_tensor(dk)) { dk = nm + ".lora_A.weight"; uk = nm + ".lora_B.weight"; }
            if (!r.has_tensor(dk) || !r.has_tensor(uk)) continue;
            if (w.empty()) {
              long long t0 = nowNs();
              auto b = readAt(myBase, s.off, s.wb + s.ab);
              long long t1 = nowNs(); tRead += t1 - t0;
              std::vector<float> alpha(s.ab / 4);
              std::memcpy(alpha.data(), b.data() + s.wb, s.ab);
              w = dequantize(b.substr(0, s.wb), alpha, s.bits, s.ch, s.sym);
              tDeq += nowNs() - t1;
            }
            long long tl = nowNs();
            r.read(dk); std::vector<float> down = r.data;
            r.read(uk); std::vector<float> up = r.data;
            tLora += nowNs() - tl;
            if (down.empty() || up.empty()) break;
            double ratio = (double)w.size() / (double)up.size();
            int rank = (int)std::lround(std::sqrt((double)down.size() / ratio));
            if (rank <= 0) break;
            int out = (int)(up.size() / rank), in = (int)(down.size() / rank);
            if ((size_t)out * in != w.size()) break;   // not an SDXL LoRA for this layer
            float a = (float)rank;
            if (r.has_tensor(nm + ".alpha")) { r.read(nm + ".alpha"); if (!r.data.empty()) a = r.data[0]; }
            { long long tm = nowNs();
              lora_rt::addLowRank(w, up, down, out, rank, in, specs[li].weight * a / rank, 1);   // 1.111: the workers are the threads
              tMath += nowNs() - tm; }
            changed = true;
            break;
          }
        }
        if (!changed) continue;
        std::string buf; std::vector<float> alpha;
        long long tq = nowNs();
        quantize(w, s.bits, s.ch, buf, alpha, s.sym);
        tQuant += nowNs() - tq;
        if (buf.size() != s.wb || alpha.size() * 4 != s.ab) throw std::runtime_error("LoRA repack size mismatch");
        // Easel 1.113: each thread writes its layer straight to its own place in the working file (pwrite, no lock).
        // Before, every layer went through one lock with a seek between two files: 3.5 GB at about 38 MB/s measured.
        {
          const long long tp = nowNs();
          auto pw = [&](const void *d, size_t n, long long at) {
            const char *pd = (const char *)d;
            while (n > 0) {
              ssize_t k = ::pwrite(wfd, pd, n, (off_t)at);
              if (k <= 0) throw std::runtime_error("LoRA working copy write failed");
              pd += k; n -= (size_t)k; at += k;
            }
          };
          pw(buf.data(), buf.size(), s.off);
          pw(alpha.data(), s.ab, s.off + (long long)s.wb);
          tWork += nowNs() - tp;
        }
        const long long tw = nowNs();
        std::lock_guard<std::mutex> lk(mu);
        struct AddOnExit { std::atomic<long long> &a; long long t0; long long (*f)(); ~AddOnExit() { a += f() - t0; } };
        AddOnExit addW{tWrite, tw, +[]() { return (long long)std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(); }};
        long long off = s.off; uint64_t len = s.wb + s.ab;
        cw.write((const char *)&off, 8); cw.write((const char *)&len, 8);
        cw.write(buf.data(), buf.size()); cw.write((const char *)alpha.data(), s.ab);
        now.push_back(s.off);
      }
    } catch (const std::exception &e) { std::lock_guard<std::mutex> lk(mu); if (failure.empty()) failure = e.what(); }
  };
  std::vector<std::thread> pool;
  for (unsigned t = 0; t < nThreads; ++t) pool.emplace_back(worker);
  for (auto &t : pool) t.join();
  ::close(wfd);
  if (failure.empty()) { try { restoreLeftovers(now); } catch (const std::exception &e) { failure = e.what(); } }
  wf.close();
  if (!failure.empty()) { cw.close(); fs::remove(cacheTmp); throw std::runtime_error(failure); }
  {
    auto sec = [](long long ns) { char b[32]; std::snprintf(b, sizeof b, "%.1f", ns / 1e9); return std::string(b); };
    std::cout << "LoRA timing (s, summed over " << nThreads << " threads): read " << sec(tRead) << ", dequant " << sec(tDeq)
              << ", lora files " << sec(tLora) << ", math " << sec(tMath) << ", quant " << sec(tQuant)
              << ", write work file " << sec(tWork) << ", cache write+wait " << sec(tWrite) << "; wall " << sec(nowNs() - tStart) << std::endl;
  }
  std::sort(now.begin(), now.end());
  { uint64_t count = now.size(); cw.seekp(8); cw.write((const char *)&count, 8); }
  bool cacheOk = cw.good(); cw.close();
  { std::ofstream f(state, std::ios::trunc); f << base << "\n" << sig << "\n"; for (auto o : now) f << o << "\n"; }
  patched = (int)now.size();
  std::error_code ec;
  if (patched > 0 && cacheOk) fs::rename(cacheTmp, cacheFile, ec); else fs::remove(cacheTmp, ec);
  // keep the newest saved sets only (default 2; a number in lora_work/keep_sets.txt changes it, 0 = keep none)
  {
    int keep = 2; { std::ifstream k((dir / "keep_sets.txt").string()); int v; if (k >> v) keep = std::max(0, std::min(v, 8)); }
    std::vector<std::pair<fs::file_time_type, fs::path>> sets;
    for (auto &e : fs::directory_iterator(dir, ec)) {
      auto n = e.path().filename().string();
      if (n.rfind("set_", 0) == 0 && n.size() > 6 && n.compare(n.size() - 6, 6, ".cache") == 0) sets.emplace_back(fs::last_write_time(e.path(), ec), e.path());
      else if (n.size() > 10 && n.compare(n.size() - 10, 10, ".cache.tmp") == 0 && e.path().string() != cacheTmp) fs::remove(e.path(), ec);
    }
    std::sort(sets.begin(), sets.end(), [](auto &x, auto &y) { return x.first > y.first; });
    for (size_t i = (size_t)keep; i < sets.size(); ++i) fs::remove(sets[i].second, ec);
  }
  if (patched == 0) { status("none of these LoRAs fit SDXL (SD 1.5 LoRAs?): painting without them"); std::cout << "LoRA (SDXL): no slots matched" << std::endl; return ""; }
  std::cout << "LoRA (SDXL): " << patched << " slots computed on " << nThreads << " threads" << std::endl;
  return work;
}

}  // namespace easel_sdxl
