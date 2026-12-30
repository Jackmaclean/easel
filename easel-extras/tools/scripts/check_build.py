import torch, gc
from diffusers import UNet2DConditionModel, MotionAdapter, UNetMotionModel
from safetensors.torch import load_file
unet = UNet2DConditionModel.from_single_file('/home/claude/loratest/base/model.safetensors', torch_dtype=torch.float16)
ad = MotionAdapter().half(); ad.load_state_dict(load_file('/home/claude/dl/adl/animatediff_lightning_4step_diffusers.safetensors'))
with torch.device('meta'):
    m = UNetMotionModel.from_unet2d(unet, ad, load_weights=False)
print('unet heads cfg', unet.config.attention_head_dim, unet.config.num_attention_heads)
print('motion cfg', m.config.attention_head_dim if hasattr(m.config,'attention_head_dim') else None, m.config.num_attention_heads, m.config.get('motion_num_attention_heads'))
a = m.down_blocks[0].attentions[0].transformer_blocks[0].attn1; b = unet.down_blocks[0].attentions[0].transformer_blocks[0].attn1
print('spatial attn heads: motion model', a.heads, ' unet', b.heads)
mm = m.down_blocks[0].motion_modules[0].transformer_blocks[0].attn1
print('temporal attn heads', mm.heads)
