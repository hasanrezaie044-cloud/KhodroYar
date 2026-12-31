> **Historical (6.8.1).** FastOCR was removed in 7.2.0; reports are read only by the offline smart reader.

# Camera photo vs scan: FastOCR `no_text_detected` (6.8.1 analysis)

Inputs: the same company report page, supplied twice by the owner. They are kept privately and
are **not** in the repository.

| | camera photo | scan |
|---|---|---|
| file | HEIC, 4000×1848 coded frame, `irot` = 3, EXIF Orientation = 6 | JPEG 2130×3007, no orientation |
| FastOCR result (owner report) | `failed: no_text_detected` | text returned |

## Pipeline trace (6.8.0 code, reproduced offline in `tools/ocrbench/android_pipeline.py`)

1. **Import:** SAF copy → `noBackupFilesDir/work-report/<uuid>.img`. Bytes unchanged.
2. **Decode** (`ReportDocuments.render(page, 6 MP, 3600)`): BitmapFactory returns the coded
   frame, and `ReportRasterPlan` scales it to ≤ 6 MP / 3600 px.
   - photo: 4000×1848 → **3600×1663** (the long edge is capped *before* rotation, so the text
     loses about 10 %).
   - scan: 2130×3007 → 2061×2910.
3. **Orientation:** ExifInterface reads 6, so the bitmap is turned 90°, giving the upright photo
   1663×3600. The visible output is correct.
4. **PDF wrapping** (`ReportPagePdf.encode`): page size in points = size in pixels, which
   declares **72 dpi**. Both uploads were wrapped this way, even though FastOCR accepts
   JPEG/PNG/WebP directly ("one image = one page", same price).
   - photo: an 8.55 MB PDF with a **23.1 × 50.0 inch** page.
   - scan: a 1.62 MB PDF with a 28.6 × 40.4 inch page.
5. **Request:** create `page-1.pdf` `application/pdf` → PUT → start → poll. `no_text_detected` is a
   server-side job status. The app's parser never ran for the photo, so the parser is **not**
   involved in this failure.

## What differs between the two payloads

| measure | photo payload | scan payload |
|---|---|---|
| grey p2 / p50 / p98 | 46 / 194 / **210** (grey paper) | 1 / 255 / 255 |
| background | dark carpet above/below page (~28 % of frame) | white |
| page pixels per inch of paper | ≈ 221 (after the 10 % downscale) | ≈ 249 |
| declared page | 23 × 50 in, 72 dpi | 28.6 × 40.4 in, 72 dpi |

The scan also went through the 72-dpi wrapper and still worked, so the 72-dpi wrapper alone
does not explain the failure. The photo-specific factors are low contrast, a dark surround, an
extreme 1 : 2.17 page aspect declared as a 50-inch page, and the extra 10 % downscale. FastOCR's
own guidance asks for ≥ 300 dpi, good contrast and a page that fills the frame.

**Exact failure point:** FastOCR's text detection on the uploaded PDF page (step 5). Without a
FastOCR call we cannot prove which of the photo-specific factors trips it, and no paid or
free-quota request was made for this analysis.

## Local proxy (Tesseract 5.5.4 fas+eng, *not* FastOCR)

Recall against an owner-page ground truth that was transcribed by hand and is still unverified.

| payload | words | dates/38 | km/38 | ordinal/38 | origin+dest/57 |
|---|---|---|---|---|---|
| photo, 6.8.0 PDF @72 dpi | 51 | 0 | 1 | 5 | 0 |
| photo, 6.8.1 JPEG 1848×4000 | 220 | 0 | 18 | 16 | 33 |
| scan, 6.8.0 PDF @72 dpi | 198 | 0 | 0 | 17 | 7 |
| scan, 6.8.1 original JPEG | 374 | 10 | 13 | 25 | 32 |

Enhancement variants on the 6.8.1 photo payload gave mixed results:

| variant | dates | km | origin+dest |
|---|---|---|---|
| none | 0 | 18 | 33 |
| p2/p98 stretch | 0 | 16 | 35 |
| white point | 0 | 16 | 30 |
| CLAHE | 0 | 8 | 26 |
| background division | 7 | 9 | 38 |

No variant improves every field, and some destroy km. Following "no blind enhancement",
**none is enabled.**

## 6.8.1 change (upload payload only; OCR model and parser unchanged)

- Image pages are sent **as images** (`ReportDocuments.uploadFor`):
  - JPEG/PNG/WebP without EXIF or manual rotation are sent byte-for-byte. The scan is now sent
    exactly as the owner's file.
  - HEIC, or any rotated image, is sent as the oriented bitmap at native resolution (≤ 12 MP;
    falls back to 6 MP on OOM) in JPEG q95. The photo becomes 1848×4000, 2.2 MB.
- Rasterised PDF pages (multi-page or rotated PDFs) now declare their real 220 dpi.
- A FastOCR failure message names the payload (format, MB, pixels, how it was produced), so a
  failure can be diagnosed from a screenshot without another request.

## Open items

- **Verify on FastOCR (needs approval):** about 4 pages from the free 20-page quota.
  - The 6.8.0 PDF of the photo versus the 6.8.1 JPEG.
  - A page crop.
  - A contrast-stretched variant.
- **Not proven on a device:** whether BitmapFactory applies HEIF `irot` itself. If it did, the
  6.8.0 preview would already have shown the photo sideways.
- **Parser and structure issues** (format=text only, flattened layout, nearest-number km/hours)
  are separate from this failure. They will be handled only after the FastOCR output of a
  photo can be examined.
