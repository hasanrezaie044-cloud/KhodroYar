#!/usr/bin/env python3
"""7.1.0 — numpy reference of the UVDoc grid network, read from a KYUVDOC1 file (independent of the C++ reader).

    python3 reference.py MODEL.kyuv INPUT.f32 GRID.f32
INPUT.f32 = 3×712×488 little-endian float32 (planar RGB 0..1); GRID.f32 receives 2×45×31.
Mirrors model.py's UVDocnet.forward (2-D head only) with BatchNorm already folded.
"""
import struct
import sys

import numpy as np


def read(path):
    with open(path, "rb") as f:
        assert f.read(8) == b"KYUVDOC1"
        count, prelu = struct.unpack("<If", f.read(8))
        layers = {}
        for _ in range(count):
            (n,) = struct.unpack("<B", f.read(1))
            name = f.read(n).decode()
            o, c, kh, kw = struct.unpack("<4I", f.read(16))
            w = np.frombuffer(f.read(o * c * kh * kw * 2), "<f2").astype(np.float32).reshape(o, c, kh, kw)
            b = np.frombuffer(f.read(o * 4), "<f4").astype(np.float32)
            layers[name] = (w, b)
        assert f.read(1) == b""
    return layers, prelu


def conv(x, wb, stride=1, dil=1, pad=None, reflect=False):
    w, b = wb
    c, h, wd = x.shape
    o, _, k, _ = w.shape
    if pad is None:
        pad = dil * (k // 2)
    xp = np.pad(x, ((0, 0), (pad, pad), (pad, pad)), mode="reflect" if reflect else "constant")
    ho = (h + 2 * pad - dil * (k - 1) - 1) // stride + 1
    wo = (wd + 2 * pad - dil * (k - 1) - 1) // stride + 1
    cols = np.empty((c, k, k, ho, wo), np.float32)
    for i in range(k):
        for j in range(k):
            cols[:, i, j] = xp[:, i * dil:i * dil + stride * (ho - 1) + 1:stride, j * dil:j * dil + stride * (wo - 1) + 1:stride]
    return (w.reshape(o, -1) @ cols.reshape(c * k * k, ho * wo) + b[:, None]).reshape(o, ho, wo)


def relu(x):
    return np.maximum(x, 0)


def forward(L, prelu, x):
    x = relu(conv(x, L["head0"], stride=2, pad=2))
    x = relu(conv(x, L["head1"], stride=2, pad=2))
    for li, (blocks, stride) in enumerate([(3, 1), (4, 2), (6, 2)]):
        for bi in range(blocks):
            p = f"l{li + 1}b{bi}"
            top = bi == 0
            s = stride if top else 1
            dil = 1 if top else 3
            res = conv(x, L[p + "ds"], stride=s, pad=2) if p + "ds" in L else x
            o = relu(conv(x, L[p + "c1"], stride=s, dil=dil))
            x = relu(conv(o, L[p + "c2"], dil=dil) + res)
    branches = []
    for i, dils in enumerate([[1], [2], [5], [8, 3, 2], [12, 7, 4], [18, 12, 6]], start=1):
        y = x
        for j, d in enumerate(dils):
            y = relu(conv(y, L[f"br{i}_{j}"], dil=d))
        branches.append(y)
    x = relu(conv(np.concatenate(branches, 0), L["concat"], pad=0))
    y = conv(x, L["out0"], reflect=True)
    y = np.where(y > 0, y, prelu * y)
    return conv(y, L["out1"], reflect=True)


if __name__ == "__main__":
    L, prelu = read(sys.argv[1])
    x = np.fromfile(sys.argv[2], "<f4").reshape(3, 712, 488)
    g = forward(L, prelu, x).astype("<f4")
    assert g.shape == (2, 45, 31), g.shape
    g.tofile(sys.argv[3])
    print("reference grid", float(g.min()), float(g.max()))
