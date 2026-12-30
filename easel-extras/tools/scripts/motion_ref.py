import torch, numpy as np, gc
from diffusers import UNet2DConditionModel, MotionAdapter, UNetMotionModel
from safetensors.torch import load_file
unet = UNet2DConditionModel.from_single_file('/home/claude/loratest/base/model.safetensors', torch_dtype=torch.float16)
ad = MotionAdapter().half(); ad.load_state_dict(load_file('/home/claude/dl/adl/animatediff_lightning_4step_diffusers.safetensors'))
with torch.device('meta'):
    m = UNetMotionModel.from_unet2d(unet.to('meta') if False else unet, ad, load_weights=False)
sd = unet.state_dict(); sd.update({k: v for k, v in ad.state_dict().items()})
missing, unexpected = m.load_state_dict(sd, strict=False, assign=True)
print('missing', len(missing), missing[:5]); print('unexpected', len(unexpected), unexpected[:5])
adb = dict(ad.named_buffers()); unb = dict(unet.named_buffers()); fixed = 0
for n, b in list(m.named_buffers()):
    if b.is_meta:
        src = adb.get(n, unb.get(n))
        mod = m.get_submodule(n.rsplit('.', 1)[0]); mod._buffers[n.rsplit('.', 1)[1]] = src.clone(); fixed += 1
print('buffers fixed', fixed, 'still meta', sum(1 for _, b in m.named_buffers() if b.is_meta), sum(1 for _, p in m.named_parameters() if p.is_meta))
del unet, ad, sd; gc.collect()
m = m.half().eval()
rng = np.random.default_rng(0)
F, H = 16, 16
x = rng.standard_normal((F, 4, H, H)).astype(np.float32)
enc = (rng.standard_normal((1, 77, 768)) * 0.5).astype(np.float32)
np.save('/home/claude/motion/test/x.npy', x); np.save('/home/claude/motion/test/enc.npy', enc)
with torch.no_grad():
    s = torch.from_numpy(x).permute(1, 0, 2, 3).unsqueeze(0).half()
    y = m(s, torch.tensor([500]), torch.from_numpy(np.repeat(enc, F, 0)).half()).sample[0].permute(1, 0, 2, 3).float().numpy()
np.save('/home/claude/motion/test/ref.npy', y); print('ref', y.shape, float(y.std()))
