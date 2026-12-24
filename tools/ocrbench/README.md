# Offline OCR bench (no network, no FastOCR calls)

Diagnostic mirrors of the app's upload path plus a local Tesseract *proxy*. Real documents and
ground truth are private and never committed.

- `android_pipeline.py`: 6.8.0 decode/raster/EXIF/72-dpi-PDF path (BitmapFactory semantics).
- `app_payload.py SRC OUT`: 6.8.1 `ReportDocuments.uploadFor` mirror (image sent as image).
- `tess_probe.py TESSDATA IMG [dpi] [psm]`: Tesseract text/confidence probe.
- `score.py GT.json TEXT`: token recall of dates/serial/km/hours/ordinal/places (no row association).
- `page_crop.py`: experimental paper detector; unreliable when the page touches the frame edges.

Requires pillow, pillow-heif, numpy, opencv-python-headless and tesserocr. See
[docs/OCR-PHOTO-FAILURE.md](../../docs/OCR-PHOTO-FAILURE.md).
