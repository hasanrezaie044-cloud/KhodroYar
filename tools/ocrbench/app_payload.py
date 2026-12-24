"""Mirror of ReportDocuments.uploadFor (6.8.1) for local, offline benchmarking.

Image sources: JPEG/PNG/WebP with EXIF orientation 0/1, no manual turn, <= 20 MiB and
<= 25 MP are sent byte-for-byte; otherwise the oriented bitmap (<= 12 MP / 6000 px edge)
is encoded as JPEG q95 (q92/q88 only if > 20 MiB). Never a PDF page for an image.

usage: app_payload.py SOURCE OUT_DIR  -> prints a JSON summary of the payload
"""
import hashlib
import io
import json
import os
import sys

from android_pipeline import coded_frame, render

MAX_IMAGE_BYTES = 20 * 1024 * 1024
SIGS = {b"\xff\xd8\xff": ("jpg", "image/jpeg"), b"\x89PNG\r\n\x1a\n": ("png", "image/png")}


def sniff(head: bytes):
    for sig, kind in SIGS.items():
        if head.startswith(sig):
            return kind
    if head[:4] == b"RIFF" and head[8:12] == b"WEBP":
        return ("webp", "image/webp")
    return None


def upload_for(path, rotation=0):
    data = open(path, "rb").read()
    fmt = sniff(data[:16])
    frame, orientation = coded_frame(path)
    w, h = frame.size
    if fmt and 0 < len(data) <= MAX_IMAGE_BYTES and w * h <= 25_000_000 and orientation in (0, 1) and rotation == 0:
        return data, fmt[0], fmt[1], (w, h), "ORIGINAL_IMAGE"
    img, _ = render(path, 12_000_000, 6000)
    for q in (95, 92, 88):
        buf = io.BytesIO(); img.save(buf, "JPEG", quality=q)
        if buf.tell() <= MAX_IMAGE_BYTES:
            return buf.getvalue(), "jpg", "image/jpeg", img.size, "ENCODED_IMAGE"
    raise ValueError("over 20 MiB")


if __name__ == "__main__":
    src, out = sys.argv[1], sys.argv[2]
    os.makedirs(out, exist_ok=True)
    data, ext, mime, size, kind = upload_for(src)
    name = os.path.splitext(os.path.basename(src))[0] + "_app690." + ext
    open(os.path.join(out, name), "wb").write(data)
    print(json.dumps({"file": name, "mime": mime, "bytes": len(data), "pixels": size, "kind": kind,
                      "sha256": hashlib.sha256(data).hexdigest()}))
