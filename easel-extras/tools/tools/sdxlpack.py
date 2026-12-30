import numpy as np, struct, math
def quant_layer(w, bits, channels):
    """w: float32 array [oc, ic*k*k]; channels = template readType (oc*blocks). Asymmetric min/max, full linear value set (fixed size)."""
    flat = w.reshape(channels, -1).astype(np.float32)
    area = flat.shape[1]
    threshold = float((1 << (bits-1)) - 1); clamp_min = -threshold - 1
    mn = flat.min(1); mx = flat.max(1)
    scale = (mx - mn) / (threshold - clamp_min)
    offset = 1 << (bits-1); min_value = -offset; max_value = offset - 1
    safe = np.where(scale > 1e-6, scale, 1.0)
    x = (flat - mn[:, None]) / safe[:, None]
    v = np.sign(x) * np.floor(np.abs(x) + 0.5) + min_value
    v = np.clip(v, min_value, max_value)
    v = np.where((scale > 1e-6)[:, None], v, min_value).astype(np.int32)
    idx = (v + offset).astype(np.uint8).ravel()
    # header: ndims, dims (u16 or u32), count, valueset
    dims = [channels, area]; use32 = any(d > 65535 for d in dims)
    hdr = bytes([2]) + b''.join(struct.pack('<I' if use32 else '<H', d) for d in dims)
    n = 1 << bits
    hdr += bytes([n & 0xff]) + bytes([(x) & 0xff for x in range(min_value, max_value+1)])
    if bits == 8: packed = idx.tobytes()
    elif bits == 4: packed = ((idx[0::2] << 4) | idx[1::2]).astype(np.uint8).tobytes()
    else: raise ValueError(bits)
    alpha = np.stack([mn, scale], 1).astype(np.float32).ravel().tobytes()
    return hdr + packed, alpha
