#pragma once
// Easel: SD 1.5 inpainting checkpoints (9-channel UNet input: latent 4 + mask 1 + masked-image latent 4).
// Same layout as unet_structure except conv_in, which takes 9 channels. The graph template is
// cvtbase/unet_inpaint.mnn (built from unet.mnn with conv_in widened and later external offsets moved).
#include <string>
#include <unordered_map>
#include <vector>

inline const std::vector<std::vector<std::string>> &unetInpaintStructure() {
  static const std::vector<std::vector<std::string>> s = [] {
    auto v = unet_structure;
    v[0][2] = "320x9x3x3";
    return v;
  }();
  return s;
}

// Offsets of the small (embedded) weights inside cvtbase/unet_inpaint.mnn.
inline const std::unordered_map<std::string, int> unet_inpaint_small_weights = {
    {"model.diffusion_model.input_blocks.1.0.in_layers.0.bias", 1129656},
    {"model.diffusion_model.input_blocks.1.0.in_layers.0.weight", 1131180},
    {"model.diffusion_model.input_blocks.1.0.out_layers.0.bias", 1115756},
    {"model.diffusion_model.input_blocks.1.0.out_layers.0.weight", 1117248},
    {"model.diffusion_model.input_blocks.1.1.norm.bias", 1111312},
    {"model.diffusion_model.input_blocks.1.1.norm.weight", 1112808},
    {"model.diffusion_model.input_blocks.2.0.in_layers.0.bias", 1071228},
    {"model.diffusion_model.input_blocks.2.0.in_layers.0.weight", 1072720},
    {"model.diffusion_model.input_blocks.2.0.out_layers.0.bias", 1065652},
    {"model.diffusion_model.input_blocks.2.0.out_layers.0.weight", 1067144},
    {"model.diffusion_model.input_blocks.2.1.norm.bias", 1061208},
    {"model.diffusion_model.input_blocks.2.1.norm.weight", 1062704},
    {"model.diffusion_model.input_blocks.4.0.in_layers.0.bias", 1022636},
    {"model.diffusion_model.input_blocks.4.0.in_layers.0.weight", 1024128},
    {"model.diffusion_model.input_blocks.4.0.out_layers.0.bias", 1014412},
    {"model.diffusion_model.input_blocks.4.0.out_layers.0.weight", 1017184},
    {"model.diffusion_model.input_blocks.4.1.norm.bias", 1007408},
    {"model.diffusion_model.input_blocks.4.1.norm.weight", 1010184},
    {"model.diffusion_model.input_blocks.5.0.in_layers.0.bias", 966468},
    {"model.diffusion_model.input_blocks.5.0.in_layers.0.weight", 969240},
    {"model.diffusion_model.input_blocks.5.0.out_layers.0.bias", 958332},
    {"model.diffusion_model.input_blocks.5.0.out_layers.0.weight", 961104},
    {"model.diffusion_model.input_blocks.5.1.norm.bias", 951328},
    {"model.diffusion_model.input_blocks.5.1.norm.weight", 954104},
    {"model.diffusion_model.input_blocks.7.0.in_layers.0.bias", 909988},
    {"model.diffusion_model.input_blocks.7.0.in_layers.0.weight", 912760},
    {"model.diffusion_model.out.0.bias", 316472},
    {"model.diffusion_model.out.0.weight", 317948},
    {"model.diffusion_model.output_blocks.10.0.in_layers.0.bias", 415068},
    {"model.diffusion_model.output_blocks.10.0.in_layers.0.weight", 417840},
    {"model.diffusion_model.output_blocks.10.0.out_layers.0.bias", 409532},
    {"model.diffusion_model.output_blocks.10.0.out_layers.0.weight", 411024},
    {"model.diffusion_model.output_blocks.10.1.norm.bias", 405100},
    {"model.diffusion_model.output_blocks.10.1.norm.weight", 406592},
    {"model.diffusion_model.output_blocks.11.0.in_layers.0.bias", 364260},
    {"model.diffusion_model.output_blocks.11.0.in_layers.0.weight", 367032},
    {"model.diffusion_model.output_blocks.11.0.out_layers.0.bias", 358724},
    {"model.diffusion_model.output_blocks.11.0.out_layers.0.weight", 360216},
    {"model.diffusion_model.output_blocks.11.1.norm.bias", 354292},
    {"model.diffusion_model.output_blocks.11.1.norm.weight", 355784},
    {"model.diffusion_model.output_blocks.6.0.out_layers.0.bias", 626036},
    {"model.diffusion_model.output_blocks.6.0.out_layers.0.weight", 628808},
    {"model.diffusion_model.output_blocks.6.1.norm.bias", 619044},
    {"model.diffusion_model.output_blocks.6.1.norm.weight", 621816},
    {"model.diffusion_model.output_blocks.7.0.out_layers.0.bias", 575196},
    {"model.diffusion_model.output_blocks.7.0.out_layers.0.weight", 577968},
    {"model.diffusion_model.output_blocks.7.1.norm.bias", 568204},
    {"model.diffusion_model.output_blocks.7.1.norm.weight", 570976},
    {"model.diffusion_model.output_blocks.8.0.in_layers.0.bias", 524804},
    {"model.diffusion_model.output_blocks.8.0.in_layers.0.weight", 528856},
    {"model.diffusion_model.output_blocks.8.0.out_layers.0.bias", 516708},
    {"model.diffusion_model.output_blocks.8.0.out_layers.0.weight", 519480},
    {"model.diffusion_model.output_blocks.8.1.norm.bias", 509716},
    {"model.diffusion_model.output_blocks.8.1.norm.weight", 512488},
    {"model.diffusion_model.output_blocks.9.0.in_layers.0.bias", 465876},
    {"model.diffusion_model.output_blocks.9.0.in_layers.0.weight", 469928},
    {"model.diffusion_model.output_blocks.9.0.out_layers.0.bias", 460340},
    {"model.diffusion_model.output_blocks.9.0.out_layers.0.weight", 461832},
    {"model.diffusion_model.output_blocks.9.1.norm.bias", 455908},
    {"model.diffusion_model.output_blocks.9.1.norm.weight", 457400}
};
