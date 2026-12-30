#include "SdxlImport.hpp"
using namespace easel_sdxl;
int main() {
  Graph A, B; A.load("/tmp/patched_clip.mnn"); B.load("../pony/clip.mnn"); int shown = 0;
  for (auto &op : A.net->oplists) {
    if (op->main.type != MNN::OpParameter_Convolution2D) continue;
    auto &a = op->main.AsConvolution2D()->quanParameter->buffer; auto &b = B.ops[op->name]->main.AsConvolution2D()->quanParameter->buffer;
    auto pa = (uint16_t*)a.data(), pb = (uint16_t*)b.data();
    for (size_t i = 0; i < a.size()/2; ++i) if (pa[i] != pb[i] && shown++ < 8) printf("%s [%zu] mine %04x (%g) pkg %04x (%g)\n", op->name.c_str()+10, i, pa[i], Source::half(pa[i]), pb[i], Source::half(pb[i]));
  }
}
