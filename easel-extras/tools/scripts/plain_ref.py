import torch, sys
from diffusers import StableDiffusionPipeline, EulerDiscreteScheduler
H = int(sys.argv[1])
p = StableDiffusionPipeline.from_single_file('/home/claude/loratest/base/model.safetensors', torch_dtype=torch.float16, safety_checker=None)
p.scheduler = EulerDiscreteScheduler.from_config(p.scheduler.config)
im = p("waves crashing on a rocky beach, ocean, clouds, sunset, photo", num_inference_steps=15, guidance_scale=7, height=H, width=H, generator=torch.Generator().manual_seed(1)).images[0]
im.save(f'/home/claude/motion/t2v/plain_{H}.png'); print('ok')
