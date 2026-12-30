import torch, json
from diffusers import T2IAdapter
from safetensors.torch import load_file
a=T2IAdapter(in_channels=3,channels=[320,640,1280,1280],num_res_blocks=2,downscale_factor=16,adapter_type="full_adapter_xl")
sd=load_file('/home/claude/t2i/dl/adapter.safetensors')
print(a.load_state_dict(sd,strict=True)); a.eval()
print(len(sd), sum(v.numel() for v in sd.values())/1e6,'M params')
x=torch.zeros(1,3,1024,1024)
with torch.no_grad(): out=a(x)
print([tuple(o.shape) for o in out])
class W(torch.nn.Module):
    def __init__(s,m): super().__init__(); s.m=m
    def forward(s,x):
        f=s.m(x); return f[0],f[1],f[2],f[3]
torch.onnx.export(W(a),x,'/home/claude/t2i/adapter.onnx',input_names=['control'],output_names=['f0','f1','f2','f3'],opset_version=17,dynamo=False)
torch.manual_seed(0); xr=torch.rand(1,3,1024,1024)
with torch.no_grad(): ref=a(xr)
torch.save({'x':xr,'ref':[r for r in ref]},'/home/claude/t2i/ref.pt')
