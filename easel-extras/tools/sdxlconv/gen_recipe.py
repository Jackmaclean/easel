# Build the SDXL import recipe: one line per weight slot.
# Line formats (tab separated):
#   E <file> <offset> conv <bits> <channels> <wbytes> <abytes> <bbytes> <wkey> <bkey|-> <xform>
#   E <file> <offset> ln <gbytes> <bbytes> <gkey> <bkey>
#   E <file> <offset> f32 <bytes> <key>
#   G <graph> <opname> conv16 <count> <bcount> <wkey> <bkey|-> <xform>
#   G <graph> <opname> ln <count> <gkey> <bkey>
#   G <graph> <opname> blob16 <count> <key>
#   B <file> f16|f32 <key>              (whole raw file from one tensor)
# xform: copy | q | k | v (third of dim 0) | T (transpose 2D)
import json, collections, re, torch
H = json.load(open('ref/pony_header.json'))['h']
U = json.load(open('ref/unet_map.json'))
lines = []
# ---- UNet (external weights + inline group norms in graph)
for r in json.load(open('unet_rows.json')):
    if r['kind'] == 'conv':
        e = r['ext']
        lines.append(['E','unet.mnn.weight',e[0],'conv',r['bits'],r['readType'],e[1],e[2],e[3],U[r['w']],U.get(r['b'],'-'),'copy',r['w']])
    elif r['kind'] == 'ln':
        e = r['ext']; lines.append(['E','unet.mnn.weight',e[0],'ln',e[1],e[2],U[r['w']],U[r['b']]])
    elif r['kind'] == 'gn':
        if r['ext']: lines.append(['E','unet.mnn.weight',r['ext'][0],'f32',r['ext'][1],U[r['key']]])
        else: lines.append(['G','unet.mnn',r['name'],'blob32',r['n'],U[r['key']]])
def tsv(f): return [l.rstrip('\n').split('\t') for l in open(f)]
# ---- CLIP-L (weights inside clip.mnn, fp16)
P0 = 'conditioner.embedders.0.transformer.text_model.'
def hfpath(op): return '.'.join(op.strip('/').split('/')[:-1])
for t in tsv('clip.tsv'):
    if t[1] == 'conv':
        p = P0 + hfpath(t[0]); lines.append(['G','clip.mnn',t[0],'conv16',int(t[7])//2,int(t[8]),p+'.weight',p+'.bias','copy'])
    elif t[1] == 'ln':
        p = P0 + hfpath(t[0]); lines.append(['G','clip.mnn',t[0],'ln',int(t[2]),p+'.weight',p+'.bias'])
# ---- CLIP-G (external, 8 bit) from open_clip keys
P1 = 'conditioner.embedders.1.model.'
def gkey(hf):
    m = re.match(r'encoder\.layers\.(\d+)\.(.+)$', hf)
    if hf == 'final_layer_norm': return P1+'ln_final', 'copy'
    if hf == 'pooled_output': return P1+'text_projection', 'T'
    n, rest = m.group(1), m.group(2); b = P1+f'transformer.resblocks.{n}.'
    if rest.startswith('self_attn.') and rest[10] in 'qkv' and rest.endswith('_proj'): return b+'attn.in_proj', rest[10]
    return b + {'self_attn.out_proj':'attn.out_proj','layer_norm1':'ln_1','layer_norm2':'ln_2','mlp.fc1':'mlp.c_fc','mlp.fc2':'mlp.c_proj'}[rest], 'copy'
import subprocess
cj = json.load(open('clip2.json'))['oplists']
for o in cj:
    m = o.get('main') or {}
    if o['type'] == 'Convolution':
        hf = 'pooled_output' if o['name'].startswith('pooled_output') else hfpath(o['name'])
        k, x = gkey(hf); e = m['external']; q = m['quanParameter']
        if k.endswith('in_proj'): wk, bk = k+'_weight', k+'_bias'
        elif x == 'T': wk, bk = k, '-'
        else: wk, bk = k+'.weight', k+'.bias'
        lines.append(['E','clip_2.mnn.weight',e[0],'conv',q['aMaxOrBits'],q['readType'],e[1],e[2],e[3],wk,bk,x])
    elif o['type'] == 'LayerNorm' and 'external' in m:
        k, _ = gkey(hfpath(o['name'])); e = m['external']
        lines.append(['E','clip_2.mnn.weight',e[0],'ln',e[1],e[2],k+'.weight',k+'.bias'])
# ---- VAE: map diffusers names -> LDM keys with id-filled tensors
from diffusers.loaders import single_file_utils as sfu
ck = {}; ids = {}
for i, (k, v) in enumerate((k, v) for k, v in H.items() if k.startswith('first_stage_model.')):
    ck[k] = torch.full(v['shape'], float(i+1)); ids[i+1] = k
cfg = dict(in_channels=3,out_channels=3,down_block_types=['DownEncoderBlock2D']*4,up_block_types=['UpDecoderBlock2D']*4,
           block_out_channels=[128,256,512,512],layers_per_block=2,latent_channels=4,norm_num_groups=32,sample_size=1024)
vm = {}
for dk, t in sfu.convert_ldm_vae_checkpoint(ck, cfg).items():
    vm[dk] = ids[int(t.reshape(-1)[0].item())]
def vkey(op, suffix):
    if op == 'output': return vm['decoder.conv_out' + suffix]
    return vm[hfpath(op) + suffix]
for g in ():  # VAE kept from the template (fp16-safe)
    for t in tsv(g + '.tsv'):
        if t[1] == 'conv':
            lines.append(['G',g+'.mnn',t[0],'conv16',int(t[7])//2,int(t[8]),vkey(t[0],'.weight'),vkey(t[0],'.bias'),'copy'])
        elif t[1] == 'blob' and t[0].startswith('onnx::') and int(t[4]) >= 64:
            cons = t[6]; last = cons.split('/')[-1]
            suf = '.weight' if last.startswith('Mul') else '.bias'
            lines.append(['G',g+'.mnn',t[0],'blob16',int(t[4])//2,vm[hfpath(cons)+suf]])
for f, dt, k in [('token_emb.bin','f16',P0+'embeddings.token_embedding.weight'),('pos_emb.bin','f32',P0+'embeddings.position_embedding.weight'),
                 ('token_emb_2.bin','f16',P1+'token_embedding.weight'),('pos_emb_2.bin','f32',P1+'positional_embedding')]:
    lines.append(['B',f,dt,k])
with open('sdxl_recipe.tsv','w') as f:
    for l in lines: f.write('\t'.join(map(str,l))+'\n')
used = collections.Counter()
for l in lines:
    for x in l:
        if isinstance(x,str) and (x.startswith('model.') or x.startswith('conditioner.') or x.startswith('first_stage_model.')): used[x]+=1
allk = [k for k in H if k != '__metadata__']
print('slots', len(lines), collections.Counter(l[0]+':'+l[3] if l[0] in 'EG' else 'B' for l in lines))
print('missing keys', len([k for k in allk if k not in used]), [k for k in allk if k not in used][:12])
print('bad keys', [k for k in used if k not in H][:10])
print('reused', [k for k,v in used.items() if v>1 and 'in_proj' not in k][:10])
