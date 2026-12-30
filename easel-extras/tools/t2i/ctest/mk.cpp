#include <string>
#include <vector>
namespace lora_rt { struct LoraSpec { std::string path; float weight = 1.0f; };
  inline std::string signature(const std::vector<LoraSpec> &) { return ""; }
  template <class... A> inline void addLowRank(A &&...) {} }
#include "SdxlImport.hpp"
int main(int c, char **v) { try { easel_sdxl::makeT2iUnet(v[1], v[2]); std::cout << "ok\n"; } catch (std::exception &e) { std::cout << "ERR " << e.what() << "\n"; return 1; } return 0; }
