#include "SdxlImport.hpp"
using namespace easel_sdxl;
int main(int argc, char **argv) {
  Graph A, B; A.load(argv[1]); B.load(argv[2]); int diffs = 0, n = 0;
  for (auto &op : A.net->oplists) {
    auto *o = B.ops.count(op->name) ? B.ops[op->name] : nullptr; if (!o) { std::cout << "missing " << op->name << "\n"; continue; }
    std::string why;
    if (op->main.type == MNN::OpParameter_Convolution2D) {
      auto a = op->main.AsConvolution2D(), b = o->main.AsConvolution2D(); n++;
      if (a->quanParameter && b->quanParameter && a->quanParameter->buffer != b->quanParameter->buffer) {
        size_t k = 0, nd = 0; auto &x = a->quanParameter->buffer, &y = b->quanParameter->buffer;
        for (; k < std::min(x.size(), y.size()); ++k) nd += x[k] != y[k];
        why += "weights(" + std::to_string(nd) + "/" + std::to_string(x.size()) + ") ";
      }
      if (a->bias != b->bias) why += "bias ";
    } else if (op->main.type == MNN::OpParameter_LayerNorm) {
      auto a = op->main.AsLayerNorm(), b = o->main.AsLayerNorm(); n++;
      if (a->gamma != b->gamma || a->beta != b->beta) why += "norm ";
    } else if (op->main.type == MNN::OpParameter_Blob) {
      auto a = op->main.AsBlob(), b = o->main.AsBlob();
      if (a->uint8s != b->uint8s || a->float32s != b->float32s) why += "blob ";
    }
    if (!why.empty() && diffs++ < 12) std::cout << op->name << ": " << why << "\n";
  }
  std::cout << "differing ops " << diffs << " of " << n << " weighted\n";
}
