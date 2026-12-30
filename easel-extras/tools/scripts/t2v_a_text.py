import torch, numpy as np, sys
from transformers import CLIPTokenizer, CLIPTextModel
from diffusers import StableDiffusionPipeline
p = StableDiffusionPipeline.from_single_file('/home/claude/loratest/base/model.safetensors', torch_dtype=torch.float16, safety_checker=None)
prompt = sys.argv[1]
ids = p.tokenizer(prompt, padding='max_length', max_length=77, truncation=True, return_tensors='pt').input_ids
with torch.no_grad(): e = p.text_encoder.float()(ids)[0].numpy()
np.save('/home/claude/motion/t2v/enc.npy', e); print('enc', e.shape)
p.vae.save_pretrained('/home/claude/motion/t2v/vae')
