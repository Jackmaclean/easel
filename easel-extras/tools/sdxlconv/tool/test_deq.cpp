#include "SafeTensor2MNN.hpp"
#include "LoraRuntime.hpp"
#include "SdxlImport.hpp"
using namespace easel_sdxl;
int main() {
  std::ifstream ph("../pony/unet_head.bin", std::ios::binary); std::string head((std::istreambuf_iterator<char>(ph)), {});
  auto slots = loraSlots("/home/claude/xororz/local-dream/app/src/main/assets/sdxl/sdxl_recipe.tsv");
  printf("slots %zu, names of slot 3: %s | %s | %s\n", slots.size(), slots[3].names[0].c_str(), slots[3].names.size()>1?slots[3].names[1].c_str():"-", slots[3].names.size()>2?slots[3].names[2].c_str():"-");
  int ok = 0, n = 0; double maxerr = 0;
  for (auto &s : slots) {
    if (s.off + (long long)(s.wb + s.ab) > (long long)head.size()) continue;
    std::string b = head.substr(s.off, s.wb); std::vector<float> a(s.ab / 4); memcpy(a.data(), head.data() + s.off + s.wb, s.ab);
    auto w = dequantize(b, a, s.bits, s.ch, s.sym);
    std::string b2; std::vector<float> a2; quantize(w, s.bits, s.ch, b2, a2, s.sym);
    size_t diff = 0; for (size_t i = 0; i < b.size(); ++i) diff += b[i] != b2[i];
    n++; ok += diff == 0 && a2 == a;
    printf("slot @%lld bits %d: repack diffbytes %zu/%zu, alpha same %d\n", s.off, s.bits, diff, b.size(), (int)(a2 == a));
  }
  printf("%d/%d exact\n", ok, n);
}
