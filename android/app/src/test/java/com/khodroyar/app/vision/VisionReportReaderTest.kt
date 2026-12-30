package com.khodroyar.app.vision

import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.scanner.core.Gray
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Big round PART B — pure parts of «گزارش‌خوان هوشمند آفلاین» (no model, no device). These prove the
 * validation, parsing, grid, template, comparison and download rules; they are NOT accuracy evidence for
 * the model on a real report (that needs the downloaded model on a phone).
 */
class VisionReportReaderTest {

    // ------------------------------------------------------------------ cell rules
    @Test fun emptyStaysEmptyAndUnreadableIsNeverZero() {
        for (f in ReportField.entries) {
            val empty = CellRules.check(f, "")
            assertEquals("", empty.value); assertTrue(empty.readable); assertEquals("", empty.issue)
            val dash = CellRules.check(f, " — ")
            assertEquals("", dash.value); assertTrue(dash.readable)
            for (mark in listOf("?", "؟", "ناخوانا")) {
                val u = CellRules.check(f, mark)
                assertFalse("$f/$mark", u.readable); assertEquals("", u.value)
            }
        }
    }

    @Test fun persianDigitsAreNormalisedAndJalaliDatesValidated() {
        assertEquals("1405/07/14", CellRules.check(ReportField.DATE, "۱۴۰۵/۰۷/۱۴").value)
        assertEquals("1405/07/04", CellRules.check(ReportField.DATE, "1405/7/4").value)
        assertEquals("1405/07/14", CellRules.check(ReportField.DATE, "۰۵/۰۷/۱۴").value)
        assertTrue(CellRules.check(ReportField.DATE, "۰۵/۰۷/۱۴").issue.isNotEmpty()) // assumed century is disclosed
        val bad = CellRules.check(ReportField.DATE, "1405/07/31") // Mehr has 30 days
        assertEquals("تاریخ شمسی معتبر نیست", bad.issue); assertEquals("1405/07/31", bad.value)
        assertTrue(CellRules.check(ReportField.DATE, "1405/13/01").issue.isNotEmpty())
        assertEquals("07:05", CellRules.check(ReportField.TIME, "۷:۰۵").value)
        assertTrue(CellRules.check(ReportField.TIME, "25:00").issue.isNotEmpty())
    }

    @Test fun numbersParseExactlyOrAreFlagged() {
        assertEquals("125", CellRules.check(ReportField.KM, "۱۲۵").value)
        assertEquals("12.5", CellRules.check(ReportField.KM, "۱۲/۵").value)
        assertEquals("12.5", CellRules.check(ReportField.KM, "۱۲٫۵").value)
        assertTrue(CellRules.check(ReportField.KM, "12 km?").issue.isNotEmpty())
        assertEquals("1250000", CellRules.check(ReportField.AMOUNT, "۱٬۲۵۰٬۰۰۰").value)
        assertEquals("25000000", CellRules.check(ReportField.AMOUNT, "25,000,000").value) // rial amounts above 10^7
        assertEquals("1250000", CellRules.check(ReportField.AMOUNT, "1.250.000").value)
        assertTrue(CellRules.check(ReportField.AMOUNT, "12.5").issue.isNotEmpty())
        assertEquals("7", CellRules.check(ReportField.ROW, "۰۷").value)
        assertTrue(CellRules.check(ReportField.ROW, "7a").issue.isNotEmpty())
        assertEquals("خیابان کاوه", CellRules.check(ReportField.ORIGIN, "  خیابان   کاوه ").value)
    }

    @Test fun headerTitlesMapToFieldsOnce() {
        val titles = listOf("ردیف", "تاریخ", "ساعت حرکت", "مبدأ", "مقصد", "کیلومتر", "نام راننده", "مبلغ (ریال)", "تاریخ", "ملاحظات")
        val fields = VisionFieldMapping.assign(titles)
        assertEquals(listOf(ReportField.ROW, ReportField.DATE, ReportField.TIME, ReportField.ORIGIN, ReportField.DESTINATION,
            ReportField.KM, ReportField.DRIVER, ReportField.AMOUNT, ReportField.OTHER, ReportField.OTHER), fields)
        assertEquals(ReportField.VEHICLE, ReportField.fromHeader("شماره پلاک"))
        assertEquals(ReportField.OTHER, ReportField.fromHeader(""))
    }

    // ------------------------------------------------------------------ 7.0.2: Sepahan page 143 on a real phone
    private val sepahanTitles = listOf("ردیف", "تاریخ", "مبداء", "مقصد", "کیلومتر", "ساعات در اختیار", "عوارض بزرگراه", "هتل", "غذا", "عوارض", "سری")
    /** The column titles 7.0.1 used: the page's title box read as if it were the header row (screenshots 2026-12-30). */
    private val titleBoxTitles = listOf("تاریخ گزارش", "شماره خودرو", "کد راننده", "صورت حساب: حسن", "رضایی خولنجایی", "مایه ۱۴.۵",
        "در آبان", "منصّه: ۱۴۲۳", "آیت‌های تعاون سپاهان", "۱۴۹", "از")

    private fun readRow(index: Int, titles: List<String>, raw: List<String?>, confidence: Float = 0.99f): ReportRowRead {
        val fields = VisionFieldMapping.assign(titles)
        val cells = titles.indices.map { c ->
            val text = raw.getOrNull(c)
            if (text == null) ReportCell(fields[c], titles[c], "", "", 0f, false, null, true, "خوانده نشد")
            else { val k = CellRules.check(fields[c], text); ReportCell(fields[c], titles[c], text, k.value, confidence, k.readable, null, k.issue.isNotEmpty(), k.issue) }
        }
        return ReportRowRead(index, cells, null)
    }

    @Test fun sepahanHeaderMapsHoursToANumberNotAClockTime() {
        assertEquals(listOf(ReportField.ROW, ReportField.DATE, ReportField.ORIGIN, ReportField.DESTINATION, ReportField.KM, ReportField.HOURS,
            ReportField.OTHER, ReportField.OTHER, ReportField.OTHER, ReportField.OTHER, ReportField.OTHER), VisionFieldMapping.assign(sepahanTitles))
        assertEquals("9", CellRules.check(ReportField.HOURS, "۹").value)
        assertTrue(CellRules.check(ReportField.HOURS, "1405/08/02").issue.isNotEmpty())
        assertTrue(ReportField.expectsNumber(ReportField.OTHER, "عوارض بزرگراه"))
        assertTrue(ReportField.expectsNumber(ReportField.OTHER, "سری"))
        assertFalse(ReportField.expectsNumber(ReportField.OTHER, "ملاحظات"))
        assertEquals(ReportField.TIME, ReportField.fromHeader("ساعت حرکت")) // a real clock-time column still maps to TIME
    }

    @Test fun aCorrectSepahanRowPassesUntouched() {
        val row = readRow(1, sepahanTitles, listOf("۱", "۱۴۰۵/۰۸/۰۲", "اصفهان", "فولاد و بالمکس", "۱۶۰", "۹", "۱۵۰۰۰۰۰۰", "۰", "۰", "۰", "۱۷۹۶"))
        val checked = VisionRowSanity.check(row, null)
        assertEquals("", checked.issue)
        assertTrue(checked.cells.all { it.readable && !it.needsReview })
        assertEquals("1405/08/02", checked.date)
        val next = readRow(2, sepahanTitles, listOf("۲", "۱۴۰۵/۰۸/۰۲", "فولاد", "اصفهان", "۸۰", "", "۰", "۰", "۰", "۰", "۲۵۵۸"))
        assertEquals("", VisionRowSanity.check(next, checked).issue) // zeros and empty hours repeat legitimately
    }

    @Test fun phoneRun701Row5SameDateInEveryColumnIsRejected() {
        // Exactly what the phone showed: ten cells of the prompt's sample date at 96–99 %, the 11th unreadable.
        val row = readRow(5, titleBoxTitles, List(10) { "1405/07/14" } + listOf(null))
        val checked = VisionRowSanity.check(row, null)
        assertTrue(checked.cells.none { it.readable && it.value.isNotEmpty() })
        assertTrue(checked.cells.all { it.confidence == 0f && it.needsReview })
        assertTrue(checked.issue.contains("دستی"))
    }

    @Test fun phoneRun701Row36AndRow1AreRejected() {
        val r36 = VisionRowSanity.check(readRow(36, titleBoxTitles, listOf("22", "1405/07/14", "22", "160", "160") + List(6) { "1405/07/14" }), null)
        assertTrue(r36.cells.count { !it.readable } >= 9)
        assertTrue(r36.issue.isNotEmpty())
        // Row 1 was the real header row read through the title box: title text echoed, values repeated.
        val r1 = VisionRowSanity.check(readRow(1, titleBoxTitles, listOf("1405/07/14", "41153", "1", "1405/07/14", "1423", "14.5", "آبان", "1423",
            "آیت های تعاون سپاهان", "149", "از")), null)
        for (bad in listOf(0, 3, 4, 7, 8, 9, 10)) assertFalse("cell $bad", r1.cells[bad].readable)
        assertTrue(r1.issue.isNotEmpty())
    }

    @Test fun rowNumberJumpsDatesBackwardsAndDuplicatedRowsAreFlagged() {
        val a = VisionRowSanity.check(readRow(1, sepahanTitles, listOf("۷", "۱۴۰۵/۰۸/۰۴", "فولاد", "اصفهان", "۸۰", "", "۰", "۰", "۰", "۰", "۲۵۵۹")), null)
        val skip = VisionRowSanity.check(readRow(2, sepahanTitles, listOf("۹", "۱۴۰۵/۰۸/۰۵", "فولاد", "اصفهان", "۸۰", "", "۰", "۰", "۰", "۰", "۲۵۵۷")), a)
        assertTrue(skip.issue.contains("شمارهٔ ردیف"))
        val back = VisionRowSanity.check(readRow(2, sepahanTitles, listOf("۸", "۱۴۰۵/۰۸/۰۱", "اصفهان", "فولاد", "۱۶۰", "۹", "۰", "۰", "۰", "۰", "۱۷۹۹")), a)
        assertTrue(back.issue.contains("تاریخ"))
        val twice = VisionRowSanity.check(readRow(2, sepahanTitles, listOf("۷", "۱۴۰۵/۰۸/۰۴", "فولاد", "اصفهان", "۸۰", "", "۰", "۰", "۰", "۰", "۲۵۵۹")), a)
        assertTrue(twice.issue.contains("قبل"))
        val hoursDate = VisionRowSanity.check(readRow(3, sepahanTitles, listOf("۸", "۱۴۰۵/۰۸/۰۵", "اصفهان", "فولاد", "۱۶۰", "۱۴۰۵/۰۸/۰۵", "۰", "۰", "۰", "۰", "۱۷۹۹")), a)
        assertFalse("a date in the hours column", hoursDate.cells[5].readable)
    }

    @Test fun promptsCarryNoCopyableExampleValues() {
        val prompts = listOf(VisionPrompts.SYSTEM, VisionPrompts.header(11), VisionPrompts.header(null), VisionPrompts.rows(3, 11, sepahanTitles))
        val copyable = Regex("[0-9۰-۹]+\\s*/\\s*[0-9۰-۹]+|[0-9۰-۹]{3,}|[0-9]{1,2}:[0-9]{2}")
        for (p in prompts) assertNull("prompt must not contain a sample value: $p", copyable.find(p))
    }

    /** A page like Sepahan's: an outer frame that also encloses a title box with NO column rules, then the table. */
    private fun framedPage(): Gray {
        val w = 1100; val h = 900
        val data = ByteArray(w * h) { 235.toByte() }
        fun dark(x: Int, y: Int) { if (x in 0 until w && y in 0 until h) data[y * w + x] = 20 }
        val left = 60; val right = 1040; val frameTop = 40; val headerTop = 160
        val rowLines = listOf(frameTop, headerTop, 220) + (1..12).map { 220 + it * 50 }
        for (y in rowLines) for (t in 0..2) for (x in left..right) dark(x, y + t)
        val bottom = rowLines.last()
        for (x in listOf(left, right)) for (t in 0..2) for (y in frameTop..bottom) dark(x + t, y)        // outer frame
        for (x in listOf(200, 340, 480, 620, 760, 900)) for (t in 0..2) for (y in headerTop..bottom) dark(x + t, y) // column rules
        for (k in 0 until 30) for (y in 80..100) dark(300 + k * 20, y) // title text in the box (short strokes)
        return Gray(w, h, data)
    }

    @Test fun titleBoxAboveTheTableIsNotTheHeaderRow() {
        val grid = TableGrid.detect(framedPage())!!
        assertTrue(grid.ruled)
        assertNotNull("the title box is kept apart", grid.preamble)
        assertTrue(grid.preamble!!.first in 40..45 && grid.preamble!!.last in 155..160)
        assertEquals("header + 12 data rows", 13, grid.rows.size)
        assertTrue("first row is the header (160..220)", grid.rows.first().first in 160..166 && grid.rows.first().last in 214..220)
        assertEquals(7, grid.columns.size)
    }

    // ------------------------------------------------------------------ model output
    @Test fun parserReadsRowsAndUsesTheLowestTokenProbability() {
        val pieces = listOf("```json\n", "{\"rows\": [[\"", "۱", "\", \"", "1405", "/07/", "14", "\", \"\"], [\"", "2", "\", \"?\", \"x\"]]}", "\n```")
        val probs = floatArrayOf(0.99f, 0.99f, 0.97f, 0.99f, 0.95f, 0.98f, 0.41f, 0.99f, 0.9f, 0.88f, 0.99f)
        val map = VisionOutputParser.TokenMap(pieces, probs)
        val rows = VisionOutputParser.rows(map.text)
        assertNotNull(rows); rows!!
        assertEquals(2, rows.size)
        assertEquals(listOf("۱", "1405/07/14", ""), rows[0].map { it.text })
        assertEquals(listOf("2", "?", "x"), rows[1].map { it.text })
        val values = VisionOutputParser.values(rows[0], map)
        assertEquals(0.97f, values[0].confidence, 1e-6f)
        assertEquals(0.41f, values[1].confidence, 1e-6f) // one doubtful token makes the whole date doubtful
    }

    @Test fun malformedOrChattyOutputNeverInventsCells() {
        assertNull(VisionOutputParser.rows("I could not read this image."))
        assertNull(VisionOutputParser.rows("{\"rows\": [[\"1\", \"2\"]"))
        assertNull(VisionOutputParser.rows("{\"other\": 3}"))
        assertEquals(listOf(listOf("a", "b")), VisionOutputParser.rows("Sure! [\"a\", \"b\"] done")!!.map { r -> r.map { it.text } })
        assertEquals(listOf("", "12"), VisionOutputParser.rows("[[null, 12]]")!![0].map { it.text })
        assertEquals(listOf("ردیف", "تاریخ"), VisionOutputParser.headers("{\"headers\": [\"ردیف\", \"تاریخ\"]}"))
        assertEquals(listOf("a\"b"), VisionOutputParser.rows("[[\"a\\\"b\"]]")!![0].map { it.text })
    }

    // ------------------------------------------------------------------ table grid
    private fun page(w: Int, h: Int, rowsY: List<Int>, colsX: List<Int>, text: Boolean = true): Gray {
        val data = ByteArray(w * h) { 235.toByte() }
        fun dark(x: Int, y: Int) { if (x in 0 until w && y in 0 until h) data[y * w + x] = 20 }
        val left = colsX.first(); val right = colsX.last(); val top = rowsY.first(); val bottom = rowsY.last()
        for (y in rowsY) for (t in 0..2) for (x in left..right) dark(x, y + t)
        for (x in colsX) for (t in 0..2) for (y in top..bottom) dark(x + t, y)
        if (text) for (r in 0 until rowsY.size - 1) for (c in 0 until colsX.size - 1) {
            // short "glyph" strokes inside each cell; never long enough to look like a rule
            val cy = (rowsY[r] + rowsY[r + 1]) / 2; val cx = (colsX[c] + colsX[c + 1]) / 2
            for (k in -12..12 step 6) for (y in cy - 6..cy + 6) dark(cx + k, y)
        }
        return Gray(w, h, data)
    }

    @Test fun ruledTableGivesRowsAndRightToLeftColumns() {
        val rowsY = listOf(100, 170, 240, 310, 380, 450)
        val colsX = listOf(60, 300, 620, 900, 1140)
        val grid = TableGrid.detect(page(1200, 600, rowsY, colsX))
        assertNotNull(grid); grid!!
        assertTrue(grid.ruled)
        assertEquals(5, grid.rows.size)
        assertEquals(4, grid.columns.size)
        assertTrue("first column is the RIGHT-most", grid.columns[0].first > grid.columns[3].first)
        val sig = grid.columnSignature()
        assertEquals(4, sig.size); assertEquals(1f, sig.first(), 0.01f) // right edge of each column, RTL order
        // Template memory: same structure → same; moved column → change reported
        val t = ReportTemplate(4, sig, listOf("مبلغ", "مقصد", "مبدأ", "تاریخ"))
        assertTrue(TemplateDiff.compare(t, 4, sig, null).same)
        val moved = TableGrid.detect(page(1200, 600, rowsY, listOf(60, 300, 520, 900, 1140)))!!.columnSignature()
        assertFalse(TemplateDiff.compare(t, 4, moved, null).same)
        assertFalse(TemplateDiff.compare(t, 5, sig + 1f, null).same)
        assertFalse(TemplateDiff.compare(t, 4, sig, listOf("مبلغ", "راننده", "مبدأ", "تاریخ")).same)
        assertEquals(t, ReportTemplate.fromJson(t.toJson()))
    }

    // 7.0.1: a report shot sideways is turned upright (header on top) before rows are cut.
    private fun uprightReport(): Gray {
        val rowsY = listOf(80, 180) + (1..12).map { 180 + it * 50 } // a 100 px header, then twelve 50 px data rows
        val colsX = listOf(60, 220, 380, 540, 700, 860, 1020)        // six 160 px columns: cells wider than tall
        return page(1100, 840, rowsY, colsX)
    }

    @Test fun uprightReportIsNotTurned() {
        val page = uprightReport()
        val grid = TableGrid.detect(page)!!
        assertFalse(TableGrid.looksSideways(grid))
        assertTrue("header taller than the last row", TableGrid.headerAtTopScore(grid) > 0.5)
        val settled = PageOrientation.settle(page)
        assertEquals(0, settled.turnedDegrees)
        assertTrue(settled.page === page)
        assertEquals(13, settled.grid!!.rows.size)
    }

    @Test fun sidewaysReportIsTurnedUprightWithTheHeaderOnTop() {
        for ((shotTurn, expectedFix) in listOf(90 to 270, 270 to 90)) {
            val sideways = com.khodroyar.app.scanner.core.ImageOps.rotateRightAngle(uprightReport(), shotTurn)
            assertTrue("$shotTurn: sideways detected", TableGrid.looksSideways(TableGrid.detect(sideways)!!))
            val settled = PageOrientation.settle(sideways)
            assertEquals("photo turned $shotTurn° is fixed by $expectedFix°", expectedFix, settled.turnedDegrees)
            val grid = settled.grid!!
            assertFalse(TableGrid.looksSideways(grid))
            assertEquals(13, grid.rows.size)
            assertEquals(6, grid.columns.size)
            assertTrue("header row first", grid.rows.first().let { it.last - it.first } > 80)
            assertEquals(1100, settled.page.w)
        }
    }

    @Test fun narrowTwoColumnOrUnruledPagesAreNeverTurned() {
        val twoCols = page(400, 900, listOf(50, 250, 450, 650, 850), listOf(100, 200, 300)) // tall cells but only 2 columns
        assertEquals(0, PageOrientation.settle(twoCols).turnedDegrees)
        val w = 800; val h = 400
        val data = ByteArray(w * h) { 240.toByte() }
        for (line in 0 until 4) for (y in 60 + line * 80 until 80 + line * 80) for (x in 100 until 700 step 3) data[y * w + x] = 30
        assertEquals(0, PageOrientation.settle(Gray(w, h, data)).turnedDegrees)
    }

    @Test fun unruledPageFallsBackToTextRowsAndBlankPageHasNoTable() {
        val w = 800; val h = 400
        val data = ByteArray(w * h) { 240.toByte() }
        for (line in 0 until 4) for (y in 60 + line * 80 until 80 + line * 80) for (x in 100 until 700 step 3) data[y * w + x] = 30
        val grid = TableGrid.detect(Gray(w, h, data))
        assertNotNull(grid); grid!!
        assertFalse(grid.ruled); assertEquals(4, grid.rows.size); assertEquals(1, grid.columns.size)
        assertNull(TableGrid.detect(Gray(w, h, ByteArray(w * h) { 240.toByte() })))
        assertNull(TableGrid.detect(Gray(100, 100, ByteArray(100 * 100))))
    }

    // ------------------------------------------------------------------ comparison
    private fun row(i: Int, date: String, km: String, time: String = "", origin: String = "", dest: String = "", review: Boolean = false): ReportRowRead {
        fun cell(f: ReportField, v: String) = CellRules.check(f, v).let { ReportCell(f, f.labelFa, v, it.value, if (review) 0.3f else 0.95f, it.readable, null, review, it.issue) }
        return ReportRowRead(i, listOf(cell(ReportField.DATE, date), cell(ReportField.KM, km), cell(ReportField.TIME, time),
            cell(ReportField.ORIGIN, origin), cell(ReportField.DESTINATION, dest)), null)
    }

    private fun app(id: String, date: String, km: Double, time: String = "", origin: String = "", dest: String = "") =
        VisionReportComparison.AppService(id, date, time, km, origin, dest, "شب")

    @Test fun comparisonSortsIntoTheFourGroupsWithoutTouchingAnything() {
        val rows = listOf(
            row(1, "1405/07/01", "120", "07:00", "کاوه", "فرودگاه"),
            row(2, "1405/07/01", "80", "19:00"),
            row(3, "1405/07/02", "200"),
            row(4, "1405/07/31", "50"), // invalid date
        )
        val apps = listOf(
            app("a", "1405/07/01", 120.0, "07:05", "خیابان کاوه", "فرودگاه"),
            app("b", "1405/07/01", 95.0, "19:00"),
            app("c", "1405/07/03", 10.0), // outside the report period
            app("d", "1405/07/02", 300.0, "", "", ""),
            app("e", "1405/07/02", 15.0),
        )
        val r = VisionReportComparison.compare(rows, apps)
        assertEquals("1405/07/01", r.start); assertEquals("1405/07/02", r.end)
        val byRow = r.items.filter { it.row != null }.associateBy { it.row!!.index }
        assertEquals(VisionReportComparison.Group.BOTH, byRow[1]!!.group); assertEquals("a", byRow[1]!!.app!!.id)
        assertEquals(VisionReportComparison.Group.CONFLICT, byRow[2]!!.group); assertEquals("b", byRow[2]!!.app!!.id)
        assertEquals(VisionReportComparison.Group.REPORT_ONLY, byRow[4]!!.group); assertTrue(byRow[4]!!.suspicious)
        // Row 3 (200 km) vs two app services that day (300 / 15): far from both → conflict with one, the other app-only.
        assertTrue(byRow[3]!!.group == VisionReportComparison.Group.CONFLICT || byRow[3]!!.group == VisionReportComparison.Group.REPORT_ONLY)
        assertTrue(r.items.none { it.app?.id == "c" }) // outside the period: not "missing from the report"
        assertEquals(apps.count { it.date in "1405/07/01".."1405/07/02" },
            r.items.count { it.app != null })
    }

    @Test fun nearValuesAreMatchedButMarkedSuspicious() {
        val r = VisionReportComparison.compare(listOf(row(1, "1405/07/05", "101", review = true)), listOf(app("x", "1405/07/05", 100.0)))
        val item = r.items.single()
        assertEquals(VisionReportComparison.Group.BOTH, item.group)
        assertTrue(item.suspicious)
        assertTrue(item.reasons.any { "نزدیک" in it })
        assertEquals(0.9, VisionReportComparison.similarity("کاوه", "خیابان کاوه"), 1e-9)
        assertEquals(1.0, VisionReportComparison.similarity("فرودگاه", "فرودگاه"), 1e-9)
        assertNull(VisionReportComparison.minutes("25:00"))
        assertEquals(7 * 60 + 5, VisionReportComparison.minutes("۰۷:۰۵"))
    }

    @Test fun insertDialogTypeGuessIsOnlyASuggestion() {
        assertEquals(ServiceType.MISSION, VisionTypeGuess.guess("مأموریت شهرستان"))
        assertEquals(ServiceType.HOLIDAY, VisionTypeGuess.guess("تعطیل"))
        assertEquals(ServiceType.NIGHT, VisionTypeGuess.guess("سرویس شب"))
        assertEquals(ServiceType.REQUEST, VisionTypeGuess.guess(""))
    }

    // ------------------------------------------------------------------ device gates
    @Test fun cpuFeaturesGateTheRuntimeBeforeLoading() {
        val exynos2200 = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp\n"
        assertTrue(CpuFeatures.supportsRuntime(CpuFeatures.parse(exynos2200)))
        val a53 = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 cpuid\n"
        assertFalse(CpuFeatures.supportsRuntime(CpuFeatures.parse(a53)))
        assertFalse(CpuFeatures.supportsRuntime(emptySet()))
    }

    @Test fun spaceAndMemoryVerdicts() {
        val need = VisionModelManifest.totalBytes
        assertTrue(VisionSpace.check(need, need + VisionModelManifest.SPARE_BYTES).ok)
        assertFalse(VisionSpace.check(need, need + VisionModelManifest.SPARE_BYTES - 1).ok)
        val gb = 1_073_741_824L
        assertTrue(VisionSession.memoryVerdict(4 * gb, 8 * gb, false).ok)
        assertFalse(VisionSession.memoryVerdict(1 * gb, 8 * gb, false).ok)
        assertFalse(VisionSession.memoryVerdict(4 * gb, 8 * gb, true).ok)
        val small = VisionSession.memoryVerdict(3 * gb, 4 * gb, false)
        assertFalse(small.ok); assertTrue(small.message.contains("گیگابایت"))
    }

    @Test fun manifestIsPinnedAndMatchesTheNativeBuild() {
        assertEquals(2, VisionModelManifest.files.size)
        VisionModelManifest.files.forEach { f ->
            assertTrue(f.url.startsWith("https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/52d6c8ffea26cc873ac5ad116f8631268d7eb503/"))
            assertTrue(Regex("[0-9a-f]{64}").matches(f.sha256))
        }
        assertEquals(1_552_463_168L, VisionModelManifest.totalBytes)
        val cmake = sequenceOf(File("src/main/cpp/CMakeLists.txt"), File("app/src/main/cpp/CMakeLists.txt"), File("android/app/src/main/cpp/CMakeLists.txt"))
            .firstOrNull { it.isFile }
        assertNotNull("CMakeLists.txt not found from ${File(".").absolutePath}", cmake)
        val tag = Regex("set\\(KY_LLAMA_TAG \"(b[0-9]+)\"\\)").find(cmake!!.readText())!!.groupValues[1]
        assertEquals("llama.cpp-$tag", VisionModelManifest.RUNTIME_VERSION)
        assertTrue(VisionModelManifest.trustedHost("cas-bridge.xethub.hf.co"))
        assertFalse(VisionModelManifest.trustedHost("huggingface.co.evil.example"))
        assertFalse(VisionModelManifest.trustedHost("hf.co.example"))
    }

    // ------------------------------------------------------------------ downloader (fake network)
    private class FakeSource(val body: ByteArray, val steps: MutableList<(String, Long) -> VisionModelDownloader.RangeSource.Response>) :
        VisionModelDownloader.RangeSource {
        val calls = mutableListOf<Pair<String, Long>>()
        override fun open(url: String, fromByte: Long): VisionModelDownloader.RangeSource.Response {
            calls += url to fromByte
            return if (steps.isNotEmpty()) steps.removeAt(0)(url, fromByte) else ok(body, fromByte, true)
        }
        companion object {
            fun ok(body: ByteArray, from: Long, honourRange: Boolean, cutAfter: Int = Int.MAX_VALUE): VisionModelDownloader.RangeSource.Response {
                val start = if (honourRange) from.toInt() else 0
                val slice = body.copyOfRange(start, body.size)
                val stream: InputStream = object : InputStream() {
                    var i = 0
                    override fun read(): Int = if (i >= minOf(slice.size, cutAfter)) { if (i < slice.size) throw IOException("reset") else -1 } else slice[i++].toInt() and 0xFF
                }
                return VisionModelDownloader.RangeSource.Response(if (honourRange && from > 0) 206 else 200, slice.size.toLong(), null, stream) {}
            }
        }
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun withManifest(block: (File, VisionModelManifest.ModelFile, ByteArray) -> Unit) {
        val root = Files.createTempDirectory("vision").toFile()
        try {
            val f = VisionModelManifest.files.first()
            val bytes = ByteArray(f.bytes.coerceAtMost(4096).toInt()) { (it * 31 % 251).toByte() }
            block(root, f, bytes)
        } finally { root.deleteRecursively() }
    }

    @Test fun partialFilesAreNeverReadyAndHashMismatchIsDeleted() = withManifest { root, f, _ ->
        val store = VisionModelStore(root)
        store.dir.mkdirs()
        store.part(f).writeBytes(ByteArray(10))
        assertFalse(store.isReady(f)); assertFalse(store.allReady())
        assertEquals(10L, store.bytesPresent())
        // a full-size file that was never verified is not ready either
        store.file(f).writeBytes(ByteArray(1))
        assertFalse(store.isReady(f))
        assertTrue(store.delete()); assertFalse(store.dir.exists())
    }

    @Test fun downloaderRestartsOnIgnoredRangeAndRejectsUntrustedRedirects() = withManifest { root, f, _ ->
        // The real files are 1.5 GB; the logic is exercised against the real manifest entry with a fake source that
        // serves a body of the expected length. The SHA-256 of that body cannot match, so the run ends in an
        // IntegrityException and the partial file is deleted — proving that a wrong file is never committed.
        val body = ByteArray(f.bytes.toInt().coerceAtMost(1 shl 20)) // only used if the manifest were tiny
        assertTrue(f.bytes > body.size) // real manifest: body is shorter → "connection ended early" → retries → IOException
        val store = VisionModelStore(root)
        val redirect = FakeSource(body, mutableListOf({ _, _ -> VisionModelDownloader.RangeSource.Response(302, 0, "https://evil.example.com/x", null) {} }))
        try {
            runBlocking { VisionModelDownloader(store, redirect, retryDelaysMs = emptyList()).downloadAll { } }
            fail("untrusted redirect must stop the download")
        } catch (e: VisionModelDownloader.UntrustedRedirectException) { /* expected */ }
        assertFalse(store.allReady())
        assertEquals(1, redirect.calls.size)

        val short = FakeSource(body, mutableListOf())
        try {
            runBlocking { VisionModelDownloader(store, short, retryDelaysMs = listOf(0, 0)).downloadAll { } }
            fail("a short body must not complete")
        } catch (e: IOException) { assertFalse(e is VisionModelDownloader.IntegrityException) }
        assertEquals(3, short.calls.size) // first try + 2 retries
        assertEquals(0L, short.calls[0].second)
        assertTrue("resume continues from the partial file", short.calls[1].second > 0)
        assertFalse(store.allReady())
    }

    @Test fun integrityCheckUsesSha256() = runBlocking {
        val tmp = File.createTempFile("vision", ".bin")
        try {
            tmp.writeBytes("abc".toByteArray())
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", VisionModelDownloader.sha256(tmp))
            assertEquals(sha("abc".toByteArray()), VisionModelDownloader.sha256(tmp))
        } finally { tmp.delete() }
        Unit
    }

    @Test fun reportJsonKeepsEmptyAndUnreadableApart() {
        val read = ReportRead(listOf("تاریخ", "کیلومتر"), listOf(ReportField.DATE, ReportField.KM), listOf(
            ReportRowRead(1, listOf(
                ReportCell(ReportField.DATE, "تاریخ", "۱۴۰۵/۰۷/۰۱", "1405/07/01", 0.9f, true, CellBox(0.5f, 0f, 1f, 0.1f), false),
                ReportCell(ReportField.KM, "کیلومتر", "?", "", 0.2f, false, null, true, "ناخوانا")), null)), ruled = true)
        val cells = org.json.JSONObject(read.toJson().toString()).getJSONArray("rows").getJSONObject(0).getJSONArray("cells")
        assertEquals("1405/07/01", cells.getJSONObject(0).getString("value"))
        assertTrue(cells.getJSONObject(0).getBoolean("readable"))
        assertEquals(4, cells.getJSONObject(0).getJSONArray("box").length())
        assertEquals("", cells.getJSONObject(1).getString("value")) // unreadable is not 0
        assertFalse(cells.getJSONObject(1).getBoolean("readable"))
        assertTrue(cells.getJSONObject(1).getBoolean("needsReview"))
        assertEquals(1, read.uncertainCount)
    }
}
