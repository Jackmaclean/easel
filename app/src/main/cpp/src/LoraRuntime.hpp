// Easel: runtime LoRA for converted SD 1.5 models.
//
// A converted model stores its weights in "<name>.mnn.weight", written in the
// exact order of the *_structure tables (see SafeTensor2MNN.hpp). This file
// rebuilds that layout (offset + byte length of every tensor), then makes a
// working copy of the weight file with one or more LoRAs merged in, without
// the original checkpoint:
//   - fp32 / fp16 tensors: decode, add the LoRA delta, encode.
//   - block_quant (int8) tensors: dequantize, add delta, requantize with the
//     same quantizer the converter uses (same byte length, same format).
// Only tensors a LoRA touches are rewritten. The previous LoRA set is undone
// by copying those byte ranges back from the untouched base file, so the base
// file is never modified.
//
// Include this only from one translation unit, after SafeTensor2MNN.hpp.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <atomic>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>
#include <unordered_map>
#include <unordered_set>
#include <vector>

#include "FloatConversion.hpp"
// LoraMapping.hpp comes in through SafeTensor2MNN.hpp (it has no include guard).
#include "SD15Sizes.hpp"
#include "SafeTensorReader.hpp"

namespace lora_rt {

struct Entry {
  std::string name;
  std::string dtype;  // fp32 | fp16 | const | block_quant
  std::string shape;  // block_quant only, "OCxICxHxW"
  size_t numel = 0;
  size_t offset = 0;
  size_t bytes = 0;
};

struct BqDims {
  int oc = 0, ic = 0, h = 0, w = 0, kernel = 0, block_num = 1, block = 0;
  bool int32_dims = false;
  size_t header_bytes = 0;
};

inline std::vector<int> parseShape(const std::string &s) {
  std::vector<int> d;
  std::stringstream ss(s);
  std::string tok;
  while (std::getline(ss, tok, 'x')) d.push_back(std::stoi(tok));
  return d;
}

// Mirrors quantizeWeights() in SafeTensor2MNN.hpp.
inline BqDims bqDims(const std::string &shape) {
  auto d = parseShape(shape);
  BqDims b;
  if (d.size() != 4) return b;
  b.oc = d[0];
  b.ic = d[1];
  b.h = d[2];
  b.w = d[3];
  int kxky = b.h * b.w;
  b.kernel = b.ic * kxky;
  b.block_num = 1;
  b.block = b.kernel;
  if (b.ic % 32 == 0) {
    b.block_num = b.ic / 32;
    b.block = 32 * kxky;
  }
  int d0 = b.oc * b.block_num, d1 = b.block;
  b.int32_dims = d0 > 65535 || d1 > 65535;
  b.header_bytes = 1 + 2 * (b.int32_dims ? 4 : 2) + 1 + 256;
  return b;
}

inline size_t bqBytes(const BqDims &b) {
  return b.header_bytes + (size_t)b.oc * b.kernel + (size_t)b.oc * b.block_num * 4;
}

// Builds the byte layout of a weight file from its structure table.
// Returns false if a tensor size is unknown.
inline bool buildLayout(const std::vector<std::vector<std::string>> &structure,
                        std::vector<Entry> &out, std::string &err) {
  out.clear();
  const auto &sizes = sd15_numel();
  size_t off = 0;
  for (const auto &w : structure) {
    Entry e;
    e.name = w[0];
    e.dtype = w[1];
    if (e.dtype == "fp32" || e.dtype == "fp16") {
      auto it = sizes.find(e.name);
      if (it == sizes.end()) {
        err = "unknown tensor size: " + e.name;
        return false;
      }
      e.numel = it->second;
      e.bytes = e.numel * (e.dtype == "fp32" ? 4 : 2);
    } else if (e.dtype == "const") {
      e.numel = std::stoul(w[2]);
      e.bytes = e.numel * 4;
    } else if (e.dtype == "block_quant") {
      e.shape = w[2];
      auto b = bqDims(e.shape);
      e.numel = (size_t)b.oc * b.kernel;
      e.bytes = bqBytes(b);
    } else {
      err = "unknown dtype " + e.dtype + " for " + e.name;
      return false;
    }
    e.offset = off;
    off += e.bytes;
    out.push_back(e);
  }
  return true;
}

inline size_t layoutBytes(const std::vector<Entry> &l) {
  return l.empty() ? 0 : l.back().offset + l.back().bytes;
}

// ---------------------------------------------------------------- codecs

inline std::vector<float> decode(const Entry &e, const std::vector<uint8_t> &raw) {
  std::vector<float> v(e.numel);
  if (e.dtype == "fp32" || e.dtype == "const") {
    std::memcpy(v.data(), raw.data(), e.numel * 4);
  } else if (e.dtype == "fp16") {
    const uint16_t *p = reinterpret_cast<const uint16_t *>(raw.data());
    for (size_t i = 0; i < e.numel; ++i) v[i] = fp16_to_fp32(p[i]);
  } else {  // block_quant
    auto b = bqDims(e.shape);
    const uint8_t *idx = raw.data() + b.header_bytes;
    const float *scales =
        reinterpret_cast<const float *>(idx + (size_t)b.oc * b.kernel);
    for (int k = 0; k < b.oc; ++k)
      for (int blk = 0; blk < b.block_num; ++blk) {
        float s = scales[k * b.block_num + blk];
        size_t base = (size_t)k * b.kernel + (size_t)blk * b.block;
        for (int i = 0; i < b.block; ++i)
          v[base + i] = (float)((int)idx[base + i] - 128) * s;
      }
  }
  return v;
}

inline std::vector<uint8_t> encode(const Entry &e, const std::vector<float> &v) {
  std::vector<uint8_t> out;
  if (e.dtype == "fp32" || e.dtype == "const") {
    out.resize(e.numel * 4);
    std::memcpy(out.data(), v.data(), out.size());
  } else if (e.dtype == "fp16") {
    out.resize(e.numel * 2);
    uint16_t *p = reinterpret_cast<uint16_t *>(out.data());
    for (size_t i = 0; i < e.numel; ++i) p[i] = fp32_to_fp16(v[i]);
  } else {
    out = quantizeWeights(v, Shape(e.shape));
  }
  return out;
}

// ------------------------------------------------------------ LoRA delta

struct LoraFile {
  std::string path;
  float weight = 1.0f;
  std::unique_ptr<SafeTensorReader> reader;
};

inline int hwThreads() {
  unsigned n = std::thread::hardware_concurrency();
  return (int)std::max(1u, std::min(n ? n : 4u, 6u));
}

// w[out x in] += scale * up[out x r] * down[r x in], split over threads.
inline void addLowRank(std::vector<float> &w, const std::vector<float> &up,
                       const std::vector<float> &down, int out, int r, int in,
                       float scale, int max_threads = 0) {
  int nt = std::min(max_threads > 0 ? max_threads : hwThreads(), std::max(1, out / 64));
  auto work = [&](int o0, int o1) {
    for (int o = o0; o < o1; ++o) {
      float *row = w.data() + (size_t)o * in;
      for (int k = 0; k < r; ++k) {
        float u = scale * up[(size_t)o * r + k];
        if (u == 0.0f) continue;
        const float *d = down.data() + (size_t)k * in;
        for (int i = 0; i < in; ++i) row[i] += u * d[i];
      }
    }
  };
  if (nt <= 1) {
    work(0, out);
    return;
  }
  std::vector<std::thread> th;
  int step = (out + nt - 1) / nt;
  for (int t = 0; t < nt; ++t) {
    int o0 = t * step, o1 = std::min(out, o0 + step);
    if (o0 < o1) th.emplace_back(work, o0, o1);
  }
  for (auto &t : th) t.join();
}

// Applies every LoRA that has this tensor. Returns true if anything changed.
inline bool applyAll(const Entry &e, std::vector<float> &w,
                     std::vector<LoraFile> &loras, int threads = 0) {
  auto it = lora_mapping.find(e.name);
  if (it == lora_mapping.end()) return false;
  const std::string &key = it->second;
  bool changed = false;
  for (auto &lf : loras) {
    auto *rd = lf.reader.get();
    std::string dk = key + ".lora_down.weight", uk = key + ".lora_up.weight";
    if (!rd->has_tensor(dk) || !rd->has_tensor(uk)) continue;
    rd->read(dk);
    std::vector<float> down = rd->data;
    rd->read(uk);
    std::vector<float> up = rd->data;
    if (down.empty() || up.empty()) continue;
    // Same rank rule as applyLoRA() in SafeTensor2MNN.hpp.
    double ratio = (double)w.size() / (double)up.size();
    int r = (int)std::lround(std::sqrt((double)down.size() / ratio));
    if (r <= 0) continue;
    int out = (int)(up.size() / r), in = (int)(down.size() / r);
    if ((size_t)out * in != w.size()) continue;  // shape mismatch: skip
    float alpha = (float)r;
    std::string ak = key + ".alpha";
    if (rd->has_tensor(ak)) {
      rd->read(ak);
      if (!rd->data.empty()) alpha = rd->data[0];
    }
    addLowRank(w, up, down, out, r, in, lf.weight * alpha / r, threads);
    changed = true;
  }
  return changed;
}

// ------------------------------------------------------- weight file ops

inline bool readRange(std::fstream &f, size_t off, std::vector<uint8_t> &buf) {
  f.seekg((std::streamoff)off);
  f.read(reinterpret_cast<char *>(buf.data()), (std::streamsize)buf.size());
  return (size_t)f.gcount() == buf.size();
}

inline bool writeRange(std::fstream &f, size_t off, const std::vector<uint8_t> &buf) {
  f.seekp((std::streamoff)off);
  f.write(reinterpret_cast<const char *>(buf.data()), (std::streamsize)buf.size());
  return (bool)f;
}

struct LoraSpec {
  std::string path;
  float weight = 1.0f;
};

inline std::string signature(const std::vector<LoraSpec> &specs) {
  std::ostringstream s;
  for (const auto &sp : specs) {
    std::error_code ec;
    auto sz = std::filesystem::file_size(sp.path, ec);
    long long mt = (long long)std::filesystem::last_write_time(sp.path, ec).time_since_epoch().count();
    s << sp.path << '|' << sp.weight << '|' << sz << '|' << mt << ';';
  }
  return s.str();
}

struct State {
  bool clean = false;
  std::string sig;
  std::vector<std::string> patched;
};

inline State loadState(const std::string &p) {
  State st;
  std::ifstream f(p);
  if (!f) return st;
  std::string line;
  if (!std::getline(f, line) || line != "clean") return st;
  st.clean = true;
  std::getline(f, st.sig);
  while (std::getline(f, line))
    if (!line.empty()) st.patched.push_back(line);
  return st;
}

inline void saveState(const std::string &p, const State &st) {
  std::ofstream f(p, std::ios::trunc);
  f << (st.clean ? "clean" : "dirty") << "\n" << st.sig << "\n";
  for (const auto &n : st.patched) f << n << "\n";
}

struct Result {
  bool ok = false;
  bool changed = false;  // working file content changed (reload needed)
  int tensors = 0;       // tensors patched for this set
  std::string error;
};

// Makes `work` = `base` with the given LoRAs merged in.
// `structure` must be the table `base` was generated from.
inline Result patchWeights(const std::string &base, const std::string &work,
                           const std::vector<std::vector<std::string>> &structure,
                           const std::vector<LoraSpec> &specs) {
  Result res;
  std::vector<Entry> layout;
  if (!buildLayout(structure, layout, res.error)) return res;
  std::error_code ec;
  size_t base_size = std::filesystem::file_size(base, ec);
  if (ec || base_size != layoutBytes(layout)) {
    res.error = "weight layout mismatch for " + base + " (file " +
                std::to_string(base_size) + " vs layout " +
                std::to_string(layoutBytes(layout)) + ")";
    return res;
  }

  const std::string state_path = work + ".state";
  // The working copy belongs to one base file; the signature starts with it.
  const std::string sig = base + "#" + signature(specs);
  State st = loadState(state_path);
  size_t work_size = std::filesystem::file_size(work, ec);
  bool same_base = st.sig.rfind(base + "#", 0) == 0;
  bool have_work = !ec && work_size == base_size && st.clean && same_base;
  if (have_work && st.sig == sig) {
    res.ok = true;
    return res;
  }

  if (!have_work) {
    saveState(state_path, State{});  // dirty
    std::filesystem::copy_file(base, work, std::filesystem::copy_options::overwrite_existing, ec);
    if (ec) {
      res.error = "cannot copy weights: " + ec.message();
      return res;
    }
    st = State{};
  } else {
    // Mark dirty while we edit, so a crash forces a fresh copy next time.
    State dirty = st;
    dirty.clean = false;
    saveState(state_path, dirty);
  }

  std::fstream bf(base, std::ios::in | std::ios::binary);
  std::fstream wf(work, std::ios::in | std::ios::out | std::ios::binary);
  if (!bf || !wf) {
    res.error = "cannot open weight files";
    return res;
  }
  std::unordered_map<std::string, const Entry *> byName;
  for (const auto &e : layout) byName[e.name] = &e;

  // 1) Undo the previous set.
  for (const auto &n : st.patched) {
    auto it = byName.find(n);
    if (it == byName.end()) continue;
    std::vector<uint8_t> buf(it->second->bytes);
    if (!readRange(bf, it->second->offset, buf) || !writeRange(wf, it->second->offset, buf)) {
      res.error = "restore failed at " + n;
      return res;
    }
  }

  // 2) Apply the new set: tensors are independent, so workers each read,
  //    patch and encode their own share; writes are serialized.
  std::vector<LoraSpec> active;
  for (const auto &sp : specs)
    if (sp.weight != 0.0f) active.push_back(sp);
  std::vector<const Entry *> todo;
  if (!active.empty())
    for (const auto &e : layout)
      if (lora_mapping.find(e.name) != lora_mapping.end()) todo.push_back(&e);
  State ns;
  ns.sig = sig;
  std::mutex wmu;
  std::atomic<size_t> next{0};
  std::string werr;
  std::vector<std::string> patched_names;
  auto worker = [&]() {
    std::vector<LoraFile> loras;
    try {
      for (const auto &sp : active) {
        LoraFile lf;
        lf.path = sp.path;
        lf.weight = sp.weight;
        lf.reader = std::make_unique<SafeTensorReader>(sp.path);
        loras.push_back(std::move(lf));
      }
    } catch (const std::exception &e) {
      std::lock_guard<std::mutex> lk(wmu);
      werr = std::string("cannot read LoRA: ") + e.what();
      return;
    }
    std::fstream lbf(base, std::ios::in | std::ios::binary);
    while (true) {
      size_t i = next.fetch_add(1);
      if (i >= todo.size()) break;
      const Entry &e = *todo[i];
      std::vector<uint8_t> raw(e.bytes);
      if (!readRange(lbf, e.offset, raw)) {
        std::lock_guard<std::mutex> lk(wmu);
        werr = "read failed at " + e.name;
        return;
      }
      std::vector<float> w = decode(e, raw);
      if (!applyAll(e, w, loras, /*threads=*/1)) continue;
      std::vector<uint8_t> enc = encode(e, w);
      std::lock_guard<std::mutex> lk(wmu);
      if (enc.size() != e.bytes) { werr = "encoded size mismatch at " + e.name; return; }
      if (!writeRange(wf, e.offset, enc)) { werr = "write failed at " + e.name; return; }
      patched_names.push_back(e.name);
    }
  };
  {
    int nt = todo.empty() ? 0 : std::max(1, std::min(hwThreads(), (int)todo.size()));
    std::vector<std::thread> th;
    for (int t = 0; t < nt; ++t) th.emplace_back(worker);
    for (auto &t : th) t.join();
  }
  if (!werr.empty()) {
    res.error = werr;
    return res;
  }
  // Keep layout order in the state file (stable across runs).
  std::unordered_set<std::string> pset(patched_names.begin(), patched_names.end());
  for (const auto &e : layout)
    if (pset.count(e.name)) ns.patched.push_back(e.name);
  wf.flush();
  wf.close();
  ns.clean = true;
  saveState(state_path, ns);
  res.ok = true;
  res.changed = true;
  res.tensors = (int)ns.patched.size();
  return res;
}

// Picks the CLIP structure whose layout matches the file size.
inline const std::vector<std::vector<std::string>> *clipStructureFor(const std::string &path) {
  std::error_code ec;
  size_t sz = std::filesystem::file_size(path, ec);
  if (ec) return nullptr;
  std::vector<Entry> l;
  std::string err;
  if (buildLayout(clip_structure, l, err) && layoutBytes(l) == sz) return &clip_structure;
  if (buildLayout(clip_skip_2_structure, l, err) && layoutBytes(l) == sz) return &clip_skip_2_structure;
  return nullptr;
}

}  // namespace lora_rt
