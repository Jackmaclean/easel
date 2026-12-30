#include "SdxlImport.hpp"
using namespace easel_sdxl;
int main() {
  Source src("../clipg.safetensors");
  std::map<long long, std::string> pkg;
  { std::ifstream f("../clipg_pkg.bin", std::ios::binary); uint64_t a, n; while (f.read((char*)&a, 8) && f.read((char*)&n, 8)) { std::string b(n, '\0'); f.read(&b[0], n); pkg[a] = b; } }
  std::ifstream r("../clipg_rows.tsv"); std::string l; int ok = 0, n = 0;
  while (std::getline(r, l)) {
    auto t = split(l); long long off = std::stoll(t[2]); std::string mine;
    if (t[3] == "conv") {
      std::string buf; std::vector<float> alpha;
      int ch = std::stoi(t[5]); bool sym = ch == 0; if (sym) ch = std::stoi(t[7]) / 4;
      quantize(src.get(t[9], t[11]), std::stoi(t[4]), ch, buf, alpha, sym);
      size_t bb = std::stoull(t[8]); std::vector<float> bias(bb / 4, 0.f);
      if (t[10] != "-") bias = src.get(t[10], t[11]);
      mine = buf + std::string((char*)alpha.data(), alpha.size()*4) + std::string((char*)bias.data(), bb);
    } else { auto g = src.get(t[6]), b = src.get(t[7]); mine = std::string((char*)g.data(), g.size()*4) + std::string((char*)b.data(), b.size()*4); }
    bool same = mine == pkg[off]; n++; ok += same;
    size_t nd = 0; for (size_t i = 0; i < std::min(mine.size(), pkg[off].size()); ++i) nd += mine[i] != pkg[off][i];
    std::cout << (same ? "OK   " : "DIFF ") << t[3] << " " << (t[3]=="conv" ? t[9] + " [" + t[11] + "]" : t[6]) << (same ? "" : " diffbytes " + std::to_string(nd) + "/" + std::to_string(mine.size())) << "\n";
  }
  std::cout << ok << "/" << n << "\n";
}
