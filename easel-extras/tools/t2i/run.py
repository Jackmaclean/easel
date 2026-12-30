import MNN, numpy as np, time, sys
f=sys.argv[1]
it=MNN.Interpreter(f); it.setExternalFile('zero.weight')
s=it.createSession({'backend':'CPU','numThread':2,'precision':'low','memory':'low'})
ins=it.getSessionInputAll(s)
print({k:v.getShape() for k,v in ins.items()})
def setin(n,shape,val=0.0):
    t=ins[n]; it.resizeTensor(t,shape)
for n,sh in [('encoder_hidden_states',(1,77,2048)),('text_embeds',(1,1280)),('time_ids',(1,6))]:
    if n in ins: it.resizeTensor(ins[n],sh)
it.resizeSession(s)
for n,t in ins.items():
    sh=t.getShape(); a=np.zeros(sh,dtype=np.float32)
    if n.startswith('adapter'): a+=0.5
    if n=='timestamp': a+=500
    tmp=MNN.Tensor(sh,MNN.Halide_Type_Float,a,MNN.Tensor_DimensionType_Caffe); t.copyFrom(tmp)
t0=time.time(); r=it.runSession(s); print('run code',r,'seconds',round(time.time()-t0,1))
o=it.getSessionOutputAll(s)
for k,v in o.items():
    sh=v.getShape(); tmp=MNN.Tensor(sh,MNN.Halide_Type_Float,np.zeros(sh,dtype=np.float32),MNN.Tensor_DimensionType_Caffe); v.copyToHostTensor(tmp)
    a=np.array(tmp.getData()); print(k,sh,'mean',float(np.nanmean(a)),'nan',int(np.isnan(a).sum()))
