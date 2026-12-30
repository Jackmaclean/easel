import sys, json, torch, hashlib
from safetensors.torch import load_file
a = load_file(sys.argv[1]); b = load_file(sys.argv[2])   # a = comfy (ldm names), b = mine (diffusers names)
print('comfy', len(a), 'mine', len(b))
def h(t): return hashlib.sha1(t.to(torch.float16).contiguous().numpy().tobytes()).hexdigest()+str(tuple(t.shape))
hb = {}
for k, v in b.items(): hb.setdefault(h(v), []).append(k)
m = {}; amb = []; miss = []
for k, v in a.items():
    c = hb.get(h(v))
    if not c: miss.append(k)
    elif len(c) == 1: m[k] = c[0]
    else: amb.append((k, c))
print('exact', len(m), 'ambiguous', len(amb), 'missing', len(miss), miss[:5])
for k, c in amb[:5]: print(' amb', k, c)
json.dump({'map': m, 'amb': amb}, open(sys.argv[3], 'w'))
