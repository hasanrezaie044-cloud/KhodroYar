package com.khodroyar.app.workreport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure decision logic of the FastOCR upload payload (no Android bitmap/network). */
class ReportUploadPlanTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test fun sniffsAcceptedFormatsAndRejectsHeicSoItIsReencoded() {
        assertEquals(ReportImageFormat.JPEG, ReportUploadPlan.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE1, 0, 0)))
        assertEquals(ReportImageFormat.PNG, ReportUploadPlan.sniff(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0)))
        assertEquals(ReportImageFormat.WEBP, ReportUploadPlan.sniff("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)))
        // Samsung camera HEIC: ....ftypheic — not accepted by FastOCR, must be decoded first.
        assertNull(ReportUploadPlan.sniff(bytes(0, 0, 0, 0x18) + "ftypheic\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)))
        assertNull(ReportUploadPlan.sniff(ByteArray(0)))
        assertNull(ReportUploadPlan.sniff("%PDF-1.4".toByteArray()))
    }

    @Test fun originalBytesOnlyWhenNothingMustBeBakedIn() {
        val jpeg = ReportImageFormat.JPEG
        // The scanned CamScanner page: 2130×3007 JPEG, no EXIF orientation → sent untouched.
        assertTrue(ReportUploadPlan.sendOriginal(jpeg, 660_841, 2130, 3007, 0, 0))
        assertTrue(ReportUploadPlan.sendOriginal(jpeg, 660_841, 2130, 3007, 1, 0))
        // EXIF-rotated camera JPEG or a manual quarter turn → re-encode with the rotation applied.
        assertFalse(ReportUploadPlan.sendOriginal(jpeg, 2_000_000, 4000, 1848, 6, 0))
        assertFalse(ReportUploadPlan.sendOriginal(jpeg, 660_841, 2130, 3007, 1, 1))
        // HEIC (format null), over 20 MiB, or over the pixel ceiling → re-encode.
        assertFalse(ReportUploadPlan.sendOriginal(null, 1_445_783, 4000, 1848, 6, 0))
        assertFalse(ReportUploadPlan.sendOriginal(jpeg, FastOcrClient.MAX_IMAGE_BYTES + 1L, 3000, 4000, 1, 0))
        assertFalse(ReportUploadPlan.sendOriginal(jpeg, 9_000_000, 8160, 6120, 1, 0))
        assertFalse(ReportUploadPlan.sendOriginal(jpeg, 0, 100, 100, 1, 0))
    }

    @Test fun encodeCeilingKeepsAPhonePhotoAtNativeResolution() {
        // The failing photo decodes to 4000×1848 (7.4 MP): no downscale under the new ceiling,
        // whereas the old PDF path shrank it to 3600×1663.
        val plan = ReportRasterPlan.of(4000, 1848, ReportUploadPlan.MAX_ENCODE_PIXELS, ReportUploadPlan.MAX_ENCODE_EDGE)
        assertEquals(4000, plan.width); assertEquals(1848, plan.height); assertEquals(1, plan.sample)
        val old = ReportRasterPlan.of(4000, 1848, 6_000_000, 3600)
        assertEquals(3600, old.width); assertEquals(1663, old.height)
        // A 50 MP frame is bounded for memory.
        val huge = ReportRasterPlan.of(8160, 6120, ReportUploadPlan.MAX_ENCODE_PIXELS, ReportUploadPlan.MAX_ENCODE_EDGE)
        assertTrue(huge.width.toLong() * huge.height <= ReportUploadPlan.MAX_ENCODE_PIXELS && maxOf(huge.width, huge.height) <= 6000)
    }

    @Test fun payloadSummaryIsSafeAndNamesTheExtension() {
        val image = ReportUpload(ByteArray(2_400_000), "jpg", "image/jpeg", 1848, 4000, ReportUpload.Kind.ENCODED_IMAGE)
        assertEquals("page-3.jpg", image.filename(3))
        assertEquals("JPEG 2.3 MB · 1848×4000 px · تصویرِ چرخانده/تبدیل‌شده", image.describe())
        val pdf = ReportUpload(ByteArray(1_048_576), "pdf", "application/pdf", 0, 0, ReportUpload.Kind.ORIGINAL_PDF)
        assertEquals("PDF 1.0 MB · اصل PDF", pdf.describe())
        assertFalse(image.toString().contains("[B@"))
    }
}
