package com.khodroyar.app.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 7.0.1 regression: in 7.0.0 every photo was rejected with «تصویر باز نشد» before the model was needed, because the
 * bounds-only decode (which always returns null) was treated as a failed open. These steps run on any ABI, so the
 * x86_64 CI emulator now covers them. No model is loaded here.
 */
class ReportVisionDecodeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = mutableListOf<File>()

    @After fun cleanUp() { files.forEach { it.delete() } }

    /** A white sheet with a ruled 10-column × 12-row table, like a printed service report. */
    private fun reportJpeg(w: Int, h: Int, orientation: Int = ExifInterface.ORIENTATION_NORMAL): Uri {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(120, 85, 50)) // table-top around the paper
        val paper = Paint().apply { color = Color.WHITE }
        val left = w * 0.08f; val top = h * 0.06f; val right = w * 0.92f; val bottom = h * 0.94f
        c.drawRect(left, top, right, bottom, paper)
        val ink = Paint().apply { color = Color.BLACK; strokeWidth = maxOf(2f, w / 900f) }
        val tl = left + (right - left) * 0.05f; val tr = right - (right - left) * 0.05f
        val tt = top + (bottom - top) * 0.12f; val tb = bottom - (bottom - top) * 0.05f
        for (i in 0..12) { val y = tt + (tb - tt) * i / 12f; c.drawLine(tl, y, tr, y, ink) }
        for (i in 0..10) { val x = tl + (tr - tl) * i / 10f; c.drawLine(x, tt, x, tb, ink) }
        val file = File(context.cacheDir, "vision-decode-${files.size}.jpg").also { files += it }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        if (orientation != ExifInterface.ORIENTATION_NORMAL) {
            ExifInterface(file.absolutePath).apply { setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString()); saveAttributes() }
        }
        return Uri.fromFile(file)
    }

    @Test fun aNormalPhotoDecodesWithItsSize() {
        val bmp = ReportVisionPipeline(context).decode(reportJpeg(1200, 1600))
        assertNotNull("7.0.0 bug: a valid JPEG must decode", bmp)
        assertEquals(1200, bmp!!.width)
        assertEquals(1600, bmp.height)
    }

    @Test fun aLargeCameraPhotoIsDownsampledWithinTheLimit() {
        val bmp = ReportVisionPipeline(context).decode(reportJpeg(3000, 4000))!!
        assertTrue(maxOf(bmp.width, bmp.height) <= ReportVisionPipeline.DECODE_LONG_EDGE)
        assertEquals(1500, bmp.width) // inSampleSize 2, aspect kept
    }

    @Test fun exifRotationIsApplied() {
        val bmp = ReportVisionPipeline(context).decode(reportJpeg(1600, 1200, ExifInterface.ORIENTATION_ROTATE_90))!!
        assertEquals(1200, bmp.width)
        assertEquals(1600, bmp.height)
    }

    @Test fun aBrokenFileIsRejectedWithoutCrashing() {
        val file = File(context.cacheDir, "vision-decode-broken.jpg").also { files += it; it.writeText("not an image") }
        assertNull(ReportVisionPipeline(context).decode(Uri.fromFile(file)))
    }

    @Test fun prepareGetsPastTheDecodeStepWithoutTheModel() {
        val uri = reportJpeg(1500, 2000)
        val failure = runCatching { runBlocking { ReportVisionPipeline(context).prepare(uri) { } } }.exceptionOrNull()
        if (failure != null) {
            assertTrue("unexpected ${failure.javaClass.simpleName}", failure is ReportVisionPipeline.PipelineException)
            assertNotEquals("تصویر باز نشد؛ فایل دیگری انتخاب کنید.", (failure as ReportVisionPipeline.PipelineException).userMessage)
        }
    }
}
