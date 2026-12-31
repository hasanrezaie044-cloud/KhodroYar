package com.khodroyar.app.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.khodroyar.app.scanner.core.TableScan
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * 7.0.9 regression: in 7.0.8 the report scanner answered «تصویر باز نشد» for EVERY picture (camera and gallery),
 * because the bounds-only decode — which always returns null — was treated as a failed open. These run the real
 * Android decode (BitmapFactory + EXIF) on the CI emulator, then the scanner core and the file handed to the reader.
 */
class TableScannerLoadTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = mutableListOf<File>()

    @After fun cleanUp() { files.forEach { it.delete() } }

    /** A printed table on a white sheet, photographed at an angle on an orange wooden desk. */
    private fun photoJpeg(w: Int, h: Int, orientation: Int = ExifInterface.ORIENTATION_NORMAL): Uri {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(205, 140, 75))
        val sheet = Path().apply {
            moveTo(w * 0.16f, h * 0.10f); lineTo(w * 0.86f, h * 0.12f); lineTo(w * 0.90f, h * 0.92f); lineTo(w * 0.10f, h * 0.90f); close()
        }
        c.drawPath(sheet, Paint().apply { color = Color.rgb(240, 240, 236); isAntiAlias = true })
        // Table inside the sheet (drawn axis-aligned in a slightly smaller box: enough for the frame search).
        val ink = Paint().apply { color = Color.rgb(30, 30, 30); strokeWidth = maxOf(2f, w / 700f) }
        val l = w * 0.22f; val r = w * 0.80f; val t = h * 0.18f; val b = h * 0.84f
        for (i in 0..24) { val y = t + (b - t) * i / 24f; c.drawLine(l, y, r, y, ink) }
        for (j in 0..11) { val x = l + (r - l) * j / 11f; c.drawLine(x, t, x, b, ink) }
        val file = File(context.cacheDir, "scanner-load-${files.size}.jpg").also { files += it }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        if (orientation != ExifInterface.ORIENTATION_NORMAL) {
            ExifInterface(file.absolutePath).apply { setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString()); saveAttributes() }
        }
        return Uri.fromFile(file)
    }

    @Test fun aCameraPhotoLoadsWithItsSizeAndPaperMap() {
        val src = TableScanner.load(context, photoJpeg(1500, 2000))
        assertEquals(1500, src.luma.w)
        assertEquals(2000, src.luma.h)
        assertEquals(TableScan.PAPER_EDGE, maxOf(src.paper.w, src.paper.h))
        assertTrue(maxOf(src.preview.width, src.preview.height) <= TableScanner.PREVIEW_LONG_EDGE)
        // The desk is dark in the paper map, the sheet bright.
        assertTrue(src.paper[2, 2] < 80)
        assertTrue(src.paper[src.paper.w / 2, src.paper.h / 2] > 180)
    }

    @Test fun exifRotationIsAppliedToPageMapAndPreview() {
        val src = TableScanner.load(context, photoJpeg(2000, 1500, ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(1500, src.luma.w)
        assertEquals(2000, src.luma.h)
        assertTrue("paper map upright too", src.paper.h > src.paper.w)
        assertTrue("preview upright too", src.preview.height > src.preview.width)
    }

    @Test fun aLargePhotoIsDownsampledWithinTheLimit() {
        val src = TableScanner.load(context, photoJpeg(3000, 9000))
        assertTrue(maxOf(src.luma.w, src.luma.h) <= TableScanner.DECODE_LONG_EDGE)
        assertEquals(3000.0 / 9000.0, src.luma.w.toDouble() / src.luma.h, 0.01)
    }

    @Test fun aBrokenFileSaysWhy() {
        val file = File(context.cacheDir, "scanner-load-broken.jpg").also { files += it; it.writeText("not an image") }
        try {
            TableScanner.load(context, Uri.fromFile(file)); fail("a text file must not load")
        } catch (e: TableScanner.LoadException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("قالب"))
        }
        try {
            TableScanner.load(context, Uri.fromFile(File(context.cacheDir, "scanner-load-missing.jpg"))); fail("a missing file must not load")
        } catch (e: TableScanner.LoadException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("پیدا نشد"))
        }
    }

    @Test fun thePhotoIsScannedAndTheReaderGetsADecodablePage() {
        val src = TableScanner.load(context, photoJpeg(1500, 2000))
        val out = TableScan.process(src.luma, src.paper, TableScan.Method.AUTO)
        assertNotNull("a photo is processed, not passed through: ${out.notes}", out.page)
        val page = out.page!!
        assertTrue("cut to the sheet/table: ${page.w}×${page.h}", page.w < src.luma.w && page.h < src.luma.h)
        val uri = TableScanner.forReader(context, page)
        val decoded = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
        assertNotNull(decoded)
        assertEquals(page.w, decoded!!.width)
        assertEquals(page.h, decoded.height)
        assertNull("no original kept without one", TableScanner.originalFor(context, uri))
        // 7.1.1: the photo as captured travels beside the page, for the reader's diagnostic export.
        val withOriginal = TableScanner.forReader(context, page, src.preview)
        val original = TableScanner.originalFor(context, withOriginal)
        assertNotNull("original kept beside the scanned page", original)
        val photo = BitmapFactory.decodeFile(original!!.absolutePath)
        assertNotNull(photo)
        assertEquals(src.preview.width, photo!!.width)
        assertEquals(src.preview.height, photo.height)
    }
}
