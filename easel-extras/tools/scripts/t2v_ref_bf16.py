import torch, numpy as np, gc, sys
from diffusers import UNet2DConditionModel, MotionAdapter, UNetMotionModel, AnimateDiffPipeline, EulerDiscreteScheduler, StableDiffusionPipeline
from safetensors.torch import load_file
from PIL import Image
H = int(sys.argv[1]) if len(sys.argv) > 1 else 256
sd = StableDiffusionPipeline.from_single_file('/home/claude/loratest/base/model.safetensors', torch_dtype=torch.bfloat16, safety_checker=None)
ad = MotionAdapter().to(torch.bfloat16); ad.load_state_dict(load_file('/home/claude/dl/adl/animatediff_lightning_4step_diffusers.safetensors'))
with torch.device('meta'):
    m = UNetMotionModel.from_unet2d(sd.unet, ad, load_weights=False)
w = sd.unet.state_dict(); w.update(ad.state_dict())
m.load_state_dict(w, strict=False, assign=True)
adb = dict(ad.named_buffers())
for n, b in list(m.named_buffers()):
    if b.is_meta:
        mod = m.get_submodule(n.rsplit('.', 1)[0]); mod._buffers[n.rsplit('.', 1)[1]] = adb[n].clone()
del w; m = m.to(torch.bfloat16).eval()
sd.unet = None; gc.collect()
pipe = AnimateDiffPipeline(vae=sd.vae.to(torch.bfloat16), text_encoder=sd.text_encoder.to(torch.bfloat16), tokenizer=sd.tokenizer, unet=m, motion_adapter=None,
                           scheduler=EulerDiscreteScheduler.from_config(sd.scheduler.config, timestep_spacing="trailing", beta_schedule="linear"))
del sd, ad; gc.collect()
pipe.vae.enable_slicing(); print("scheduler", pipe.scheduler.config.beta_schedule, pipe.scheduler.config.timestep_spacing)
out = pipe(prompt="waves crashing on a rocky beach, ocean water moving, clouds drifting, sunset", guidance_scale=1.0, num_inference_steps=4,
           num_frames=int(sys.argv[2]) if len(sys.argv) > 2 else 16, height=H, width=H, generator=torch.Generator().manual_seed(1), output_type='pil')
fr = out.frames[0]
W = fr[0].width
strip = Image.new('RGB', (W * 8, W * 2))
for i, f in enumerate(fr): strip.paste(f, ((i % 8) * W, (i // 8) * W))
strip.save(f'/home/claude/motion/t2v/ref_frames_{H}_bf16.png')
a = np.stack([np.asarray(f).astype(np.float32) for f in fr]); print('ref mean abs frame change', float(np.abs(np.diff(a, axis=0)).mean()))
print('timesteps', pipe.scheduler.timesteps.tolist(), 'sigmas', [round(float(s), 3) for s in pipe.scheduler.sigmas])
