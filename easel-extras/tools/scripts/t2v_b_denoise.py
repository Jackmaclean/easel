# same math as Pipeline::generateMotion (scaled-linear betas, trailing timesteps, Euler, cfg 1)
import numpy as np, MNN, math, time
F, H = 16, 48
steps = 4
ac = []; prod = 1.0; b0, b1 = math.sqrt(0.00085), math.sqrt(0.012)
for i in range(1000):
    b = 0.00085 + (0.012 - 0.00085) * i / 999.0; prod *= 1 - b; ac.append(prod)
ts = [int(round(1000 - k * 1000 / steps)) - 1 for k in range(steps)]
sig = [math.sqrt((1 - ac[t]) / ac[t]) for t in ts] + [0.0]
print('ts', ts, 'sig', [round(s, 3) for s in sig])
rng = np.random.default_rng(1)
lat = rng.standard_normal((F, 4, H, H)).astype(np.float32) * sig[0]
enc = np.repeat(np.load('/home/claude/motion/t2v/enc.npy'), F, 0).astype(np.float32)
it = MNN.Interpreter('/home/claude/motion/test/unet_motion.mnn')
s = it.createSession({'backend': 'CPU', 'numThread': 2, 'precision': 'normal', 'memory': 2})
for k, v in {'sample': lat, 'timestep': np.array([1], np.int32), 'encoder_hidden_states': enc}.items(): it.resizeTensor(it.getSessionInput(s, k), v.shape)
it.resizeSession(s)
def put(k, v):
    it.getSessionInput(s, k).copyFrom(MNN.Tensor(v.shape, MNN.Halide_Type_Int if v.dtype == np.int32 else MNN.Halide_Type_Float, v, MNN.Tensor_DimensionType_Caffe))
put('encoder_hidden_states', enc)
for k in range(steps):
    t0 = time.time()
    put('sample', (lat / math.sqrt(sig[k] ** 2 + 1)).astype(np.float32)); put('timestep', np.array([ts[k]], np.int32))
    it.runSession(s)
    o = it.getSessionOutput(s, 'out_sample')
    h = MNN.Tensor(o.getShape(), MNN.Halide_Type_Float, np.zeros(o.getShape(), np.float32), MNN.Tensor_DimensionType_Caffe); o.copyToHostTensor(h)
    eps = np.array(h.getData()).reshape(o.getShape()).astype(np.float32)
    lat = lat + (sig[k + 1] - sig[k]) * eps
    print('step', k, round(time.time() - t0, 1), 's', flush=True)
np.save('/home/claude/motion/t2v/lat.npy', lat)
