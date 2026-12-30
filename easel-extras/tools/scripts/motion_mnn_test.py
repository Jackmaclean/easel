import numpy as np, MNN, sys, time
d = '/home/claude/motion/test'
x = np.load(f'{d}/x.npy'); enc = np.repeat(np.load(f'{d}/enc.npy'), x.shape[0], 0)
it = MNN.Interpreter(f'{d}/unet_motion.mnn')
cfg = {'backend': 'CPU', 'numThread': 2, 'precision': 'normal', 'memory': 2}
s = it.createSession(cfg)
ins = {'sample': x, 'timestep': np.array([500], np.int32), 'encoder_hidden_states': enc.astype(np.float32)}
for k, v in ins.items(): it.resizeTensor(it.getSessionInput(s, k), v.shape)
it.resizeSession(s)
for k, v in ins.items():
    t = it.getSessionInput(s, k)
    t.copyFrom(MNN.Tensor(v.shape, MNN.Halide_Type_Int if v.dtype == np.int32 else MNN.Halide_Type_Float, v, MNN.Tensor_DimensionType_Caffe))
t0 = time.time(); it.runSession(s); print('run s', round(time.time() - t0, 1))
o = it.getSessionOutput(s, 'out_sample')
h = MNN.Tensor(o.getShape(), MNN.Halide_Type_Float, np.zeros(o.getShape(), np.float32), MNN.Tensor_DimensionType_Caffe)
o.copyToHostTensor(h)
y = np.array(h.getData()).reshape(o.getShape())
r = np.load(f'{d}/ref.npy')
cos = float((y * r).sum() / np.linalg.norm(y) / np.linalg.norm(r))
print('mnn', y.shape, 'std', float(y.std()), 'ref std', float(r.std()), 'cosine', round(cos, 4), 'max abs diff', float(np.abs(y - r).max()))
# frame-to-frame structure check: do frames differ like the reference?
print('per-frame cos (first 4):', [round(float((y[i]*r[i]).sum()/np.linalg.norm(y[i])/np.linalg.norm(r[i])),4) for i in range(4)])
