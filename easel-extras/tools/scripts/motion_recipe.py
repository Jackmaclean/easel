import json, re, numpy as np, math
from safetensors.numpy import load_file
D='/home/claude/motion'
W=load_file('/home/claude/dl/adl/animatediff_lightning_4step_diffusers.safetensors')
mods=[m['name'] for m in json.load(open(f'{D}/modules.json'))]
def q8(w, oc, k, blk=32):
    rows=oc*(k//blk); r=w.reshape(rows,blk).astype(np.float32)
    sc=(np.abs(r).max(1)/np.float32(127.0)).astype(np.float32)
    f=(r/np.where(sc>0,sc,1)[:,None]).astype(np.float32)
    q=(np.sign(f)*np.floor(np.abs(f)+0.5)).clip(-128,127)+128
    hdr=bytes([2])+(rows.to_bytes(4,'little')+blk.to_bytes(4,'little') if max(rows,blk)>65535 else rows.to_bytes(2,'little')+blk.to_bytes(2,'little'))+bytes([0])+bytes([(v)&0xFF for v in range(-128,128)])
    return hdr+q.astype(np.uint8).tobytes()+sc.tobytes()
import torch
def pe(c, L=32):
    from diffusers.models.embeddings import SinusoidalPositionalEmbedding
    m=SinusoidalPositionalEmbedding(c, L); t=m.pe[0] if m.pe.dim()==3 else m.pe
    return t.half().float().numpy().astype(np.float32).tobytes()
def _old_pe(c, L=32):
    pos=np.arange(L,dtype=np.float32)[:,None]
    div=np.exp(np.arange(0,c,2,dtype=np.float32)*np.float32(-math.log(10000.0)/c)).astype(np.float32)
    p=np.zeros((L,c),np.float32); p[:,0::2]=np.sin(pos*div); p[:,1::2]=np.cos(pos*div); return p.astype(np.float16).astype(np.float32).tobytes()
recipe=[]; total=0; exact=0; near=0
for name in mods:
    g=json.load(open(f'{D}/{name}.json')); data=open(f'{D}/{name}.mnn.weight','rb').read()
    ext=sorted([( (o['main'])['external'], o) for o in g['oplists'] if (o.get('main') or {}).get('external')], key=lambda t:t[0][0])
    for e,o in ext:
        off=e[0]; seg=data[off:off+sum(e[1:])]
        if o['type']=='Convolution':
            path=re.sub(r'^/m/','',o['name']).split('/MatMul_output_0')[0].split('/Add_output_0')[0].replace('/','.')
            wn=f'{name}.{path}.weight'; bn=f'{name}.{path}.bias'
            c=o['main']['common']; oc,ic=c['outputCount'],c['inputCount']
            w=W[wn].astype(np.float32); assert w.shape==(oc,ic),(wn,w.shape,oc,ic)
            bb=W[bn].astype(np.float32).tobytes() if bn in W else np.zeros(oc,np.float32).tobytes()
            mine=q8(w,oc,ic)+bb
            recipe.append(['q8', wn, bn if bn in W else '', oc, ic])
        elif o['type']=='LayerNorm':
            path=re.sub(r'^/m/','',o['name']).split('/LayerNormalization')[0].replace('/','.')
            mine=W[f'{name}.{path}.weight'].astype(np.float32).tobytes()+W[f'{name}.{path}.bias'].astype(np.float32).tobytes()
            recipe.append(['ln', f'{name}.{path}.weight', f'{name}.{path}.bias'])
        elif o['type']=='Const' and 'pos_embed' in o['name']:
            c=len(seg)//4//32; mine=pe(c)
            recipe.append(['pe', c])
        elif o['type']=='Const':
            cons=[c2['name'] for c2 in g['oplists'] if o['outputIndexes'][0] in (c2.get('inputIndexes') or [])]
            key='norm.weight' if any('/norm/Mul' in x for x in cons) else ('norm.bias' if any('/norm/Add' in x for x in cons) else None)
            assert key, (o['name'], cons)
            mine=W[f'{name}.{key}'].astype(np.float32).tobytes()
            recipe.append(['raw', f'{name}.{key}'])
        else: raise SystemExit('unknown '+o['type'])
        assert len(mine)==len(seg),(o['name'],len(mine),len(seg))
        if mine==seg: exact+=1
        else:
            a=np.frombuffer(mine,np.float32) if o['type']=='Const' else None
            if o['type']=='Const' and np.allclose(a,np.frombuffer(seg,np.float32),atol=1e-5): near+=1
            else: raise SystemExit(f'MISMATCH {o["type"]} {o["name"]}')
        total+=len(seg)
json.dump(recipe, open(f'{D}/motion_recipe.json','w'))
open('/home/claude/xororz/local-dream/app/src/main/assets/easel/motion_pe.bin','wb').write(pe(320)+pe(640)+pe(1280))
print('segments', len(recipe), 'exact', exact, 'pe near-identical', near, 'bytes', total)
