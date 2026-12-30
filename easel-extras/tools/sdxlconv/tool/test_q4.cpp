#include "SafeTensor2MNN.hpp"
#include "LoraRuntime.hpp"
#include "SdxlImport.hpp"
#include <random>
using namespace easel_sdxl;
int main() {
  std::mt19937 g(1); std::normal_distribution<float> d(0, 0.02f);
  for (int sym = 0; sym < 2; ++sym) for (int bits : {4, 8}) {
    std::vector<float> w(5120 * 640); for (auto &x : w) x = d(g);
    int ch = 51200; std::string b; std::vector<float> a; quantize(w, bits, ch, b, a, sym);
    auto w2 = dequantize(b, a, bits, ch, sym);
    double err = 0; for (size_t i = 0; i < w.size(); ++i) err = std::max(err, (double)std::fabs(w[i] - w2[i]));
    std::string b2; std::vector<float> a2; quantize(w2, bits, ch, b2, a2, sym);
    size_t diff = 0; for (size_t i = 0; i < b.size(); ++i) diff += b[i] != b2[i];
    printf("sym %d bits %d: max unpack error %.5f, repack diffbytes %zu/%zu\n", sym, bits, err, diff, b.size());
  }
}
