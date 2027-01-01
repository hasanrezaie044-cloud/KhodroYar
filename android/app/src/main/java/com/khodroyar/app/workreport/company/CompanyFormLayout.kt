package com.khodroyar.app.workreport.company

/**
 * Where a drawing backend puts text and lines. The Android PDF writer ([CompanyFormPdf]) and the JVM preview used
 * by the tests implement it; the layout below is shared, so the PDF is tested without a device.
 * Coordinates are PostScript points on an A4 portrait page (595 × 842), origin top-left; [text] takes a baseline.
 */
interface FormPainter {
    enum class Align { LEFT, CENTER, RIGHT }
    fun measure(text: String, size: Float, bold: Boolean): Float
    fun text(text: String, x: Float, baseline: Float, size: Float, bold: Boolean, align: Align)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float)
}

/**
 * Page layout of «صورت حساب کارکرد» reproduced from the printed sheet: one outer frame holding the header block and
 * the table, the «جمـع» row closing the table on the last page, and the payroll lines below the frame.
 * Every page repeats the header and the column titles; «صفحه: n از N» sits top-left like the original.
 */
class CompanyFormLayout(private val doc: CompanyFormDocument) {
    companion object {
        const val PAGE_W = 595f
        const val PAGE_H = 842f
        const val MARGIN_X = 22f
        const val MARGIN_TOP = 24f
        const val MARGIN_BOTTOM = 24f
        const val HEADER_H = 84f
        const val TITLE_H = 28f
        const val ROW_H = 16f
        const val TOTAL_H = 22f
        const val FOOTER_GAP = 12f
        const val FOOTER_LINE_H = 20f
        const val FRAME = 1.1f
        const val GRID = 0.55f

        private val body = PAGE_H - MARGIN_TOP - MARGIN_BOTTOM - HEADER_H - TITLE_H
        /** Rows on a page that is not the last one. */
        val FULL_ROWS: Int = (body / ROW_H).toInt()
        /** Rows on the last page (room for «جمـع» and the payroll lines). */
        val LAST_ROWS: Int = ((body - TOTAL_H - FOOTER_GAP - 4 * FOOTER_LINE_H) / ROW_H).toInt()

        fun pages(rowCount: Int): List<IntRange> {
            if (rowCount <= LAST_ROWS) return listOf(0 until rowCount)
            val out = mutableListOf<IntRange>()
            var i = 0
            while (rowCount - i > LAST_ROWS) {
                val take = minOf(FULL_ROWS, rowCount - i - 1)
                out += i until i + take
                i += take
            }
            out += i until rowCount
            return out
        }
    }

    val pages: List<IntRange> = pages(doc.rows.size)
    val pageCount: Int get() = pages.size

    private val left = MARGIN_X
    private val right = PAGE_W - MARGIN_X
    private val columns = CompanyColumn.entries
    /** Right edge of each column (index = column ordinal); RTL, so column 0 touches the right frame. */
    private val edges: FloatArray = run {
        val total = columns.sumOf { it.weight.toDouble() }.toFloat()
        val w = right - left
        val e = FloatArray(columns.size + 1)
        e[0] = right
        columns.forEachIndexed { i, c -> e[i + 1] = e[i] - w * c.weight / total }
        e[columns.size] = left
        e
    }
    fun columnRight(c: CompanyColumn): Float = edges[c.ordinal]
    fun columnLeft(c: CompanyColumn): Float = edges[c.ordinal + 1]

    private fun fa(s: String) = CompanyText.fa(s)

    /** Shrinks the font (down to [min]) and then ellipsizes so [text] fits [width]. */
    private fun fit(p: FormPainter, text: String, width: Float, size: Float, bold: Boolean, min: Float = 5.5f): Pair<String, Float> {
        var s = size
        while (s > min && p.measure(text, s, bold) > width) s -= 0.25f
        if (p.measure(text, s, bold) <= width) return text to s
        var t = text
        while (t.length > 1 && p.measure("$t…", s, bold) > width) t = t.dropLast(1)
        return "$t…" to s
    }

    fun draw(pageIndex: Int, p: FormPainter) {
        val range = pages[pageIndex]
        val last = pageIndex == pages.lastIndex
        val top = MARGIN_TOP
        val headerBottom = top + HEADER_H
        val titleBottom = headerBottom + TITLE_H
        val rowsBottom = titleBottom + range.count() * ROW_H
        val frameBottom = if (last) rowsBottom + TOTAL_H else rowsBottom

        drawHeader(p, top, pageIndex)

        // Outer frame (header + table) and the line under the header block.
        p.line(left, top, right, top, FRAME)
        p.line(left, frameBottom, right, frameBottom, FRAME)
        p.line(left, top, left, frameBottom, FRAME)
        p.line(right, top, right, frameBottom, FRAME)
        p.line(left, headerBottom, right, headerBottom, FRAME)
        p.line(left, titleBottom, right, titleBottom, FRAME)

        // Column titles (one or two lines, centred, like «ساعات / دراختیار»).
        columns.forEach { c ->
            val cx = (columnLeft(c) + columnRight(c)) / 2
            val w = columnRight(c) - columnLeft(c) - 3f
            if (c.lines.size == 1) {
                val (t, s) = fit(p, c.lines[0], w, 9f, false)
                p.text(fa(t), cx, headerBottom + TITLE_H / 2 + 3.2f, s, false, FormPainter.Align.CENTER)
            } else {
                c.lines.forEachIndexed { i, line ->
                    val (t, s) = fit(p, line, w, 8.2f, false)
                    p.text(fa(t), cx, headerBottom + 11.5f + i * 10.5f, s, false, FormPainter.Align.CENTER)
                }
            }
        }

        // Body rows.
        range.forEachIndexed { i, r ->
            val y = titleBottom + i * ROW_H
            drawRow(p, doc.rows[r], y)
            p.line(left, y + ROW_H, right, y + ROW_H, GRID)
        }

        // Vertical rules through titles and rows (the «جمـع» label spans ردیف … مقصد).
        for (k in 1 until columns.size) {
            val x = edges[k]
            p.line(x, headerBottom, x, rowsBottom, GRID)
            if (last && columns[k] !in CompanyColumn.TOTAL_LABEL_SPAN) p.line(x, rowsBottom, x, frameBottom, GRID)
        }
        if (last) {
            p.line(left, rowsBottom, right, rowsBottom, FRAME)
            drawTotals(p, rowsBottom)
            drawPayroll(p, frameBottom + FOOTER_GAP)
        }
    }

    private fun drawHeader(p: FormPainter, top: Float, pageIndex: Int) {
        val cx = (left + right) / 2
        val profile = doc.profile
        p.text(profile.companyName, cx, top + 18f, 12.5f, true, FormPainter.Align.CENTER)
        // Right column: تاریخ گزارش · کد راننده · شماره خودرو
        val rx = right - 8f
        fun labelled(label: String, value: String, y: Float) {
            p.text(label, rx, y, 10f, false, FormPainter.Align.RIGHT)
            val lw = p.measure(label, 10f, false)
            p.text(fa(value), rx - lw - 6f, y, 10f, false, FormPainter.Align.RIGHT)
        }
        labelled("تاریخ گزارش:", doc.reportDate, top + 19f)
        labelled("کد راننده:", profile.driverCode, top + 42f)
        labelled("شماره خودرو:", profile.plate, top + 65f)
        // Top-left: «صفحه: n از N».
        val lx = left + 10f
        val page = "صفحه: ${fa((pageIndex + 1).toString())}   از   ${fa(pageCount.toString())}"
        p.text(page, lx, top + 30f, 10f, false, FormPainter.Align.LEFT)
        // Centre: «صورت حساب: نام      نام‌خانوادگی» and «در   ماه   ماه سال».
        val nameLabel = "صورت حساب: ${profile.firstName}".trim()
        p.text(nameLabel, cx + 95f, top + 42f, 10.5f, false, FormPainter.Align.RIGHT)
        p.text(profile.lastName, cx - 12f, top + 42f, 10.5f, false, FormPainter.Align.RIGHT)
        p.text("در", cx + 60f, top + 65f, 10.5f, false, FormPainter.Align.RIGHT)
        p.text(com.khodroyar.app.core.jalali.Jalali.monthName(doc.month), cx + 12f, top + 65f, 10.5f, false, FormPainter.Align.CENTER)
        p.text("ماه ${fa(doc.year.toString())}", cx - 38f, top + 65f, 10.5f, false, FormPainter.Align.RIGHT)
    }

    private fun drawRow(p: FormPainter, r: CompanyRow, y: Float) {
        columns.forEach { c ->
            val raw = r.text(c)
            if (raw.isEmpty()) return@forEach
            val l = columnLeft(c); val rt = columnRight(c)
            val w = rt - l - 5f
            when (c) {
                CompanyColumn.ORIGIN -> {
                    val (t, s) = fit(p, raw, w, 9f, false)
                    p.text(fa(t), rt - 3f, y + 11.6f, s, false, FormPainter.Align.RIGHT)
                }
                CompanyColumn.DESTINATION -> {
                    // Printed smaller and higher in the cell on the company's sheet.
                    val (t, s) = fit(p, raw, w, 7.2f, false)
                    p.text(fa(t), rt - 3f, y + 9.4f, s, false, FormPainter.Align.RIGHT)
                }
                CompanyColumn.DATE, CompanyColumn.KM, CompanyColumn.SERIAL, CompanyColumn.REQUEST -> {
                    val (t, s) = fit(p, raw, w, 8.8f, false)
                    p.text(fa(t), (l + rt) / 2, y + 11.6f, s, false, FormPainter.Align.CENTER)
                }
                else -> {
                    val (t, s) = fit(p, raw, w, 8.8f, false)
                    p.text(fa(t), rt - 3f, y + 11.6f, s, false, FormPainter.Align.RIGHT)
                }
            }
        }
    }

    private fun drawTotals(p: FormPainter, y: Float) {
        val spanRight = columnRight(CompanyColumn.ROW)
        val spanLeft = columnLeft(CompanyColumn.DESTINATION)
        p.text("جمـــع", (spanLeft + spanRight) / 2 - 40f, y + 15f, 10.5f, false, FormPainter.Align.CENTER)
        CompanyColumn.SUMMED.forEach { c ->
            val v = CompanyText.plain(doc.total(c))
            val (t, s) = fit(p, v, columnRight(c) - columnLeft(c) - 5f, 9f, false)
            val x = if (c == CompanyColumn.KM) (columnLeft(c) + columnRight(c)) / 2 else columnRight(c) - 3f
            p.text(fa(t), x, y + 15f, s, false, if (c == CompanyColumn.KM) FormPainter.Align.CENTER else FormPainter.Align.RIGHT)
        }
    }

    private fun drawPayroll(p: FormPainter, top: Float) {
        val sheet = doc.payroll
        val slot = (right - left) / 5f
        PayrollField.GRID.forEachIndexed { line, fields ->
            val y = top + 12f + line * FOOTER_LINE_H
            fields.forEachIndexed { i, f ->
                f ?: return@forEachIndexed
                val sr = right - i * slot - 2f
                val label = "${f.label}:"
                val bold = f.kind == PayrollField.Kind.COMPUTED
                p.text(label, sr, y, 10f, bold, FormPainter.Align.RIGHT)
                val amount = sheet?.amount(f)
                if (amount != null) {
                    val lw = p.measure(label, 10f, bold)
                    val (t, s) = fit(p, fa(CompanyText.grouped(amount)), slot - lw - 8f, 9.5f, false)
                    p.text(t, sr - lw - 4f, y, s, false, FormPainter.Align.RIGHT)
                }
            }
        }
    }
}
