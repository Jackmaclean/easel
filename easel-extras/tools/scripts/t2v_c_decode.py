import torch, numpy as np
from diffusers import AutoencoderKL
from PIL import Image
v = AutoencoderKL.from_pretrained('/home/claude/motion/t2v/vae').float().eval()
lat = torch.from_numpy(np.load('/home/claude/motion/t2v/lat.npy')) / 0.18215
fr = []
with torch.no_grad():
    for i in range(lat.shape[0]):
        x = v.decode(lat[i:i+1]).sample[0].clamp(-1, 1)
        fr.append(Image.fromarray(((x.permute(1, 2, 0).numpy() + 1) * 127.5).astype(np.uint8)))
W = fr[0].width
strip = Image.new('RGB', (W * 8, W * 2))
for i, f in enumerate(fr): strip.paste(f, ((i % 8) * W, (i // 8) * W))
strip.save('/home/claude/motion/t2v/frames.png')
fr[0].save('/home/claude/motion/t2v/anim.gif', save_all=True, append_images=fr[1:], duration=125, loop=0)
a = np.stack([np.asarray(f).astype(np.float32) for f in fr])
print('mean abs change between frames', float(np.abs(np.diff(a, axis=0)).mean()), 'first-last', float(np.abs(a[-1] - a[0]).mean()))
