package com.khodroyar.app.workreport

import java.util.Locale

/**
 * What exactly goes to FastOCR for one page. Diagnosis of a photo that failed with
 * `no_text_detected` (docs/OCR-PHOTO-FAILURE.md) showed the old image path wrapped every
 * photo into a PdfDocument page whose size in points equals its size in pixels. That
 * declares 72 dpi (a 23 × 50 inch page) and also downscaled the camera frame. FastOCR
 * accepts JPEG/PNG/WebP images directly at the same one-page cost, so image sources are now
 * sent as images. PDF sources keep the old byte-for-byte or rasterised-PDF path.
 */
enum class ReportImageFormat(val extension: String, val mime: String, val label: String) {
    JPEG("jpg", "image/jpeg", "JPEG"), PNG("png", "image/png", "PNG"), WEBP("webp", "image/webp", "WebP"),
}

class ReportUpload(
    val bytes: ByteArray, val extension: String, val mime: String,
    val width: Int, val height: Int, val kind: Kind,
) {
    enum class Kind { ORIGINAL_IMAGE, ENCODED_IMAGE, ORIGINAL_PDF, RASTER_PDF }
    fun filename(pageNumber: Int) = "page-$pageNumber.$extension"

    /** Safe summary only: format, size, pixels and how it was produced; never page content. */
    fun describe(): String {
        val mb = String.format(Locale.US, "%.1f", bytes.size / 1_048_576.0)
        val format = when (mime) { "application/pdf" -> "PDF"; else -> ReportImageFormat.entries.firstOrNull { it.mime == mime }?.label ?: mime }
        val how = when (kind) {
            Kind.ORIGINAL_IMAGE -> "اصل تصویر"
            Kind.ENCODED_IMAGE -> "تصویرِ چرخانده/تبدیل‌شده"
            Kind.ORIGINAL_PDF -> "اصل PDF"
            Kind.RASTER_PDF -> "PDF بازسازی‌شده"
        }
        val pixels = if (width > 0 && height > 0) " · ${width}×$height px" else ""
        return "$format $mb MB$pixels · $how"
    }

    override fun toString() = "ReportUpload(${describe()})" // never dumps bytes
}

object ReportUploadPlan {
    /** Pixel ceiling for a decoded upload bitmap: memory-safe, keeps phone photos at native size. */
    const val MAX_ENCODE_PIXELS = 12_000_000
    const val MAX_ENCODE_EDGE = 6_000
    /** Larger originals are re-encoded under MAX_ENCODE_*; FastOCR's own pixel cap is unpublished. */
    const val MAX_DIRECT_PIXELS = 25_000_000L
    val JPEG_QUALITIES = intArrayOf(95, 92, 88)

    fun sniff(head: ByteArray): ReportImageFormat? = when {
        head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() -> ReportImageFormat.JPEG
        head.size >= 8 && head.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) -> ReportImageFormat.PNG
        head.size >= 12 && String(head, 0, 4, Charsets.US_ASCII) == "RIFF" && String(head, 8, 4, Charsets.US_ASCII) == "WEBP" -> ReportImageFormat.WEBP
        else -> null // HEIC/HEIF, GIF, BMP, … are decoded and re-encoded
    }

    /**
     * Send the user's file byte-for-byte only when the service would see exactly what the
     * app shows: an accepted format, no EXIF/manual rotation to bake in, within limits.
     */
    fun sendOriginal(format: ReportImageFormat?, sizeBytes: Long, width: Int, height: Int, exifOrientation: Int, userRotation: Int): Boolean =
        format != null && sizeBytes in 1..FastOcrClient.MAX_IMAGE_BYTES.toLong() &&
            width > 0 && height > 0 && width.toLong() * height <= MAX_DIRECT_PIXELS &&
            exifOrientation in setOf(0, 1) && userRotation == 0
}
