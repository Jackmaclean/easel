// Easel: tap-to-select (MobileSAM) and object removal (LaMa), both on MNN CPU.
#pragma once
#include <MNN/Interpreter.hpp>
#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <functional>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include "MnnUtils.hpp"
#include "SDUtils.hpp"

namespace easel_seg {

inline std::vector<uint8_t> decodeRgb(const std::string &b64, int &w, int &h) {
  int ch = 0;
  std::string bin = base64_decode(b64);
  uint8_t *px = stbi_load_from_memory(reinterpret_cast<const uint8_t *>(bin.data()), (int)bin.size(), &w, &h, &ch, 3);
  if (!px) throw std::invalid_argument("cannot decode image");
  std::vector<uint8_t> rgb(px, px + (size_t)w * h * 3);
  stbi_image_free(px);
  return rgb;
}

inline std::vector<uint8_t> decodeGray(const std::string &b64, int &w, int &h) {
  int ch = 0;
  std::string bin = base64_decode(b64);
  uint8_t *px = stbi_load_from_memory(reinterpret_cast<const uint8_t *>(bin.data()), (int)bin.size(), &w, &h, &ch, 1);
  if (!px) throw std::invalid_argument("cannot decode mask");
  std::vector<uint8_t> g(px, px + (size_t)w * h);
  stbi_image_free(px);
  return g;
}

// Bilinear sample of a single-channel float plane.
inline float sample(const float *p, int pw, int ph, float fx, float fy) {
  int x0 = std::max(0, std::min(pw - 1, (int)std::floor(fx))), x1 = std::min(pw - 1, x0 + 1);
  int y0 = std::max(0, std::min(ph - 1, (int)std::floor(fy))), y1 = std::min(ph - 1, y0 + 1);
  float wx = std::max(0.f, std::min(1.f, fx - x0)), wy = std::max(0.f, std::min(1.f, fy - y0));
  return (1 - wy) * ((1 - wx) * p[y0 * pw + x0] + wx * p[y0 * pw + x1]) +
         wy * ((1 - wx) * p[y1 * pw + x0] + wx * p[y1 * pw + x1]);
}

// Runs one MNN model with named float inputs; returns named outputs.
inline std::vector<std::vector<float>> runModel(const std::string &path,
                                                const std::vector<std::pair<std::string, std::pair<std::vector<int>, const float *>>> &ins,
                                                const std::vector<std::string> &outs) {
  std::unique_ptr<MNN::Interpreter> net(createMnnInterpreterMmap(path.c_str()));
  if (!net) throw std::runtime_error("cannot load model " + path);
  MnnSessionOptions opts;
  MNN::Session *s = createMnnSession(net.get(), opts);
  if (!s) throw std::runtime_error("cannot create session for " + path);
  for (auto &in : ins) net->resizeTensor(net->getSessionInput(s, in.first.c_str()), in.second.first);
  net->resizeSession(s);
  for (auto &in : ins) {
    auto t = net->getSessionInput(s, in.first.c_str());
    MNN::Tensor host(t, MNN::Tensor::CAFFE);
    size_t n = 1;
    for (int d : in.second.first) n *= d;
    memcpy(host.host<float>(), in.second.second, n * sizeof(float));
    t->copyFromHostTensor(&host);
  }
  net->runSession(s);
  std::vector<std::vector<float>> res;
  for (auto &o : outs) {
    auto t = net->getSessionOutput(s, o.c_str());
    if (!t) throw std::runtime_error("missing output " + o);
    MNN::Tensor host(t, MNN::Tensor::CAFFE);
    t->copyToHostTensor(&host);
    res.emplace_back(host.host<float>(), host.host<float>() + host.elementSize());
  }
  net->releaseSession(s);
  return res;
}

// ---------------------------------------------------------------- MobileSAM
struct SamCache {
  std::mutex mu;
  size_t key = 0;
  int w = 0, h = 0;
  std::vector<float> emb;  // 1x256x64x64
};
inline SamCache &samCache() { static SamCache c; return c; }

// points: x, y in image pixels, label 1 = include, 0 = exclude.
// Returns a w*h mask (255 = selected) and the model's score.
inline std::vector<uint8_t> segment(const std::string &b64, const std::string &enc, const std::string &dec,
                                    const std::vector<std::array<float, 3>> &points, int &w, int &h, float &score) {
  auto &c = samCache();
  std::lock_guard<std::mutex> lock(c.mu);
  size_t key = std::hash<std::string>{}(b64);
  if (key != c.key || c.emb.empty()) {
    std::vector<uint8_t> rgb = decodeRgb(b64, w, h);
    float sc = 1024.f / std::max(w, h);
    int nw = (int)std::lround(w * sc), nh = (int)std::lround(h * sc);
    std::vector<float> in((size_t)3 * 1024 * 1024, 0.f);
    for (int y = 0; y < nh; ++y)
      for (int x = 0; x < nw; ++x) {
        float fx = (x + 0.5f) / sc - 0.5f, fy = (y + 0.5f) / sc - 0.5f;
        int x0 = std::max(0, std::min(w - 1, (int)std::floor(fx))), x1 = std::min(w - 1, x0 + 1);
        int y0 = std::max(0, std::min(h - 1, (int)std::floor(fy))), y1 = std::min(h - 1, y0 + 1);
        float wx = std::max(0.f, std::min(1.f, fx - x0)), wy = std::max(0.f, std::min(1.f, fy - y0));
        for (int ch = 0; ch < 3; ++ch) {
          auto at = [&](int yy, int xx) { return (float)rgb[((size_t)yy * w + xx) * 3 + ch]; };
          in[(size_t)ch * 1024 * 1024 + (size_t)y * 1024 + x] =
              (1 - wy) * ((1 - wx) * at(y0, x0) + wx * at(y0, x1)) + wy * ((1 - wx) * at(y1, x0) + wx * at(y1, x1));
        }
      }
    auto r = runModel(enc, {{"image", {{1, 3, 1024, 1024}, in.data()}}}, {"emb"});
    c.emb = std::move(r[0]);
    c.key = key; c.w = w; c.h = h;
  }
  w = c.w; h = c.h;
  float sc = 1024.f / std::max(w, h);
  int nw = (int)std::lround(w * sc), nh = (int)std::lround(h * sc);
  int n = (int)points.size() + 1;  // + padding point
  std::vector<float> pts((size_t)n * 2, 0.f), lbl((size_t)n, -1.f);
  for (size_t i = 0; i < points.size(); ++i) {
    pts[i * 2] = points[i][0] * sc;
    pts[i * 2 + 1] = points[i][1] * sc;
    // 0 = exclude, 1 = include, 2 / 3 = box top-left / bottom-right
    lbl[i] = std::max(0.f, std::min(3.f, std::round(points[i][2])));
  }
  auto r = runModel(dec, {{"emb", {{1, 256, 64, 64}, c.emb.data()}},
                          {"points", {{1, n, 2}, pts.data()}},
                          {"labels", {{1, n}, lbl.data()}}},
                    {"masks", "scores"});
  const auto &masks = r[0];
  const auto &scores = r[1];
  // One tap: pick the best of the three proposals. Several taps: the first
  // (most specific) proposal follows the taps more closely.
  int best = 0;
  if (points.size() == 1) {
    for (int i = 1; i < (int)scores.size(); ++i)
      if (scores[i] > scores[best]) best = i;
  }
  score = scores[best];
  const float *m = masks.data() + (size_t)best * 256 * 256;
  std::vector<uint8_t> out((size_t)w * h);
  for (int y = 0; y < h; ++y)
    for (int x = 0; x < w; ++x) {
      // image px -> 1024 space -> 256 low-res mask
      float fx = ((x + 0.5f) * sc) / 4.f - 0.5f, fy = ((y + 0.5f) * sc) / 4.f - 0.5f;
      (void)nw; (void)nh;
      out[(size_t)y * w + x] = sample(m, 256, 256, fx, fy) > 0.f ? 255 : 0;
    }
  return out;
}

// ---------------------------------------------------------------- LaMa
// image: RGB, mask: gray (any non-zero = erase). Both are resized to 512.
// Returns RGB at the input image size.
inline std::vector<uint8_t> erase(const std::string &img_b64, const std::string &mask_b64,
                                  const std::string &model, int &w, int &h) {
  std::vector<uint8_t> rgb = decodeRgb(img_b64, w, h);
  int mw = 0, mh = 0;
  std::vector<uint8_t> msk = decodeGray(mask_b64, mw, mh);
  const int S = 512;
  std::vector<float> in((size_t)3 * S * S), mk((size_t)S * S);
  std::vector<float> plane((size_t)w * h);
  for (int ch = 0; ch < 3; ++ch) {
    for (size_t i = 0; i < (size_t)w * h; ++i) plane[i] = rgb[i * 3 + ch] / 255.f;
    for (int y = 0; y < S; ++y)
      for (int x = 0; x < S; ++x)
        in[(size_t)ch * S * S + (size_t)y * S + x] =
            sample(plane.data(), w, h, (x + 0.5f) * w / S - 0.5f, (y + 0.5f) * h / S - 0.5f);
  }
  std::vector<float> mplane((size_t)mw * mh);
  for (size_t i = 0; i < mplane.size(); ++i) mplane[i] = msk[i] / 255.f;
  // Every non-zero pixel is a hole: soft edges counted as "keep" leave a ghost.
  for (int y = 0; y < S; ++y)
    for (int x = 0; x < S; ++x)
      mk[(size_t)y * S + x] = sample(mplane.data(), mw, mh, (x + 0.5f) * mw / S - 0.5f, (y + 0.5f) * mh / S - 0.5f) > 0.02f ? 1.f : 0.f;
  auto r = runModel(model, {{"image", {{1, 3, S, S}, in.data()}}, {"mask", {{1, 1, S, S}, mk.data()}}}, {"output"});
  const auto &o = r[0];  // 1x3x512x512, 0..255
  std::vector<uint8_t> out((size_t)w * h * 3);
  for (int ch = 0; ch < 3; ++ch)
    for (int y = 0; y < h; ++y)
      for (int x = 0; x < w; ++x) {
        float v = sample(o.data() + (size_t)ch * S * S, S, S, (x + 0.5f) * S / w - 0.5f, (y + 0.5f) * S / h - 0.5f);
        out[((size_t)y * w + x) * 3 + ch] = (uint8_t)std::lround(std::max(0.f, std::min(255.f, v)));
      }
  return out;
}

// ---------------------------------------------------------------- YOLOv10n (COCO, NMS-free)
struct Det { float x1, y1, x2, y2, score; int cls; };
inline std::vector<Det> detect(const std::string &b64, const std::string &model, float min_score, int &w, int &h) {
  std::vector<uint8_t> rgb = decodeRgb(b64, w, h);
  const int S = 640;
  float sc = (float)S / std::max(w, h);
  int nw = (int)std::lround(w * sc), nh = (int)std::lround(h * sc);
  std::vector<float> in((size_t)3 * S * S, 114.f / 255.f);
  std::vector<float> plane((size_t)w * h);
  for (int ch = 0; ch < 3; ++ch) {
    for (size_t i = 0; i < (size_t)w * h; ++i) plane[i] = rgb[i * 3 + ch] / 255.f;
    for (int y = 0; y < nh; ++y)
      for (int x = 0; x < nw; ++x)
        in[(size_t)ch * S * S + (size_t)y * S + x] = sample(plane.data(), w, h, (x + 0.5f) / sc - 0.5f, (y + 0.5f) / sc - 0.5f);
  }
  auto r = runModel(model, {{"images", {{1, 3, S, S}, in.data()}}}, {"output0"});
  const auto &o = r[0];  // 300 x [x1, y1, x2, y2, score, class]
  std::vector<Det> out;
  for (size_t i = 0; i + 5 < o.size(); i += 6) {
    if (o[i + 4] < min_score) continue;
    out.push_back({o[i] / sc, o[i + 1] / sc, o[i + 2] / sc, o[i + 3] / sc, o[i + 4], (int)std::lround(o[i + 5])});
  }
  return out;
}

// ---------------------------------------------------------------- body pose (YOLO11n-pose, 17 COCO keypoints)
struct Pose { float x1, y1, x2, y2, score; float kp[17][3]; };
inline std::vector<Pose> pose(const std::string &b64, const std::string &model, float min_score, int &w, int &h) {
  std::vector<uint8_t> rgb = decodeRgb(b64, w, h);
  const int S = 640;
  float sc = (float)S / std::max(w, h);
  int nw = (int)std::lround(w * sc), nh = (int)std::lround(h * sc);
  std::vector<float> in((size_t)3 * S * S, 114.f / 255.f);
  std::vector<float> plane((size_t)w * h);
  for (int ch = 0; ch < 3; ++ch) {
    for (size_t i = 0; i < (size_t)w * h; ++i) plane[i] = rgb[i * 3 + ch] / 255.f;
    for (int y = 0; y < nh; ++y)
      for (int x = 0; x < nw; ++x)
        in[(size_t)ch * S * S + (size_t)y * S + x] = sample(plane.data(), w, h, (x + 0.5f) / sc - 0.5f, (y + 0.5f) / sc - 0.5f);
  }
  auto r = runModel(model, {{"images", {{1, 3, S, S}, in.data()}}}, {"output0"});
  const auto &o = r[0];  // [56, N]: cx, cy, w, h, score, then 17 x (x, y, visible)
  const size_t N = o.size() / 56;
  std::vector<Pose> all;
  for (size_t i = 0; i < N; ++i) {
    float score = o[4 * N + i];
    if (score < min_score) continue;
    float cx = o[i], cy = o[N + i], bw = o[2 * N + i], bh = o[3 * N + i];
    Pose p{(cx - bw / 2) / sc, (cy - bh / 2) / sc, (cx + bw / 2) / sc, (cy + bh / 2) / sc, score, {}};
    for (int k = 0; k < 17; ++k) {
      p.kp[k][0] = o[(5 + k * 3) * N + i] / sc; p.kp[k][1] = o[(6 + k * 3) * N + i] / sc; p.kp[k][2] = o[(7 + k * 3) * N + i];
    }
    all.push_back(p);
  }
  std::sort(all.begin(), all.end(), [](const Pose &a, const Pose &b) { return a.score > b.score; });
  std::vector<Pose> keep;
  for (auto &p : all) {
    bool ok = true;
    for (auto &q : keep) {
      float iw = std::max(0.f, std::min(p.x2, q.x2) - std::max(p.x1, q.x1)), ih = std::max(0.f, std::min(p.y2, q.y2) - std::max(p.y1, q.y1));
      float inter = iw * ih, uni = (p.x2 - p.x1) * (p.y2 - p.y1) + (q.x2 - q.x1) * (q.y2 - q.y1) - inter;
      if (inter / std::max(uni, 1e-6f) > 0.5f) { ok = false; break; }
    }
    if (ok) keep.push_back(p);
    if (keep.size() >= 6) break;
  }
  return keep;
}

// ---------------------------------------------------------------- MobileCLIP-S0 image embedding
inline std::vector<float> embedImage(const std::string &b64, const std::string &model) {
  int w = 0, h = 0;
  std::vector<uint8_t> rgb = decodeRgb(b64, w, h);
  const int S = 256;
  float sc = (float)S / std::min(w, h);
  float ox = (w * sc - S) / 2.f, oy = (h * sc - S) / 2.f;  // centre crop
  std::vector<float> in((size_t)3 * S * S), plane((size_t)w * h);
  for (int ch = 0; ch < 3; ++ch) {
    for (size_t i = 0; i < (size_t)w * h; ++i) plane[i] = rgb[i * 3 + ch] / 255.f;
    for (int y = 0; y < S; ++y)
      for (int x = 0; x < S; ++x)
        in[(size_t)ch * S * S + (size_t)y * S + x] = sample(plane.data(), w, h, (x + ox + 0.5f) / sc - 0.5f, (y + oy + 0.5f) / sc - 0.5f);
  }
  auto r = runModel(model, {{"pixel_values", {{1, 3, S, S}, in.data()}}}, {"image_embeds"});
  auto e = r[0];
  double n = 0; for (float v : e) n += (double)v * v;
  n = std::sqrt(std::max(n, 1e-12));
  for (float &v : e) v = (float)(v / n);
  return e;
}


// ---------------------------------------------------------------- clothes labels (SegFormer-B2, Easel 2.38)
// What every pixel of a person picture is: 0 background, 1 hat, 2 hair, 3 glasses, 4 top, 5 skirt, 6 trousers, 7 dress, 8 belt,
// 9/10 shoes, 11 face, 12/13 legs, 14/15 arms, 16 bag, 17 scarf. The picture is squeezed to 512 x 512 as in training; the answer
// (128 x 128 scores) is read back smoothly at ow x oh. Gray PNG (base64), value = label.
inline std::string clothesPng(const std::string &b64, const std::string &model, int ow, int oh) {
  int w = 0, h = 0;
  std::vector<uint8_t> rgb = decodeRgb(b64, w, h);
  const int S = 512, C = 18, Q = 128;
  if (ow < 1 || oh < 1 || (int64_t)ow * oh > 16000000) throw std::invalid_argument("bad output size");
  const float mean[3] = {0.485f, 0.456f, 0.406f}, sd[3] = {0.229f, 0.224f, 0.225f};
  std::vector<float> in((size_t)3 * S * S), plane((size_t)w * h);
  for (int ch = 0; ch < 3; ++ch) {
    for (size_t i = 0; i < (size_t)w * h; ++i) plane[i] = rgb[i * 3 + ch] / 255.f;
    for (int y = 0; y < S; ++y)
      for (int x = 0; x < S; ++x)
        in[(size_t)ch * S * S + (size_t)y * S + x] =
            (sample(plane.data(), w, h, (x + 0.5f) * w / S - 0.5f, (y + 0.5f) * h / S - 0.5f) - mean[ch]) / sd[ch];
  }
  auto r = runModel(model, {{"pixel_values", {{1, 3, S, S}, in.data()}}}, {"logits"});
  const auto &o = r[0];
  if (o.size() < (size_t)C * Q * Q) throw std::runtime_error("clothes model gave a short answer");
  std::vector<uint8_t> g((size_t)ow * oh);
  for (int y = 0; y < oh; ++y)
    for (int x = 0; x < ow; ++x) {
      const float fx = (x + 0.5f) * Q / ow - 0.5f, fy = (y + 0.5f) * Q / oh - 0.5f;
      int best = 0; float bv = -1e30f;
      for (int k = 0; k < C; ++k) { float v = sample(o.data() + (size_t)k * Q * Q, Q, Q, fx, fy); if (v > bv) { bv = v; best = k; } }
      g[(size_t)y * ow + x] = (uint8_t)best;
    }
  auto png = encodePNG(g, ow, oh, 1);
  return base64_encode(std::string(png.begin(), png.end()));
}

// ---------------------------------------------------------------- Depth Anything V2 Small (Easel 1.96)
// Relative depth of a picture for the Stories "living" motion: near = bright. The picture is squeezed to S x S
// (a multiple of 14, as the model needs), the answer is scaled to 0..255, lightly blurred so edges do not tear
// when the view moves, and returned as a gray PNG (base64) of S x S.
inline std::string depthPng(const std::string &b64, const std::string &model, int S = 392) {
  int w = 0, h = 0;
  std::vector<uint8_t> rgb = decodeRgb(b64, w, h);
  S = std::max(14, (S / 14) * 14);
  const float mean[3] = {0.485f, 0.456f, 0.406f}, sd[3] = {0.229f, 0.224f, 0.225f};
  std::vector<float> in((size_t)3 * S * S), plane((size_t)w * h);
  for (int ch = 0; ch < 3; ++ch) {
    for (size_t i = 0; i < (size_t)w * h; ++i) plane[i] = rgb[i * 3 + ch] / 255.f;
    for (int y = 0; y < S; ++y)
      for (int x = 0; x < S; ++x)
        in[(size_t)ch * S * S + (size_t)y * S + x] =
            (sample(plane.data(), w, h, (x + 0.5f) * w / S - 0.5f, (y + 0.5f) * h / S - 0.5f) - mean[ch]) / sd[ch];
  }
  auto r = runModel(model, {{"pixel_values", {{1, 3, S, S}, in.data()}}}, {"predicted_depth"});
  const auto &o = r[0];
  if (o.size() < (size_t)S * S) throw std::runtime_error("depth model gave a short answer");
  float lo = o[0], hi = o[0];
  for (size_t i = 0; i < (size_t)S * S; ++i) { lo = std::min(lo, o[i]); hi = std::max(hi, o[i]); }
  const float k = hi > lo ? 1.f / (hi - lo) : 0.f;
  std::vector<float> d((size_t)S * S), t((size_t)S * S);
  for (size_t i = 0; i < d.size(); ++i) d[i] = (o[i] - lo) * k;
  const int R = 2;   // small box blur, two passes
  for (int pass = 0; pass < 2; ++pass) {
    for (int y = 0; y < S; ++y) for (int x = 0; x < S; ++x) {
      float a = 0; int n = 0;
      for (int dx = -R; dx <= R; ++dx) { int xx = std::min(S - 1, std::max(0, x + dx)); a += d[(size_t)y * S + xx]; ++n; }
      t[(size_t)y * S + x] = a / n; }
    for (int y = 0; y < S; ++y) for (int x = 0; x < S; ++x) {
      float a = 0; int n = 0;
      for (int dy = -R; dy <= R; ++dy) { int yy = std::min(S - 1, std::max(0, y + dy)); a += t[(size_t)yy * S + x]; ++n; }
      d[(size_t)y * S + x] = a / n; }
  }
  std::vector<uint8_t> g((size_t)S * S);
  for (size_t i = 0; i < g.size(); ++i) g[i] = (uint8_t)std::lround(std::min(1.f, std::max(0.f, d[i])) * 255.f);
  auto png = encodePNG(g, S, S, 1);
  return base64_encode(std::string(png.begin(), png.end()));
}

}  // namespace easel_seg
