"""pack.py in.raw w h d out.tdcv : a raw RGBA8 texture as the mod reads it (CloudVolumes)."""
import sys, zlib, struct, numpy as np
f, w, h, d, out = sys.argv[1], *map(int, sys.argv[2:5]), sys.argv[5]
a = np.fromfile(f, np.uint8).reshape(d, h, w, 4)
parts = []
for c in range(4):
    p = a[..., c].astype(np.int16)
    for ax in (2, 1, 0):                      # differences along x, then y, then z, modulo 256
        q = p.copy(); s = [slice(None)] * 3; t = [slice(None)] * 3
        s[ax] = slice(1, None); t[ax] = slice(None, -1)
        q[tuple(s)] -= p[tuple(t)]; p = q
    parts.append((p & 255).astype(np.uint8).tobytes())
z = zlib.compress(b''.join(parts), 9)
open(out, 'wb').write(struct.pack('>4siii', b'TDCV', w, h, d) + z)
print(out, len(z) + 16)
