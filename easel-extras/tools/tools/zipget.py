import sys, struct, urllib.request, zlib
url, outdir, names = sys.argv[1], sys.argv[2], set(sys.argv[3:])
def get(a,b):
    r=urllib.request.Request(url, headers={'Range':f'bytes={a}-{b}'})
    return urllib.request.urlopen(r, timeout=120).read()
h=urllib.request.urlopen(urllib.request.Request(url, method='HEAD'), timeout=60)
size=int(h.headers['Content-Length'])
tail=get(size-70000, size-1)
i=tail.rfind(b'PK\x05\x06')
cd_size, cd_off = struct.unpack('<II', tail[i+12:i+20]); n=struct.unpack('<H', tail[i+10:i+12])[0]
if cd_off==0xffffffff:
    j=tail.rfind(b'PK\x06\x06'); n, cd_size, cd_off = struct.unpack('<QQQ', tail[j+32:j+56])
cd=get(cd_off, cd_off+cd_size-1); p=0
for _ in range(n):
    (sig,vm,vn,fl,cm,mt,md,crc,cs,us,fnl,exl,cml,dn,ia,ea,lo)=struct.unpack('<IHHHHHHIIIHHHHHII', cd[p:p+46])
    name=cd[p+46:p+46+fnl].decode('utf8','replace'); extra=cd[p+46+fnl:p+46+fnl+exl]
    vals=[]; q=0
    while q+4<=len(extra):
        hid,hs=struct.unpack('<HH',extra[q:q+4])
        if hid==1:
            d=extra[q+4:q+4+hs]; k=0
            for fld in ('us','cs','lo'):
                if (fld=='us' and us==0xffffffff) or (fld=='cs' and cs==0xffffffff) or (fld=='lo' and lo==0xffffffff):
                    v=struct.unpack('<Q',d[k:k+8])[0]; k+=8
                    if fld=='us': us=v
                    elif fld=='cs': cs=v
                    else: lo=v
        q+=4+hs
    base=name.split('/')[-1]
    print(f'{name} method={cm} comp={cs} unc={us} at={lo} crc={crc:08x}')
    if base in names:
        lh=get(lo, lo+29); fn2,ex2=struct.unpack('<HH', lh[26:30])
        start=lo+30+fn2+ex2
        data=get(start, start+cs-1)
        if cm==8: data=zlib.decompress(data,-15)
        open(f'{outdir}/{base}','wb').write(data); print('  saved',len(data))
    p+=46+fnl+exl+cml
