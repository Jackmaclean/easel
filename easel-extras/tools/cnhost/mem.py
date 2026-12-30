import MNN, sys, resource, os, numpy as np, time
def rss(): 
    for l in open('/proc/self/status'):
        if l.startswith('VmRSS'): return int(l.split()[1])//1024
mem=sys.argv[1]; prec=sys.argv[2]; wino=int(sys.argv[3]); batch=int(sys.argv[4]); hw=int(sys.argv[5])
it=MNN.Interpreter('dl/controlnet.mnn'); it.setExternalFile('dl/controlnet.mnn.weight') if hasattr(it,'setExternalFile') else None
it.setSessionMode(10) if False else None
if wino>=0: it.setSessionHint(3, wino)
cfg={'backend':'CPU','numThread':int(os.environ.get('T','4')),'memoryMode':mem,'precision':prec}
print('rss start',rss())
s=it.createSession(cfg); print('rss session',rss())
lh=hw//8
def rs(n,shape): it.resizeTensor(it.getSessionInput(s,n),shape)
rs('sample',(batch,4,lh,lh)); rs('timestep',(1,)); rs('encoder_hidden_states',(batch,77,768)); rs('controlnet_cond',(batch,3,hw,hw)); rs('conditioning_scale',(1,))
it.resizeSession(s); print('rss resized',rss())
pass
t=time.time(); it.runSession(s); print('run s',round(time.time()-t,1),'rss after run',rss(),'peak',resource.getrusage(resource.RUSAGE_SELF).ru_maxrss//1024)
