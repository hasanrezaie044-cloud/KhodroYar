package com.khodroyar.app.workreport.company

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import java.io.File
import java.io.OutputStream

/**
 * 8.0.0: prints [CompanyFormLayout] into an A4 portrait PDF with Android's own text stack (Persian shaping and bidi
 * are native), using the app's Vazirmatn so the statement looks the same on every phone.
 */
object CompanyFormPdf {
    internal class CanvasPainter(private val canvas: Canvas, private val regular: Typeface, private val bold: Typeface) : FormPainter {
        private val paint = TextPaint().apply { isAntiAlias = true; color = Color.BLACK; isSubpixelText = true }
        private val stroke = Paint().apply { isAntiAlias = true; color = Color.BLACK; style = Paint.Style.STROKE; strokeCap = Paint.Cap.SQUARE }

        private fun prepare(size: Float, b: Boolean): TextPaint = paint.apply { textSize = size; typeface = if (b) bold else regular }

        override fun measure(text: String, size: Float, bold: Boolean): Float = prepare(size, bold).measureText(text)

        override fun text(text: String, x: Float, baseline: Float, size: Float, bold: Boolean, align: FormPainter.Align) {
            if (text.isEmpty()) return
            val p = prepare(size, bold)
            val w = p.measureText(text)
            p.textAlign = Paint.Align.LEFT
            val left = when (align) {
                FormPainter.Align.LEFT -> x
                FormPainter.Align.CENTER -> x - w / 2
                FormPainter.Align.RIGHT -> x - w
            }
            canvas.drawText(text, left, baseline, p)
        }

        override fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float) {
            stroke.strokeWidth = width
            canvas.drawLine(x1, y1, x2, y2, stroke)
        }
    }

    private fun fonts(context: Context): Pair<Typeface, Typeface> {
        val regular = runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, com.khodroyar.app.R.font.vazirmatn_regular) }.getOrNull()
            ?: Typeface.DEFAULT
        val bold = runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, com.khodroyar.app.R.font.vazirmatn_bold) }.getOrNull()
            ?: Typeface.DEFAULT_BOLD
        return regular to bold
    }

    /** Writes every page; returns the page count. */
    fun write(context: Context, doc: CompanyFormDocument, out: OutputStream): Int {
        val (regular, bold) = fonts(context)
        val layout = CompanyFormLayout(doc)
        val pdf = PdfDocument()
        try {
            for (i in 0 until layout.pageCount) {
                val info = PdfDocument.PageInfo.Builder(CompanyFormLayout.PAGE_W.toInt(), CompanyFormLayout.PAGE_H.toInt(), i + 1).create()
                val page = pdf.startPage(info)
                page.canvas.drawColor(Color.WHITE)
                layout.draw(i, CanvasPainter(page.canvas, regular, bold))
                pdf.finishPage(page)
            }
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
        return layout.pageCount
    }

    fun write(context: Context, doc: CompanyFormDocument, file: File): Int {
        file.parentFile?.mkdirs()
        return file.outputStream().buffered().use { write(context, doc, it) }
    }

    /** One page as a bitmap (the on-screen preview is drawn by the very same layout as the PDF). */
    fun renderPage(context: Context, doc: CompanyFormDocument, page: Int, scale: Float = 2f): android.graphics.Bitmap {
        val (regular, bold) = fonts(context)
        val layout = CompanyFormLayout(doc)
        val bmp = android.graphics.Bitmap.createBitmap((CompanyFormLayout.PAGE_W * scale).toInt(), (CompanyFormLayout.PAGE_H * scale).toInt(),
            android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        canvas.scale(scale, scale)
        layout.draw(page.coerceIn(0, layout.pageCount - 1), CanvasPainter(canvas, regular, bold))
        return bmp
    }

    /** «صورت-حساب-کارکرد-مرداد-1405» — safe for every share target. */
    fun fileStem(doc: CompanyFormDocument): String =
        "صورت-حساب-کارکرد-${com.khodroyar.app.core.jalali.Jalali.monthName(doc.month)}-${doc.year}"
}
