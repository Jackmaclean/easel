#include <fstream>
#include <iostream>
#include <map>
#include <vector>
#include "MNN_generated.h"
int main(int argc, char** argv) {
    std::ifstream f(argv[1], std::ios::binary); std::vector<char> b((std::istreambuf_iterator<char>(f)), {});
    auto net = MNN::UnPackNet(b.data());
    std::map<std::string,int> kinds; size_t shown=0;
    for (auto& op : net->oplists) {
        std::string k = MNN::EnumNameOpType(op->type); std::string info;
        if (op->main.type == MNN::OpParameter_Convolution2D) {
            auto c = op->main.AsConvolution2D();
            if (c->quanParameter) info = "quan bits=" + std::to_string(c->quanParameter->aMaxOrBits) + " buf=" + std::to_string(c->quanParameter->buffer.size()) + " alpha=" + std::to_string(c->quanParameter->alpha.size()) + " readType=" + std::to_string(c->quanParameter->readType) + " type=" + std::to_string(c->quanParameter->type);
            else info = "float w=" + std::to_string(c->weight.size());
            info += " bias=" + std::to_string(c->bias.size()) + " ext=" + std::to_string(c->external.size());
        } else if (op->main.type == MNN::OpParameter_Blob) {
            auto bl = op->main.AsBlob();
            info = "blob f32=" + std::to_string(bl->float32s.size()) + " u8=" + std::to_string(bl->uint8s.size()) + " i8=" + std::to_string(bl->int8s.size()) + " ext=" + std::to_string(bl->external.size()) + " dt=" + std::to_string(bl->dataType);
            if (bl->float32s.size() < 64 && bl->uint8s.size() < 64 && bl->int8s.size()<64) continue;
        } else if (op->main.type == MNN::OpParameter_LayerNorm) {
            auto l = op->main.AsLayerNorm(); info = "ln gamma=" + std::to_string(l->gamma.size()) + " ext=" + std::to_string(l->external.size());
        } else continue;
        std::string key = k + " " + info.substr(0, info.find(' ', 6));
        kinds[k + ":" + info.substr(0, info.find(' '))]++;
        if (shown++ < (argc > 2 ? atoi(argv[2]) : 8)) std::cout << op->name << " | " << k << " | " << info << "\n";
    }
    for (auto& [k, v] : kinds) std::cout << k << " x" << v << "\n";
}
