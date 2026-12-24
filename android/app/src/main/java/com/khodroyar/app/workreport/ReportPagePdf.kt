package com.khodroyar.app.workreport

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * In-memory single-page upload format; no network, files, models or credentials.
 * The page size declares the raster's real resolution (points = px·72/dpi). Before 6.8.1 the
 * page was px points, i.e. 72 dpi, so a re-rasterised A4 page claimed to be ~28×40 inches.
 * The bitmap is embedded at full pixel resolution and only scaled by the page transform.
 */
object ReportPagePdf {
    /** [render] rasterises PDF pages at 220/72 scale, i.e. 220 dpi. */
    const val RASTER_DPI = 220

    fun pagePoints(pixels: Int, dpi: Int = RASTER_DPI): Int {
        require(pixels > 0 && dpi in 72..1200)
        return (pixels * 72.0 / dpi).roundToInt().coerceAtLeast(1)
    }

    fun encode(bitmap: Bitmap, dpi: Int = RASTER_DPI): ByteArray {
        val doc = PdfDocument()
        return try {
            val w = pagePoints(bitmap.width, dpi); val h = pagePoints(bitmap.height, dpi)
            val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
            page.canvas.drawBitmap(bitmap, Matrix().apply { setScale(w.toFloat() / bitmap.width, h.toFloat() / bitmap.height) }, null)
            doc.finishPage(page)
            ByteArrayOutputStream().also { doc.writeTo(it) }.toByteArray()
        } finally { doc.close() }
    }
}
