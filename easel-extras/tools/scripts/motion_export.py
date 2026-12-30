import torch, json, sys
from diffusers import MotionAdapter
from safetensors.torch import load_file
src, outdir = sys.argv[1], sys.argv[2]
ad = MotionAdapter()  # v2 defaults
sd = load_file(src)
missing, unexpected = ad.load_state_dict(sd, strict=False)
print('missing', len(missing), missing[:4]); print('unexpected', len(unexpected), unexpected[:4])
ad = ad.float().eval()
mods = []
for bi, blk in enumerate(ad.down_blocks):
    for mi, m in enumerate(blk.motion_modules): mods.append((f'down_blocks.{bi}.motion_modules.{mi}', m))
if ad.mid_block is not None:
    for mi, m in enumerate(ad.mid_block.motion_modules): mods.append((f'mid_block.motion_modules.{mi}', m))
for bi, blk in enumerate(ad.up_blocks):
    for mi, m in enumerate(blk.motion_modules): mods.append((f'up_blocks.{bi}.motion_modules.{mi}', m))
print('modules', len(mods), type(mods[0][1]).__name__)
F = 16
class Wrap(torch.nn.Module):
    def __init__(s, m): super().__init__(); s.m = m
    def forward(s, x): return s.m(x, num_frames=F)
meta = []
for name, m in mods:
    c = m.proj_in.in_features
    x = torch.randn(F, c, 8, 8)
    w = Wrap(m).eval()
    with torch.no_grad():
        y = w(x)
        if isinstance(y, tuple): y = y[0]
    path = f'{outdir}/{name}.onnx'
    torch.onnx.export(w, (x,), path, input_names=['x'], output_names=['y'], opset_version=17,
                      dynamic_axes={'x': {2: 'h', 3: 'w'}, 'y': {2: 'h', 3: 'w'}}, dynamo=False)
    meta.append({'name': name, 'channels': c})
    print(name, c, tuple(y.shape))
json.dump(meta, open(f'{outdir}/modules.json', 'w'), indent=1)
