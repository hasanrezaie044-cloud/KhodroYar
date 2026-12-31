#!/usr/bin/env python3
"""7.1.0 — builds the scanner's «صاف‌کن هوشمند» model file from the official UVDoc checkpoint.

UVDoc: Verhoeven, Magne, Sorkine-Hornung, «UVDoc: Neural Grid-based Document Unwarping», SIGGRAPH Asia 2023.
https://github.com/tanguymagne/UVDoc — code and weights under the MIT License, Copyright (c) 2023 Tanguy MAGNE.

Steps (numpy only, no PyTorch): download the pinned source archive, check the checkpoint's SHA-256, read the
PyTorch zip pickle with a restricted unpickler (tensors only), fold every BatchNorm into its convolution, write
KYUVDOC1 (weights fp16, biases fp32, layers in execution order — see android/app/src/main/cpp/uvdoc.cpp) and check
the result's SHA-256. The output is byte-for-byte reproducible.

    python3 export_uvdoc.py OUT.kyuv [--checkpoint best_model.pkl]
"""
import collections
import hashlib
import io
import pickle
import struct
import sys
import tarfile
import urllib.request
import zipfile

import numpy as np

UVDOC_COMMIT = "4c9b82b537057aff2526e6dd118a847cdd072e82"
ARCHIVE_URL = f"https://codeload.github.com/tanguymagne/UVDoc/tar.gz/{UVDOC_COMMIT}"
CHECKPOINT_SHA256 = "7e90861b8a516eb4bc51f84bd889cb77275743d2d1d3ca8091951ec9f2b7da23"
OUTPUT_SHA256 = "b5bbb21c3c670a84f29c3e0f94bd62fb86eb267455dab5baec12c972d983af10"
EPS = 1e-5


def fetch_checkpoint() -> bytes:
    with urllib.request.urlopen(ARCHIVE_URL, timeout=120) as r:
        data = r.read()
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tar:
        member = next(m for m in tar.getmembers() if m.name.endswith("/model/best_model.pkl"))
        return tar.extractfile(member).read()


def load_state(blob: bytes) -> dict:
    z = zipfile.ZipFile(io.BytesIO(blob))
    prefix = z.namelist()[0].split("/")[0]
    dtypes = {"FloatStorage": np.float32, "LongStorage": np.int64, "HalfStorage": np.float16, "IntStorage": np.int32}

    class Storage:
        def __init__(self, dtype, key):
            self.dtype, self.key = dtype, key

    def rebuild(storage, offset, size, stride, *_):
        buf = np.frombuffer(z.read(f"{prefix}/data/{storage.key}"), dtype=storage.dtype)
        if len(size) == 0:
            return buf[offset].copy()
        return np.lib.stride_tricks.as_strided(buf[offset:], shape=size, strides=[s * buf.itemsize for s in stride]).copy()

    class Restricted(pickle.Unpickler):
        def find_class(self, module, name):
            if module == "torch._utils" and name == "_rebuild_tensor_v2":
                return rebuild
            if module == "torch._utils" and name == "_rebuild_parameter":
                return lambda data, *_: data
            if module == "collections" and name == "OrderedDict":
                return collections.OrderedDict
            if module == "torch" and name in dtypes:
                return dtypes[name]
            raise pickle.UnpicklingError(f"refusing {module}.{name}")

        def persistent_load(self, pid):
            _, dtype, key, _, _ = pid
            return Storage(dtype, key)

    return Restricted(z.open(f"{prefix}/data.pkl")).load()["model_state"]


def fold(sd, conv, bn):
    w = sd[conv + ".weight"].astype(np.float32)
    b = sd[conv + ".bias"].astype(np.float32) if conv + ".bias" in sd else np.zeros(w.shape[0], np.float32)
    if bn:
        s = sd[bn + ".weight"] / np.sqrt(sd[bn + ".running_var"] + EPS)
        w = w * s[:, None, None, None]
        b = (b - sd[bn + ".running_mean"]) * s + sd[bn + ".bias"]
    return w.astype(np.float32), b.astype(np.float32)


def layers(sd):
    out = [("head0", *fold(sd, "resnet_head.0", "resnet_head.1")), ("head1", *fold(sd, "resnet_head.3", "resnet_head.4"))]
    for li, blocks in enumerate([3, 4, 6]):
        for bi in range(blocks):
            p = f"resnet_down.layer{li + 1}.{bi}"
            top = bi == 0
            if top and p + ".downsample.0.weight" in sd:
                out.append((f"l{li + 1}b{bi}ds", *fold(sd, p + ".downsample.0", p + ".downsample.1")))
            out.append((f"l{li + 1}b{bi}c1", *fold(sd, p + (".conv1" if top else ".conv1.0"), p + ".bn1")))
            out.append((f"l{li + 1}b{bi}c2", *fold(sd, p + (".conv2" if top else ".conv2.0"), p + ".bn2")))
    for i, depth in enumerate([1, 1, 1, 3, 3, 3], start=1):
        for j in range(depth):
            out.append((f"br{i}_{j}", *fold(sd, f"bridge_{i}.{j}.0", f"bridge_{i}.{j}.1")))
    out.append(("concat", *fold(sd, "bridge_concat.0", "bridge_concat.1")))
    out.append(("out0", *fold(sd, "out_point_positions2D.0", "out_point_positions2D.1")))
    out.append(("out1", *fold(sd, "out_point_positions2D.3", None)))
    return out


def main():
    out_path = sys.argv[1]
    if "--checkpoint" in sys.argv:
        blob = open(sys.argv[sys.argv.index("--checkpoint") + 1], "rb").read()
    else:
        blob = fetch_checkpoint()
    got = hashlib.sha256(blob).hexdigest()
    if got != CHECKPOINT_SHA256:
        sys.exit(f"checkpoint sha256 {got} != {CHECKPOINT_SHA256}")
    sd = load_state(blob)
    prelu = sd["out_point_positions2D.2.weight"].astype(np.float32)
    assert prelu.shape == (1,)
    tensors = layers(sd)
    buf = io.BytesIO()
    buf.write(b"KYUVDOC1")
    buf.write(struct.pack("<If", len(tensors), float(prelu[0])))
    for name, w, b in tensors:
        nb = name.encode()
        buf.write(struct.pack("<B", len(nb)))
        buf.write(nb)
        buf.write(struct.pack("<4I", *w.shape))
        buf.write(w.astype("<f2").tobytes())
        buf.write(b.astype("<f4").tobytes())
    data = buf.getvalue()
    digest = hashlib.sha256(data).hexdigest()
    with open(out_path, "wb") as f:
        f.write(data)
    print(f"{out_path}: {len(tensors)} layers, {len(data)} bytes, sha256 {digest}")
    if digest != OUTPUT_SHA256:
        sys.exit(f"output sha256 {digest} != {OUTPUT_SHA256}")


if __name__ == "__main__":
    main()
