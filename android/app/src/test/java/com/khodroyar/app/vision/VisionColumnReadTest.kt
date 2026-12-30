package com.khodroyar.app.vision

import com.khodroyar.app.scanner.core.Gray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * 7.0.3: column/cell crops, the answers they produce, and the «گزارش عیب‌یابی» record. Pure (no model, no device):
 * these prove the plumbing; accuracy on a real report is only shown by the exported file from a phone.
 */
class VisionColumnReadTest {

    // ------------------------------------------------------------------ crops
    /** White page, black horizontal rules at [rules], a black 4×4 "glyph" in the middle of each row. */
    private fun ruledColumn(w: Int = 40, rules: List<Int> = listOf(0, 20, 40, 60)): Gray {
        val g = Gray(w, rules.last() + 1, ByteArray(w * (rules.last() + 1)) { 255.toByte() })
        rules.forEach { y -> for (x in 0 until w) g[x, y] = 0 }
        for (i in 0 until rules.size - 1) { val cy = (rules[i] + rules[i + 1]) / 2; for (y in cy - 2 until cy + 2) for (x in 18 until 22) g[x, y] = 0 }
        return g
    }

    @Test fun stackKeepsRowsInOrderAndEnlarges() {
        val page = ruledColumn()
        val rows = listOf(1..19, 41..59)
        val img = VisionCrops.stack(page, 0..39, rows, 2.0)
        val stackedH = VisionCrops.pieces(page, rows).sumOf { it.last - it.first + 1 }
        assertEquals(80, img.w)
        assertEquals(stackedH * 2, img.h)
        // The glyph of each row is dark in the enlarged crop, the paper around it stays white.
        // Piece 1 = page rows 0..22 (row 1..19 widened by PAD, clipped at the top); its glyph is at rows 8..11.
        assertTrue(img[40, 20] < 64)
        assertTrue(img[5, 10] > 200)
        // Piece 2 = page rows 38..62 → starts at 23 in the stack; its glyph (rows 48..51) sits at stack row 33.
        assertTrue(img[40, 2 * (23 + 10) + 1] < 64)
        val shrunk = VisionCrops.stack(page, 0..39, rows, 0.5)
        assertEquals(20, shrunk.w)
        assertEquals(VisionCrops.rgb(img).size, img.w * img.h * 3)
    }

    @Test fun scaleEnlargesSmallRowsButStaysInsideTheTokenBudget() {
        // Sepahan rows ≈ 46 px at the working size → enlarged to ≈ TARGET_ROW_PX.
        val s = VisionCrops.scaleFor(List(10) { 46 }, 180, 10 * 52)
        assertEquals(VisionCrops.TARGET_ROW_PX / 46, s, 1e-9)
        // Tiny rows: capped at MAX_UPSCALE.
        assertEquals(VisionCrops.MAX_UPSCALE, VisionCrops.scaleFor(List(10) { 10 }, 50, 160), 1e-9)
        // A huge crop is shrunk until it fits the vision-token budget, never enlarged.
        val big = VisionCrops.scaleFor(List(10) { 46 }, 1600, 3000)
        assertTrue(big < 1.0)
        assertTrue(VisionCrops.tokens((1600 * big).toInt(), (3000 * big).toInt()) <= VisionCrops.MAX_TOKENS)
    }

    @Test fun onlyACellWithNoInkAtAllIsBlank() {
        val w = 40
        val page = Gray(w, 30, ByteArray(w * 30) { 255.toByte() })
        for (x in 0 until w) { page[x, 0] = 0; page[x, 29] = 0 }   // row rules
        for (y in 0 until 30) { page[0, y] = 0; page[39, y] = 0 }  // column rules
        val mask = TableGrid.threshold(page)
        assertEquals("ruling lines are not ink inside the cell", 0, VisionCrops.ink(mask, w, 0..29, 0..39))
        // A Persian zero: one small dot right next to the column line is enough to ask the model.
        page[3, 14] = 0; page[3, 15] = 0
        assertTrue(VisionCrops.ink(TableGrid.threshold(page), w, 0..29, 0..39) > 0)
    }

    // ------------------------------------------------------------------ answers
    @Test fun columnAnswerShapes() {
        assertEquals(listOf("۱۴۰۵/۰۸/۰۲", "", "?"), VisionOutputParser.column("[\"۱۴۰۵/۰۸/۰۲\", \"\", \"?\"]")!!.map { it.text })
        assertEquals(listOf("a", "b"), VisionOutputParser.column("```json\n{\"cells\": [\"a\", \"b\"]}\n```")!!.map { it.text })
        assertEquals(listOf("a", "b"), VisionOutputParser.column("[[\"a\"], [\"b\"]]")!!.map { it.text })
        assertEquals(listOf("a", "b"), VisionOutputParser.column("{\"values\": [\"a\", \"b\"]}")!!.map { it.text })
        assertNull("several values per inner array is a row answer, not a column", VisionOutputParser.column("[[\"a\", \"b\"], [\"c\", \"d\"]]"))
        assertNull(VisionOutputParser.column("I cannot read this image."))
    }

    @Test fun singleCellAnswerShapes() {
        assertEquals("کیلومتر", VisionOutputParser.single("[\"کیلومتر\"]")!!.text)
        assertEquals("ساعات دراختیار", VisionOutputParser.single("[\"ساعات\", \"دراختیار\"]")!!.text)
        assertEquals("ساعات دراختیار", VisionOutputParser.single("ساعات\nدراختیار")!!.text)
        assertEquals("مقصد", VisionOutputParser.single("\"مقصد\"")!!.text)
        assertEquals("", VisionOutputParser.single("[]")!!.text)
        assertNull("chatter is not a cell", VisionOutputParser.single((1..6).joinToString("\n") { "line number $it of an explanation" }))
        // Offsets point into the answer, so the token confidence of exactly those characters applies.
        val text = "[\"۸۰\"]"
        val lit = VisionOutputParser.single(text)!!
        assertEquals("۸۰", text.substring(lit.start, lit.end))
        val map = VisionOutputParser.TokenMap(listOf("[\"", "۸", "۰", "\"]"), floatArrayOf(0.99f, 0.95f, 0.40f, 0.99f))
        assertEquals(0.40f, map.minProb(lit.start, lit.end), 1e-6f)
    }

    @Test fun columnPromptsAskTopToBottomWithExactCountAndNoExampleValues() {
        val p = VisionPrompts.column(7, "تاریخ")
        assertTrue(p.contains("exactly 7 strings"))
        assertTrue(p.contains("TOP to BOTTOM"))
        assertFalse("no left/right order to get wrong", p.contains("RIGHT to LEFT"))
        // 7.0.1 lesson: no example value the model could copy (only the count is a digit).
        assertFalse(Regex("[0-9۰-۹]").containsMatchIn(p.replace("7", "")))
        assertFalse(Regex("[0-9۰-۹]").containsMatchIn(VisionPrompts.cell("کیلومتر")))
        assertFalse(Regex("[0-9۰-۹]").containsMatchIn(VisionPrompts.headerCell()))
    }

    @Test fun printedPersianZeroDotIsZeroButBlankStaysBlank() {
        for (f in listOf(ReportField.KM, ReportField.HOURS, ReportField.AMOUNT, ReportField.OTHER)) {
            assertEquals("0", CellRules.check(f, ".").value)
            assertTrue(CellRules.check(f, ".").readable)
            assertEquals("", CellRules.check(f, "").value)
        }
        assertEquals("a dot is never a date", "تاریخ شمسی معتبر نیست", CellRules.check(ReportField.DATE, ".").issue)
        assertFalse(CellRules.check(ReportField.KM, "?").readable)
    }

    // ------------------------------------------------------------------ diagnostics
    private class MemorySink : VisionDiagnostics.Sink {
        val names = mutableListOf<String>()
        override fun image(name: String, image: Gray) { names += name }
        override fun overlay(name: String, page: Gray, grid: TableGrid.Grid) { names += name }
    }

    @Test fun diagnosticsRecordEveryCallWithImagePromptAnswerAndTokens() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("fa-IR")) // the phone's language must not turn digits into ۱۲٫۳
        try {
            var now = 1_000L
            val sink = MemorySink()
            val diag = VisionDiagnostics(sink) { now }
            val seen = mutableListOf<String>()
            diag.listener = { seen += it.line() }
            diag.meta("app", "7.0.3")
            now += 1_500
            diag.step("decode", linkedMapOf("w" to 3000, "h" to 4000))
            val img = Gray(64, 32, ByteArray(64 * 32))
            val id = diag.call("column", "ستون ۲ «تاریخ» · ردیف ۱ تا ۲", img, "SYS", "PROMPT \"q\"", 80, true, "",
                "[\"۱۴۰۵/۰۸/۰۲\", \"?\"]", listOf("[\"", "۱۴۰۵", "\"]"), floatArrayOf(0.9f, 0.5f, 0.99f), 1200, 3400, 210)
            diag.verdict(id, "2 مقدار (درست)")
            assertEquals(1, id)
            assertEquals(listOf("calls/001-column.png"), sink.names)
            assertEquals(listOf("calls/001-column.png"), diag.imageNames())
            assertTrue(seen.any { it.contains("[    1.5s]") })
            assertTrue(seen.none { Regex("[۰-۹٫]").containsMatchIn(it.substringBefore("]")) })
            val json = diag.reportJson()
            assertTrue(json.contains("\"prompt\": \"PROMPT \\\"q\\\"\""))
            assertTrue(json.contains("\"verdict\": \"2 مقدار (درست)\""))
            assertTrue(json.contains("[\"۱۴۰۵\", 0.5]"))
            assertTrue(json.contains("\"encodeMs\": 1200"))
            assertTrue(json.contains("\"image\": \"calls/001-column.png\""))
            assertTrue(diag.logText().lines().size >= 4)
            // The JSON is well-formed (parsed back by the real org.json in the JVM tests).
            val parsed = org.json.JSONObject(json)
            assertEquals(1, parsed.getJSONArray("calls").length())
            assertEquals(0.5, parsed.getJSONArray("calls").getJSONObject(0).getDouble("minProb"), 1e-6)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test fun diagnosticsWithoutSinkStillLogAndNeverFail() {
        val diag = VisionDiagnostics()
        diag.image("1-page", Gray(8, 8, ByteArray(64)))
        diag.fail("خطای آزمایشی")
        assertTrue(diag.imageNames().isEmpty())
        assertNotNull(diag.snapshot().firstOrNull { it.tag == "ERROR" })
        assertTrue(diag.reportJson().contains("\"failure\": \"خطای آزمایشی\""))
    }
}
