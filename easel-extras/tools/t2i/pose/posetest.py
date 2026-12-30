import MNN, numpy as np, sys
from PIL import Image, ImageDraw
src=sys.argv[1]; im=Image.open(src).convert('RGB'); w,h=im.size
S=640; sc=S/max(w,h); nw,nh=round(w*sc),round(h*sc)
canvas=np.full((S,S,3),114,np.uint8); canvas[:nh,:nw]=np.array(im.resize((nw,nh),Image.BILINEAR))
x=(canvas.astype(np.float32)/255).transpose(2,0,1)[None]
it=MNN.Interpreter('yolo11n_pose.mnn'); s=it.createSession({'numThread':2})
t=it.getSessionInput(s,'images'); t.copyFrom(MNN.Tensor(x.shape,MNN.Halide_Type_Float,x.copy(),MNN.Tensor_DimensionType_Caffe)); it.runSession(s)
o=it.getSessionOutput(s,'output0'); sh=o.getShape(); tmp=MNN.Tensor(sh,MNN.Halide_Type_Float,np.zeros(sh,np.float32),MNN.Tensor_DimensionType_Caffe); o.copyToHostTensor(tmp)
a=np.array(tmp.getData()).reshape(sh)[0].T   # 8400 x 56
print(sh)
a=a[a[:,4]>0.3]; a=a[np.argsort(-a[:,4])]
keep=[]
def iou(p,q):
    ax1,ay1,ax2,ay2=p[0]-p[2]/2,p[1]-p[3]/2,p[0]+p[2]/2,p[1]+p[3]/2; bx1,by1,bx2,by2=q[0]-q[2]/2,q[1]-q[3]/2,q[0]+q[2]/2,q[1]+q[3]/2
    iw=max(0,min(ax2,bx2)-max(ax1,bx1)); ih=max(0,min(ay2,by2)-max(ay1,by1)); i=iw*ih
    return i/(p[2]*p[3]+q[2]*q[3]-i+1e-9)
for r in a:
    if all(iou(r,k)<0.5 for k in keep): keep.append(r)
print('people',len(keep))
M=[0,-1,6,8,10,5,7,9,12,14,16,11,13,15,2,1,4,3]
limb=[[2,3],[2,6],[3,4],[4,5],[6,7],[7,8],[2,9],[9,10],[10,11],[2,12],[12,13],[13,14],[2,1],[1,15],[15,17],[1,16],[16,18]]
col=[[255,0,0],[255,85,0],[255,170,0],[255,255,0],[170,255,0],[85,255,0],[0,255,0],[0,255,85],[0,255,170],[0,255,255],[0,170,255],[0,85,255],[0,0,255],[85,0,255],[170,0,255],[255,0,255],[255,0,170],[255,0,85]]
out=Image.new('RGB',(w,h)); d=ImageDraw.Draw(out)
for r in keep:
    k=r[5:].reshape(17,3).copy(); k[:,:2]/=sc
    print('conf',round(float(r[4]),2),'kp conf',np.round(k[:,2],2).tolist())
    P=[]
    for m in M:
        if m<0: P.append(((k[5,0]+k[6,0])/2,(k[5,1]+k[6,1])/2,min(k[5,2],k[6,2])))
        else: P.append(tuple(k[m]))
    for i,(p,q) in enumerate(limb):
        A,B=P[p-1],P[q-1]
        if A[2]<0.5 or B[2]<0.5: continue
        d.line([A[0],A[1],B[0],B[1]],fill=tuple(int(c*0.6) for c in col[i]),width=max(4,w//128))
    for i,pt in enumerate(P):
        if pt[2]<0.5: continue
        rr=max(4,w//128); d.ellipse([pt[0]-rr,pt[1]-rr,pt[0]+rr,pt[1]+rr],fill=tuple(col[i]))
Image.blend(im,out,0.7).resize((512,512)).save('pose_overlay.png')
