import sys, torch
from safetensors.torch import save_file, load_file
src, ref, out = sys.argv[1:4]
sd = torch.load(src, map_location='cpu', weights_only=True)   # safe loader: tensors only, no code
sd = {k: v.to(torch.float16).contiguous() for k, v in sd.items()}
r = load_file(ref)
ka, kb = set(sd), set(r)
print('tile keys', len(ka), 'canny keys', len(kb), 'missing', len(kb-ka), 'extra', len(ka-kb))
bad = [k for k in ka & kb if tuple(sd[k].shape) != tuple(r[k].shape)]
print('shape mismatches', len(bad), bad[:3])
nan = [k for k, v in sd.items() if not torch.isfinite(v).all()]
print('non-finite after fp16', len(nan))
save_file(sd, out)
