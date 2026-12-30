#include "SdxlImport.hpp"
using namespace easel_sdxl;
int main() {
  Source src("../mini.safetensors");
  std::vector<std::vector<std::string>> rows;
  { std::ifstream r("../sdxl_recipe.tsv"); std::string l; while (std::getline(r, l)) rows.push_back(split(l)); }
  // (a) quantized UNet slots vs Pony package bytes
  std::ifstream ph("../pony/unet_head.bin", std::ios::binary); std::string head((std::istreambuf_iterator<char>(ph)), {});
  int qok = 0, qn = 0;
  for (auto &r : rows) {
    if (r[0] != "E" || r[1] != "unet.mnn.weight") continue;
    long long off = std::stoll(r[2]);
    if (r[3] == "conv" && src.has(r[9])) {
      size_t wb = std::stoull(r[6]), ab = std::stoull(r[7]), bb = std::stoull(r[8]);
      if (off + wb + ab + bb > head.size()) continue;
      std::string buf; std::vector<float> alpha;
      quantize(src.get(r[9], r[11]), std::stoi(r[4]), std::stoi(r[5]), buf, alpha);
      std::vector<float> bias(bb / 4, 0.f); if (r[10] != "-" && src.has(r[10])) bias = src.get(r[10]);
      std::string mine = buf + std::string((char*)alpha.data(), ab) + std::string((char*)bias.data(), bb);
      bool same = mine == head.substr(off, mine.size()); qn++; qok += same;
      std::cout << (same ? "OK   " : "DIFF ") << r[9] << " bits " << r[4] << "\n";
    } else if (r[3] == "ln" && src.has(r[6])) {
      auto g = src.get(r[6]), b = src.get(r[7]);
      std::string mine((char*)g.data(), g.size()*4); mine += std::string((char*)b.data(), b.size()*4);
      bool same = off + mine.size() <= head.size() && mine == head.substr(off, mine.size()); qn++; qok += same;
      std::cout << (same ? "OK   " : "DIFF ") << r[6] << "\n";
    }
  }
  std::cout << "quant slots " << qok << "/" << qn << "\n";
  // (b) graphs with weights inside: patch Pony's graph with Pony's checkpoint and compare weights
  for (std::string g : {"clip.mnn"}) {
    Graph G; G.load("../pony/" + g);
    Graph O; O.load("../pony/" + g);
    // scramble then patch, so a match proves the recipe filled every slot
    for (auto &op : G.net->oplists) {
      if (op->main.type == MNN::OpParameter_Convolution2D) { auto c = op->main.AsConvolution2D(); if (c->quanParameter) std::fill(c->quanParameter->buffer.begin(), c->quanParameter->buffer.end(), 0); std::fill(c->bias.begin(), c->bias.end(), 0.f); }
      else if (op->main.type == MNN::OpParameter_LayerNorm) { auto l = op->main.AsLayerNorm(); std::fill(l->gamma.begin(), l->gamma.end(), 0.f); std::fill(l->beta.begin(), l->beta.end(), 0.f); }
      else if (op->main.type == MNN::OpParameter_Blob && op->name.rfind("onnx::", 0) == 0) { auto b = op->main.AsBlob(); if (b->uint8s.size() >= 64) std::fill(b->uint8s.begin(), b->uint8s.end(), 0); }
    }
    int n = 0;
    for (auto &r : rows) {
      if (r[0] != "G" || r[1] != g) continue;
      MNN::OpT *op = G.ops.at(r[2]); n++;
      if (r[3] == "conv16") { auto c = op->main.AsConvolution2D(); auto h = src.get16(r[6]); c->quanParameter->buffer.assign((int8_t*)h.data(), (int8_t*)h.data() + h.size()*2); c->bias = src.get(r[7]); }
      else if (r[3] == "ln") { auto l = op->main.AsLayerNorm(); l->gamma = src.get(r[5]); l->beta = src.get(r[6]); }
      else if (r[3] == "blob16") { auto b = op->main.AsBlob(); auto h = src.get16(r[5]); std::memcpy(b->uint8s.data(), h.data(), b->uint8s.size()); }
    }
    G.save("/tmp/patched_" + g);
    std::ifstream a("/tmp/patched_" + g, std::ios::binary), b("../pony/" + g, std::ios::binary);
    std::string sa((std::istreambuf_iterator<char>(a)), {}), sb((std::istreambuf_iterator<char>(b)), {});
    // also re-pack the untouched original to see whether pack/unpack alone changes bytes
    O.save("/tmp/repack_" + g);
    std::ifstream c("/tmp/repack_" + g, std::ios::binary); std::string sc((std::istreambuf_iterator<char>(c)), {});
    std::cout << g << ": slots " << n << ", patched==repacked original: " << (sa == sc) << ", repacked==original file: " << (sc == sb) << " (sizes " << sa.size() << " " << sb.size() << ")\n";
  }
}
