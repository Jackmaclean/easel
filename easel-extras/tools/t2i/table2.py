import json,numpy as np
orig=json.load(open('orig.json')); back=json.load(open('back.json'))
A=open('/home/claude/sdxlconv/pkg/unet.mnn','rb').read(); B=open('unet_t2i.mnn','rb').read()
known=json.load(open('/home/claude/sdxlconv/gn_inline_offsets.json'))
def fl(g): return {o['name']:np.array(o['main']['float32s'],dtype=np.float32) for o in g['oplists'] if o.get('main_type')=='Blob' and o['main'].get('float32s')}
fa=fl(orig); fb=fl(back)
arrs=[np.frombuffer(A[k:len(A)-((len(A)-k)%4)],dtype=np.float32) for k in range(4)]
table=[]; bad=0
for n,v in fa.items():
    if len(v)<4: continue
    pb=fb[n].tobytes(); ib=B.find(pb); assert ib>=0 and B.find(pb,ib+1)<0, n
    hits=[]
    for k,a in enumerate(arrs):
        with np.errstate(all='ignore'):
            c=np.where(np.isclose(a[:len(a)-len(v)+1],v[0],rtol=1e-4,atol=1e-6))[0]
        for i in c:
            if np.allclose(a[i:i+len(v)],v,rtol=1e-4,atol=1e-6): hits.append(k+4*int(i))
    if len(hits)!=1: bad+=1; print('hits',n,len(v),hits[:4]); continue
    if n in known and known[n]!=hits[0]: print('offset differs from known',n,known[n],hits[0])
    exact = A[hits[0]:hits[0]+4*len(v)]==pb
    table.append([n,hits[0],ib,4*len(v)])
print('table',len(table),'bad',bad,'known',len(known), 'covers known', all(k in [t[0] for t in table] for k in known))
json.dump([[t[1],t[2],t[3]] for t in table],open('unet_t2i_table.json','w'))
# apply the table and prove: new file with original bytes
nb=bytearray(B)
for n,o,i,l in table: nb[i:i+l]=A[o:o+l]
open('unet_t2i_fixed.mnn','wb').write(nb)
