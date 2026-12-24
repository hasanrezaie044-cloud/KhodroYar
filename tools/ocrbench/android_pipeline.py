"""Desktop re-implementation of the KhodroYar 6.8.0 image-upload path, for diagnosis only.

Mirrors ReportDocuments.render(page, 6_000_000, 3600) + ReportPagePdf.encode():
  * BitmapFactory decodes the *coded* frame (it never applies EXIF / HEIF irot origin),
  * ReportRasterPlan sample + density scaling,
  * EXIF orientation applied after scaling,
  * android.graphics.pdf.PdfDocument page whose size in points equals the bitmap size in
    pixels (i.e. 72 dpi) with the bitmap drawn 1:1 as a lossless Flate RGB image.
No network access. Private report images are never stored in the repository.
"""
import io
import math
import struct
import zlib

from PIL import Image

try:
    import pillow_heif
    pillow_heif.register_heif_opener()
except ImportError:  # pragma: no cover - HEIC inputs then fail loudly
    pillow_heif = None


def raster_plan(width, height, max_pixels, max_edge):
    scale = min(1.0, max_edge / max(width, height), math.sqrt(max_pixels / (width * height)))
    w = max(1, int(width * scale)); h = max(1, int(height * scale))
    sample = 1
    while sample <= (1 << 28) and max(1, width // (sample * 2)) >= w and max(1, height // (sample * 2)) >= h:
        sample *= 2
    density = int(1_000_000 * min(1.0, w * sample / width, h * sample / height))
    return w, h, sample, min(max(density, 1), 1_000_000)


def heif_exif_orientation(data: bytes) -> int:
    i = data.find(b"Exif\x00\x00")
    if i < 0:
        return 1
    t = data[i + 6:i + 6 + 4096]
    bo = "<" if t[:2] == b"II" else ">"
    ifd = struct.unpack(bo + "I", t[4:8])[0]
    for k in range(struct.unpack(bo + "H", t[ifd:ifd + 2])[0]):
        e = t[ifd + 2 + 12 * k: ifd + 14 + 12 * k]
        tag, typ, _ = struct.unpack(bo + "HHI", e[:8])
        if tag == 274:
            return struct.unpack(bo + "H", e[8:10])[0]
    return 1


def heif_irot(data: bytes) -> int:
    """Counter-clockwise quarter turns stored in the HEIF 'irot' property (0 when absent)."""
    i = data.find(b"irot")
    return data[i + 4] & 3 if i > 0 else 0


def coded_frame(path):
    """What BitmapFactory.decodeFile returns: the stored frame, no container/EXIF rotation."""
    if path.lower().endswith((".heic", ".heif")):
        raw = open(path, "rb").read()
        h = pillow_heif.open_heif(path, convert_hdr_to_8bit=True)  # libheif applies irot
        img = Image.frombytes(h.mode, h.size, bytes(h.data), "raw", h.mode, h.stride).convert("RGB")
        for _ in range(heif_irot(raw)):  # undo irot (CCW) with clockwise turns
            img = img.transpose(Image.Transpose.ROTATE_270)
        return img, heif_exif_orientation(raw)
    img = Image.open(path)
    return img.convert("RGB"), img.getexif().get(274, 1)


def render(path, max_pixels=6_000_000, max_edge=3600):
    img, orientation = coded_frame(path)
    W, H = img.size
    w, h, sample, density = raster_plan(W, H, max_pixels, max_edge)
    if sample > 1:
        img = img.resize((W // sample, H // sample), Image.Resampling.BOX)
    s = density / 1_000_000
    size = (int(img.width * s + 0.5), int(img.height * s + 0.5))
    if size != img.size:
        img = img.resize(size, Image.Resampling.BILINEAR)
    if not (img.width * img.height <= max_pixels and max(img.size) <= max_edge):
        img = img.resize((w, h), Image.Resampling.BILINEAR)
    turn = {3: Image.Transpose.ROTATE_180, 6: Image.Transpose.ROTATE_270, 8: Image.Transpose.ROTATE_90}.get(orientation)
    return (img.transpose(turn) if turn else img), orientation


def pdf_document(img, dpi=72.0, jpeg_quality=None):
    """Single-page PDF; dpi=72 reproduces PdfDocument(bitmap.width, bitmap.height)."""
    w, h = img.size
    pw, ph = w * 72.0 / dpi, h * 72.0 / dpi
    if jpeg_quality:
        buf = io.BytesIO(); img.convert("RGB").save(buf, "JPEG", quality=jpeg_quality); data = buf.getvalue(); filt = "/DCTDecode"
    else:
        data = zlib.compress(img.convert("RGB").tobytes(), 6); filt = "/FlateDecode"
    content = f"q {pw:.2f} 0 0 {ph:.2f} 0 0 cm /Im0 Do Q".encode()
    objs = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {pw:.2f} {ph:.2f}] /Resources << /XObject << /Im0 5 0 R >> >> /Contents 4 0 R >>".encode(),
        b"<< /Length %d >>\nstream\n" % len(content) + content + b"\nendstream",
        f"<< /Type /XObject /Subtype /Image /Width {w} /Height {h} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter {filt} /Length {len(data)} >>\nstream\n".encode() + data + b"\nendstream",
    ]
    out = io.BytesIO(); out.write(b"%PDF-1.4\n"); offsets = []
    for n, body in enumerate(objs, 1):
        offsets.append(out.tell()); out.write(f"{n} 0 obj\n".encode() + body + b"\nendobj\n")
    xref = out.tell(); out.write(f"xref\n0 {len(objs) + 1}\n0000000000 65535 f \n".encode())
    for o in offsets:
        out.write(f"{o:010d} 00000 n \n".encode())
    out.write(f"trailer << /Size {len(objs) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF".encode())
    return out.getvalue()
