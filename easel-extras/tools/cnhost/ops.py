import MNN, numpy as np, collections
hw=256
it=MNN.Interpreter('dl/controlnet.mnn'); it.setExternalFile('dl/controlnet.mnn.weight')
s=it.createSession({'backend':'CPU','numThread':4,'memoryMode':'low','precision':'low'})
def rs(n,shape): it.resizeTensor(it.getSessionInput(s,n),shape)
lh=hw//8
rs('sample',(1,4,lh,lh)); rs('timestep',(1,)); rs('encoder_hidden_states',(1,77,768)); rs('controlnet_cond',(1,3,hw,hw)); rs('conditioning_scale',(1,))
it.resizeSession(s)
big=[]
def before(ts,op): return True
def after(ts,op):
    for t in ts:
        try: n=int(np.prod(t.getShape()))
        except: n=0
        big.append((n*4/1e6, op.getType(), op.getName(), t.getShape()))
    return True
it.runSessionWithCallBackInfo(s, before, after)
big.sort(reverse=True)
for b in big[:25]: print(round(b[0],1),'MB',b[1],b[2][:60],b[3])
print('ops',len(big),'sum MB',round(sum(b[0] for b in big)))
