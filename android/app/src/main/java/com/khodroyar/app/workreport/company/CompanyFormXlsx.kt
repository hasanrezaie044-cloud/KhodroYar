package com.khodroyar.app.workreport.company

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 8.0.0: the company statement as an Excel workbook with the same structure as the printed sheet — header block
 * (company, تاریخ گزارش / کد راننده / شماره خودرو, name, month), the twelve columns right-to-left, the «جمـع» row
 * and the payroll lines — on a right-to-left sheet set up for A4 portrait printing (fit to width, titles repeated on
 * every printed page, «صفحه: n از N» in the page header). Table numbers are real numeric cells (the «جمـع» row
 * uses SUM formulas with cached values), so the file can still be calculated with.
 * A second sheet («توضیح ستون‌ها») lists where each column comes from and the per-row notes.
 * Dependency-free OOXML, like [com.khodroyar.app.export.XlsxWriter].
 */
object CompanyFormXlsx {
    const val SHEET_NAME = "صورت حساب کارکرد"
    const val NOTES_SHEET = "توضیح ستون‌ها"
    private val cols = CompanyColumn.entries
    private const val TITLE_ROW = 4
    private const val FIRST_DATA_ROW = 5

    fun write(doc: CompanyFormDocument, out: OutputStream) {
        val styles = Styles()
        val sheet1 = formSheet(doc, styles)
        val sheet2 = notesSheet(doc, styles)
        ZipOutputStream(out).use { zip ->
            zip.put("[Content_Types].xml", contentTypes())
            zip.put("_rels/.rels", ROOT_RELS)
            zip.put("docProps/app.xml", APP_XML)
            zip.put("xl/workbook.xml", workbook(doc))
            zip.put("xl/_rels/workbook.xml.rels", WORKBOOK_RELS)
            zip.put("xl/worksheets/sheet1.xml", sheet1)
            zip.put("xl/worksheets/sheet2.xml", sheet2)
            zip.put("xl/styles.xml", styles.xml())
        }
    }

    fun bytes(doc: CompanyFormDocument): ByteArray = java.io.ByteArrayOutputStream().also { write(doc, it) }.toByteArray()

    /* ------------------------------------------------------------------------------------------------ sheet 1 */

    private fun width(c: CompanyColumn): Double = when (c) {
        CompanyColumn.HIGHWAY, CompanyColumn.HOTEL, CompanyColumn.FOOD, CompanyColumn.TOLL -> maxOf(10.5, c.weight / 20.0)
        CompanyColumn.REQUEST -> 11.0
        CompanyColumn.ROW -> 5.5
        CompanyColumn.KM, CompanyColumn.HOURS, CompanyColumn.SERIAL -> 7.5
        else -> c.weight / 20.0
    }

    private fun formSheet(doc: CompanyFormDocument, st: Styles): String {
        val rows = StringBuilder()
        val merges = mutableListOf<String>()
        val last = cols.size - 1
        val p = doc.profile
        val fa = CompanyText::fa
        val totalRow = FIRST_DATA_ROW + doc.rows.size
        val footerTop = totalRow + 2

        fun border(col: Int, row: Int, top: Boolean = false, bottom: Boolean = false, inner: Boolean = true): Border {
            val frameTop = row == 1 || top
            val frameBottom = row == totalRow || bottom
            return Border(
                left = if (col == 0) Line.MEDIUM else if (inner) Line.THIN else Line.NONE,
                right = if (col == last) Line.MEDIUM else if (inner) Line.THIN else Line.NONE,
                top = if (frameTop) Line.MEDIUM else if (inner) Line.THIN else Line.NONE,
                bottom = if (frameBottom) Line.MEDIUM else if (inner) Line.THIN else Line.NONE,
            )
        }

        // Header block: rows 1-3 (only the frame is ruled; no inner grid, as printed).
        val header = listOf(
            Triple("تاریخ گزارش: " + fa(doc.reportDate), p.companyName, ""),
            Triple("کد راننده: " + fa(p.driverCode), "صورت حساب: ${p.firstName}      ${p.lastName}".trimEnd(), ""),
            Triple("شماره خودرو: " + fa(p.plate), "در   ${com.khodroyar.app.core.jalali.Jalali.monthName(doc.month)}   ماه ${fa(doc.year.toString())}", ""),
        )
        header.forEachIndexed { i, (rightText, centre, _) ->
            val r = i + 1
            val bottom = r == 3
            rows.append("""<row r="$r" ht="${if (r == 1) 24 else 20}" customHeight="1">""")
            for (c in 0..last) {
                val b = Border(
                    left = if (c == 0) Line.MEDIUM else Line.NONE, right = if (c == last) Line.MEDIUM else Line.NONE,
                    top = if (r == 1) Line.MEDIUM else Line.NONE, bottom = if (bottom) Line.MEDIUM else Line.NONE,
                )
                val text = when (c) { 0 -> rightText; 3 -> centre; else -> "" }
                val style = when (c) {
                    in 0..2 -> st.id(Font.NORMAL, Align.RIGHT, b)
                    in 3..8 -> st.id(if (r == 1) Font.TITLE else Font.LARGE, Align.CENTER, b)
                    else -> st.id(Font.NORMAL, Align.LEFT, b)
                }
                rows.append(cellText(c, r, text, style))
            }
            rows.append("</row>")
            merges += "${ref(0, r)}:${ref(2, r)}"
            merges += "${ref(3, r)}:${ref(8, r)}"
            merges += "${ref(9, r)}:${ref(last, r)}"
        }

        // Column titles.
        rows.append("""<row r="$TITLE_ROW" ht="30" customHeight="1">""")
        cols.forEachIndexed { c, col ->
            rows.append(cellText(c, TITLE_ROW, col.lines.joinToString("\n"), st.id(Font.NORMAL, Align.CENTER, border(c, TITLE_ROW, top = true), wrap = true)))
        }
        rows.append("</row>")

        // Body.
        doc.rows.forEachIndexed { i, row ->
            val r = FIRST_DATA_ROW + i
            rows.append("""<row r="$r" ht="17" customHeight="1">""")
            cols.forEachIndexed { c, col ->
                val b = border(c, r)
                when (col) {
                    CompanyColumn.ROW -> rows.append(cellNumber(c, r, row.ordinal.toDouble(), st.id(Font.NORMAL, Align.RIGHT, b)))
                    CompanyColumn.DATE -> rows.append(cellText(c, r, fa(row.date), st.id(Font.NORMAL, Align.CENTER, b)))
                    CompanyColumn.ORIGIN -> rows.append(cellText(c, r, row.origin, st.id(Font.NORMAL, Align.RIGHT, b)))
                    CompanyColumn.DESTINATION -> rows.append(cellText(c, r, row.destination, st.id(Font.SMALL, Align.RIGHT, b)))
                    CompanyColumn.SERIAL -> rows.append(cellText(c, r, fa(row.serial), st.id(Font.NORMAL, Align.CENTER, b)))
                    CompanyColumn.REQUEST -> rows.append(cellText(c, r, fa(row.request), st.id(Font.NORMAL, Align.CENTER, b)))
                    else -> {
                        val v = row.number(col)
                        val align = if (col == CompanyColumn.KM) Align.CENTER else Align.RIGHT
                        rows.append(if (v == null) cellText(c, r, "", st.id(Font.NORMAL, align, b)) else cellNumber(c, r, v, st.id(Font.NORMAL, align, b)))
                    }
                }
            }
            rows.append("</row>")
        }

        // «جمـع» row: label over ردیف … مقصد, SUM formulas under the numeric columns.
        rows.append("""<row r="$totalRow" ht="22" customHeight="1">""")
        cols.forEachIndexed { c, col ->
            val b = border(c, totalRow)
            when {
                c == 0 -> rows.append(cellText(c, totalRow, "جمـــع", st.id(Font.LARGE, Align.CENTER, b)))
                col in CompanyColumn.TOTAL_LABEL_SPAN -> rows.append(cellText(c, totalRow, "", st.id(Font.LARGE, Align.CENTER, b)))
                col in CompanyColumn.SUMMED -> {
                    val formula = if (doc.rows.isEmpty()) "0" else "SUM(${ref(c, FIRST_DATA_ROW)}:${ref(c, totalRow - 1)})"
                    val align = if (col == CompanyColumn.KM) Align.CENTER else Align.RIGHT
                    rows.append("""<c r="${ref(c, totalRow)}" s="${st.id(Font.NORMAL, align, b)}"><f>${esc(formula)}</f><v>${num(doc.total(col))}</v></c>""")
                }
                else -> rows.append(cellText(c, totalRow, "", st.id(Font.NORMAL, Align.CENTER, b)))
            }
        }
        rows.append("</row>")
        merges += "${ref(0, totalRow)}:${ref(CompanyColumn.DESTINATION.ordinal, totalRow)}"

        // Payroll lines under the frame: five slots per line, each slot one merged cell «برچسب: مبلغ».
        val slots = listOf(0..1, 2..3, 4..6, 7..8, 9..last)
        val sheet = doc.payroll
        PayrollField.GRID.forEachIndexed { line, fields ->
            val r = footerTop + line
            rows.append("""<row r="$r" ht="20" customHeight="1">""")
            fields.forEachIndexed { i, f ->
                val span = slots[i]
                val amount = f?.let { sheet?.amount(it) }
                val bold = f?.kind == PayrollField.Kind.COMPUTED
                span.forEach { c ->
                    if (c != span.first || f == null) rows.append(cellText(c, r, "", st.id(Font.NORMAL, Align.RIGHT, Border.NONE)))
                    else if (amount == null) rows.append(cellText(c, r, "${f.label}:", st.id(if (bold) Font.BOLD else Font.NORMAL, Align.RIGHT, Border.NONE)))
                    else rows.append(cellNumber(c, r, amount.toDouble(), st.id(if (bold) Font.BOLD else Font.NORMAL, Align.RIGHT, Border.NONE, format = "\"${f.label}: \"#,##0")))
                }
                if (span.first != span.last) merges += "${ref(span.first, r)}:${ref(span.last, r)}"
            }
            rows.append("</row>")
        }

        val lastRow = footerTop + PayrollField.GRID.size - 1
        return buildString {
            append(XML_HEAD)
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
            append("""<sheetPr><pageSetUpPr fitToPage="1"/></sheetPr>""")
            append("""<dimension ref="A1:${ref(last, lastRow)}"/>""")
            append("""<sheetViews><sheetView workbookViewId="0" rightToLeft="1" showGridLines="0" view="pageLayout" zoomScale="100"/></sheetViews>""")
            append("""<sheetFormatPr defaultRowHeight="17"/>""")
            append("<cols>")
            cols.forEachIndexed { i, c -> append("""<col min="${i + 1}" max="${i + 1}" width="${width(c)}" customWidth="1"/>""") }
            append("</cols>")
            append("<sheetData>").append(rows).append("</sheetData>")
            append("""<mergeCells count="${merges.size}">""")
            merges.forEach { append("""<mergeCell ref="$it"/>""") }
            append("</mergeCells>")
            append("""<printOptions horizontalCentered="1"/>""")
            append("""<pageMargins left="0.3" right="0.3" top="0.45" bottom="0.4" header="0.2" footer="0.2"/>""")
            append("""<pageSetup paperSize="9" orientation="portrait" fitToWidth="1" fitToHeight="0"/>""")
            append("""<headerFooter><oddHeader>${esc("&Lصفحه: &P از &N")}</oddHeader></headerFooter>""")
            append("</worksheet>")
        }
    }

    /* ------------------------------------------------------------------------------------------------ sheet 2 */

    /** Source of every column (owner's round 8.0 mapping) and the notes of rows that are not plain copies. */
    val COLUMN_SOURCES: List<Pair<CompanyColumn, String>> = listOf(
        CompanyColumn.ROW to "شمارهٔ ردیف به ترتیب تاریخ",
        CompanyColumn.DATE to "تاریخ سرویس (شمسی)",
        CompanyColumn.ORIGIN to "مبدأ سرویس",
        CompanyColumn.DESTINATION to "مقصد سرویس",
        CompanyColumn.KM to "کیلومتر سرویس",
        CompanyColumn.HOURS to "ساعت کارکرد سرویس",
        CompanyColumn.HIGHWAY to "تعداد عوارضی × نرخ عوارضی همان سال (تنظیمات › نرخ‌ها)",
        CompanyColumn.HOTEL to "در برنامه فیلد ندارد؛ «هتل: مبلغ» در توضیحات سرویس (ثبت از گزارش‌خوان) وگرنه ۰",
        CompanyColumn.FOOD to "هزینه غذا (مأموریت)",
        CompanyColumn.TOLL to "عوارضی مأموریت",
        CompanyColumn.SERIAL to "در برنامه فیلد ندارد؛ خالی می‌ماند",
        CompanyColumn.REQUEST to "شماره درخواست سرویس (ستون افزوده به درخواست شما)",
    )

    private fun notesSheet(doc: CompanyFormDocument, st: Styles): String {
        val rows = StringBuilder()
        var r = 1
        val head = st.id(Font.BOLD, Align.RIGHT, Border.ALL_THIN)
        val cell = st.id(Font.NORMAL, Align.RIGHT, Border.ALL_THIN, wrap = true)
        fun line(a: String, b: String, style: Int = cell) {
            rows.append("""<row r="$r">""").append(cellText(0, r, a, style)).append(cellText(1, r, b, style)).append("</row>"); r++
        }
        line("ستون فرم", "منبع در خودرویار", head)
        COLUMN_SOURCES.forEach { (c, s) -> line(c.title, s) }
        r++
        line("بازه", CompanyText.fa("${doc.from} تا ${doc.to}"), head)
        line("منبع ردیف‌ها", doc.source)
        if (doc.excluded > 0) line("کنار گذاشته", CompanyText.fa("${doc.excluded} رکورد مرخصی / حقوق ثابت (سفر نیستند)"))
        if (doc.unpricedTolls > 0) line("عوارضی بدون نرخ", CompanyText.fa("${doc.unpricedTolls} سرویس؛ نرخ عوارضی سالشان ثبت نشده و خانه خالی است"))
        val noted = doc.rows.filter { it.notes.isNotEmpty() }
        if (noted.isNotEmpty()) {
            r++
            line("ردیف", "توضیح", head)
            noted.forEach { line(CompanyText.fa(it.ordinal.toString()), CompanyText.fa(it.notes.joinToString(" · "))) }
        }
        doc.payroll?.entries?.takeIf { it.isNotEmpty() }?.let { entries ->
            r++
            line("سطر حقوق", "منبع", head)
            PayrollField.entries.forEach { f -> entries[f]?.let { e -> line(f.label, e.source.label + if (e.detail.isNotBlank()) " — ${e.detail}" else "") } }
        }
        return buildString {
            append(XML_HEAD)
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            append("""<sheetViews><sheetView workbookViewId="0" rightToLeft="1"/></sheetViews>""")
            append("""<cols><col min="1" max="1" width="22" customWidth="1"/><col min="2" max="2" width="80" customWidth="1"/></cols>""")
            append("<sheetData>").append(rows).append("</sheetData>")
            append("</worksheet>")
        }
    }

    /* ------------------------------------------------------------------------------------------------ parts */

    private fun workbook(doc: CompanyFormDocument): String =
        XML_HEAD + """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""" +
            """<workbookPr/><sheets><sheet name="${esc(SHEET_NAME)}" sheetId="1" r:id="rId1"/><sheet name="${esc(NOTES_SHEET)}" sheetId="2" r:id="rId2"/></sheets>""" +
            """<definedNames><definedName name="_xlnm.Print_Titles" localSheetId="0">'${esc(SHEET_NAME)}'!${'$'}1:${'$'}$TITLE_ROW</definedName></definedNames>""" +
            "</workbook>"

    private fun contentTypes(): String =
        XML_HEAD + """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
            """<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""" +
            """<Default Extension="xml" ContentType="application/xml"/>""" +
            """<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""" +
            """<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
            """<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" +
            """<Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" +
            """<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>""" +
            "</Types>"

    private const val XML_HEAD = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>"""
    private const val ROOT_RELS = XML_HEAD + """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
        """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""" +
        """<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>""" +
        "</Relationships>"
    private const val WORKBOOK_RELS = XML_HEAD + """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
        """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>""" +
        """<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>""" +
        """<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""" +
        "</Relationships>"
    private const val APP_XML = XML_HEAD + """<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"><Application>KhodroYar</Application></Properties>"""

    private fun ZipOutputStream.put(name: String, body: String) {
        putNextEntry(ZipEntry(name)); write(body.toByteArray(Charsets.UTF_8)); closeEntry()
    }

    private fun cellText(c: Int, r: Int, text: String, style: Int): String =
        if (text.isEmpty()) """<c r="${ref(c, r)}" s="$style"/>"""
        else """<c r="${ref(c, r)}" s="$style" t="inlineStr"><is><t xml:space="preserve">${esc(text)}</t></is></c>"""

    private fun cellNumber(c: Int, r: Int, v: Double, style: Int): String = """<c r="${ref(c, r)}" s="$style"><v>${num(v)}</v></c>"""

    private fun num(v: Double): String = CompanyText.plain(v)

    fun ref(col: Int, row: Int): String = com.khodroyar.app.export.XlsxWriter.ref(col, row)
    private fun esc(s: String) = com.khodroyar.app.export.XlsxWriter.esc(s)

    /* ------------------------------------------------------------------------------------------------ styles */

    enum class Font(val xml: String) {
        NORMAL("""<font><sz val="10"/><name val="Tahoma"/><family val="2"/></font>"""),
        SMALL("""<font><sz val="8"/><name val="Tahoma"/><family val="2"/></font>"""),
        LARGE("""<font><sz val="11"/><name val="Tahoma"/><family val="2"/></font>"""),
        BOLD("""<font><b/><sz val="10"/><name val="Tahoma"/><family val="2"/></font>"""),
        TITLE("""<font><b/><sz val="13"/><name val="Tahoma"/><family val="2"/></font>"""),
    }
    enum class Align(val xml: String) { RIGHT("right"), CENTER("center"), LEFT("left") }
    enum class Line(val xml: String?) { NONE(null), THIN("thin"), MEDIUM("medium") }
    data class Border(val left: Line, val right: Line, val top: Line, val bottom: Line) {
        companion object {
            val NONE = Border(Line.NONE, Line.NONE, Line.NONE, Line.NONE)
            val ALL_THIN = Border(Line.THIN, Line.THIN, Line.THIN, Line.THIN)
        }
        fun xml(): String = buildString {
            append("<border>")
            listOf("left" to left, "right" to right, "top" to top, "bottom" to bottom).forEach { (n, l) ->
                if (l.xml == null) append("<$n/>") else append("""<$n style="${l.xml}"><color rgb="FF000000"/></$n>""")
            }
            append("<diagonal/></border>")
        }
    }

    /** Registers each distinct (font, alignment, border, number format) once and hands out its cellXfs index. */
    class Styles {
        private data class Key(val font: Font, val align: Align, val border: Border, val wrap: Boolean, val format: String?)
        private val keys = mutableListOf<Key>()
        private val borders = mutableListOf(Border.NONE)
        private val formats = mutableListOf<String>()

        fun id(font: Font, align: Align, border: Border, wrap: Boolean = false, format: String? = null): Int {
            val k = Key(font, align, border, wrap, format)
            val at = keys.indexOf(k)
            if (at >= 0) return at + 1
            if (border !in borders) borders += border
            if (format != null && format !in formats) formats += format
            keys += k
            return keys.size
        }

        fun xml(): String = buildString {
            append(XML_HEAD)
            append("""<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            if (formats.isNotEmpty()) {
                append("""<numFmts count="${formats.size}">""")
                formats.forEachIndexed { i, f -> append("""<numFmt numFmtId="${164 + i}" formatCode="${esc(f)}"/>""") }
                append("</numFmts>")
            }
            append("""<fonts count="${Font.entries.size}">"""); Font.entries.forEach { append(it.xml) }; append("</fonts>")
            append("""<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>""")
            append("""<borders count="${borders.size}">"""); borders.forEach { append(it.xml()) }; append("</borders>")
            append("""<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""")
            append("""<cellXfs count="${keys.size + 1}"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>""")
            keys.forEach { k ->
                val fmt = k.format?.let { 164 + formats.indexOf(it) } ?: 0
                append("""<xf numFmtId="$fmt" fontId="${k.font.ordinal}" fillId="0" borderId="${borders.indexOf(k.border)}" xfId="0" applyFont="1" applyBorder="1" applyAlignment="1"""")
                if (fmt != 0) append(""" applyNumberFormat="1"""")
                append(""" ><alignment horizontal="${k.align.xml}" vertical="center" readingOrder="2"""")
                if (k.wrap) append(""" wrapText="1"""")
                append("/></xf>")
            }
            append("</cellXfs>")
            append("""<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>""")
            append("</styleSheet>")
        }
    }
}
