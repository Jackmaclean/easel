#include "SdxlImport.hpp"
using namespace easel_sdxl;
int main() {
  Graph A, B; A.load("/tmp/patched_clip.mnn"); B.load("../pony/clip.mnn");
  auto a = A.ops["/encoder/layers.0/mlp/fc2/Add_output_0__matmul_converted"]->main.AsConvolution2D()->quanParameter->buffer;
  auto b = B.ops["/encoder/layers.0/mlp/fc2/Add_output_0__matmul_converted"]->main.AsConvolution2D()->quanParameter->buffer;
  auto pa = (uint16_t*)a.data(), pb = (uint16_t*)b.data(); size_t n = a.size()/2, sub = 0, diff = 0, subToZero = 0, other = 0;
  for (size_t i = 0; i < n; ++i) {
    bool isSub = (pa[i] & 0x7c00) == 0 && (pa[i] & 0x3ff) != 0;
    sub += isSub;
    if (pa[i] != pb[i]) { diff++; if (isSub && (pb[i] & 0x7fff) == 0) subToZero++; else if (other++ < 5) printf("mine %04x pkg %04x\n", pa[i], pb[i]); }
  }
  printf("values %zu, subnormal in mine %zu, differ %zu, of which subnormal->0: %zu\n", n, sub, diff, subToZero);
  // VAE: correlation between my (checkpoint) values and package values
  Graph C, D; C.load("/tmp/patched_vae_decoder.mnn"); D.load("../pony/vae_decoder.mnn");
  for (auto nm : {"/decoder/conv_in/Conv_output_0", "/decoder/mid_block/resnets.0/conv1/Conv_output_0"}) {
    auto x = C.ops[nm]->main.AsConvolution2D()->quanParameter->buffer, y = D.ops[nm]->main.AsConvolution2D()->quanParameter->buffer;
    auto hx = (uint16_t*)x.data(), hy = (uint16_t*)y.data(); size_t m = x.size()/2; double sxy=0,sxx=0,syy=0,mad=0;
    auto f = [](uint16_t h){ uint32_t s=(h>>15)&1,e=(h>>10)&31,mm=h&1023; float v = e==0? std::ldexp((float)mm,-24) : std::ldexp((float)(mm|1024), (int)e-25); return s? -v:v; };
    for (size_t i=0;i<m;++i){ double p=f(hx[i]),q=f(hy[i]); sxy+=p*q; sxx+=p*p; syy+=q*q; mad=std::max(mad,std::fabs(p-q)); }
    printf("%s corr %.4f maxdiff %.4f\n", nm, sxy/std::sqrt(sxx*syy), mad);
  }
}
