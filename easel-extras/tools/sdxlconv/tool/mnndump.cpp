// Dump weight slots of an MNN graph as TSV: opname, type, kind, count/bytes, consumer op name
#include <fstream>
#include <iostream>
#include <map>
#include <vector>
#include "MNN_generated.h"
int main(int argc, char** argv) {
    std::ifstream f(argv[1], std::ios::binary); std::vector<char> b((std::istreambuf_iterator<char>(f)), {});
    auto net = MNN::UnPackNet(b.data());
    std::map<int, std::string> consumer;
    for (auto& op : net->oplists) for (int t : op->inputIndexes) if (!consumer.count(t)) consumer[t] = op->name;
    for (auto& op : net->oplists) {
        std::string ty = MNN::EnumNameOpType(op->type);
        std::string cons = op->outputIndexes.empty() ? "" : consumer[op->outputIndexes[0]];
        if (op->main.type == MNN::OpParameter_Convolution2D) {
            auto c = op->main.AsConvolution2D(); auto& cm = c->common;
            auto q = c->quanParameter.get();
            std::cout << op->name << "\tconv\t" << cm->outputCount << "\t" << cm->inputCount << "\t" << cm->kernelX << "\t"
                      << (q ? q->type : -1) << "\t" << (q ? q->aMaxOrBits : 0) << "\t" << (q ? q->buffer.size() : c->weight.size()) << "\t"
                      << c->bias.size() << "\t" << (q ? q->readType : 0) << "\t" << c->external.size() << "\t" << cons << "\n";
        } else if (op->main.type == MNN::OpParameter_LayerNorm) {
            auto l = op->main.AsLayerNorm();
            std::cout << op->name << "\tln\t" << l->gamma.size() << "\t" << l->beta.size() << "\t" << l->external.size() << "\t" << cons << "\n";
        } else if (op->main.type == MNN::OpParameter_Blob) {
            auto bl = op->main.AsBlob();
            size_t n = bl->float32s.size() + bl->uint8s.size() + bl->int8s.size() + bl->int32s.size();
            std::cout << op->name << "\tblob\t" << bl->dataType << "\t" << bl->float32s.size() << "\t" << bl->uint8s.size() << "\t" << bl->external.size() << "\t" << cons << "\n";
        }
    }
}
