import json,struct,numpy as np,collections
orig=json.load(open('orig.json')); back=json.load(open('back.json'))
A=open('/home/claude/sdxlconv/pkg/unet.mnn','rb').read(); B=open('unet_t2i.mnn','rb').read()
def blobs(g):
    out={}
    for o in g['oplists']:
        m=o.get('main',{})
        if o.get('main_type')=='Blob':
            for k in ('float32s','int32s','uint8s','int8s'):
                if m.get(k): out[o['name']]=(k,m[k])
    return out
ba=blobs(orig); bb=blobs(back)
print('blobs',len(ba),len(bb), collections.Counter(v[0] for v in ba.values()))
def pack(k,v):
    if k=='float32s': return np.array(v,dtype=np.float32).tobytes()
    if k=='int32s': return np.array(v,dtype=np.int32).tobytes()
    return bytes(v)
table=[]; exact=0; diff=[]; amb=0; miss=0
for n,(k,v) in ba.items():
    if n not in bb: print('missing in new',n); continue
    pa=pack(k,v); pb=pack(*bb[n])
    if pa==pb: exact+=1
    else: diff.append(n)
    if len(pa)<16: continue                     # tiny constants: identical values checked below
    ia=A.find(pa); ib=B.find(pb)
    if ia<0 or ib<0: miss+=1; print('not found',n,len(pa),ia,ib); continue
    if A.find(pa,ia+1)>=0 or B.find(pb,ib+1)>=0: amb+=1
    table.append([n,ia,ib,len(pa)])
small_diff=[n for n in diff if len(pack(*ba[n]))<16]
print('same values',exact,'different',len(diff),'small different',small_diff,'ambiguous',amb,'missing',miss,'table',len(table))
print('diff sample',diff[:6])
json.dump(table,open('unet_t2i_table.json','w'))
print(sum(t[3] for t in table),'bytes in table')
