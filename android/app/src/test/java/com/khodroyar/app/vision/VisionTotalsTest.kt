package com.khodroyar.app.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 7.0.7: the sheet's «جمع» row ([ReportTotals]) and answers that differ only in spacing ([TextVocabulary]).
 * The km/hours below are the Mordad 1405 CamScanner page as read on the owner's phone (diagnostic 2026-12-30 23:46).
 */
class VisionTotalsTest {

    private val km = listOf(140, 1120, 80, 80, 80, 80, 80, 80, 80, 240, 120, 240, 80, 160, 80, 80, 160, 160, 80, 80, 80,
        160, 160, 80, 160, 80, 160, 80, 80, 160, 160, 80, 160)
    private val hours = listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 15, 10, 15, 0, 10, 0, 0, 10, 10, 0, 0, 0, 10, 10, 0, 10, 0, 10, 0, 0, 10, 10, 0, 10)

    /** Grid columns: 0 row, 1 date, 2–3 words (null: not digits), 4 km, 5 hours, 6 zero column. */
    private fun mordad(totalKm: String = "4900", totalHours: String = "140", totalRowNumber: String? = null, totalDate: String? = null): List<List<String?>> =
        km.indices.map { r -> listOf((r + 1).toString(), "1405/05/%02d".format(1 + r * 30 / 33), null, null, km[r].toString(), hours[r].toString(), "0") } +
            listOf(listOf(totalRowNumber, totalDate, null, null, totalKm, totalHours, "0")) +
            listOf(listOf<String?>(null, null, null, null, null, null, null)) // a blank printed row below

    private val numbers = listOf(4, 5, 6)

    @Test fun theMordadTotalsRowIsFoundAndItsSumsMatch() {
        val v = mordad()
        assertEquals(33, ReportTotals.find(v, 0, 1, numbers))
        val cols = ReportTotals.columns(v, 33, numbers)
        assertEquals(listOf(ReportTotals.Column(4, "4900"), ReportTotals.Column(5, "140"), ReportTotals.Column(6, "0")), cols)
        val rows = km.indices.map { r -> row(r + 1, v[r]) }
        val checks = ReportTotals.check(cols, rows, listOf("ردیف", "تاریخ", "مبدا", "مقصد", "کیلومتر", "ساعت", "هتل"))
        assertTrue(checks.all { it.matches })
        assertEquals("4900", checks[0].sum)
        assertEquals("کیلومتر", checks[0].header)
    }

    @Test fun aMisreadCellBreaksTheChecksumAndCorrectingItRestoresIt() {
        val v = mordad()
        val cols = ReportTotals.columns(v, 33, numbers)
        // the phone read row 18's «160» as «140»
        val misread = km.indices.map { r -> row(r + 1, if (r == 17) v[r].toMutableList().also { it[4] = "140" } else v[r]) }
        val bad = ReportTotals.check(cols, misread, emptyList())
        assertFalse(bad[0].matches)
        assertEquals("4880", bad[0].sum)
        assertTrue(bad[1].matches)
        // still found as the totals row: 4900 is far larger than any single trip
        assertEquals(33, ReportTotals.find(misread.map { r -> r.cells.map { it.value } } + listOf(v[33]), 0, 1, numbers))
        val fixed = ReportTotals.check(cols, km.indices.map { r -> row(r + 1, v[r]) }, emptyList())
        assertTrue(fixed[0].matches)
    }

    @Test fun anUnreadableCellLeavesTheSumUnknown() {
        val v = mordad()
        val cols = ReportTotals.columns(v, 33, numbers)
        val rows = km.indices.map { r -> row(r + 1, v[r]) }.toMutableList()
        rows[3] = rows[3].copy(cells = rows[3].cells.mapIndexed { c, cell -> if (c == 4) cell.copy(value = "", readable = false) else cell })
        val check = ReportTotals.check(cols, rows, emptyList())[0]
        assertNull(check.sum)
        assertFalse(check.matches)
    }

    @Test fun aRowWithARowNumberOrADateIsATripNotTheTotals() {
        assertNull(ReportTotals.find(mordad(totalRowNumber = "34"), 0, 1, numbers))
        assertNull(ReportTotals.find(mordad(totalDate = "1405/05/31"), 0, 1, numbers))
    }

    @Test fun aLastRowWithoutNumberAndDateButOrdinaryValuesIsNotTheTotals() {
        // a trip whose row number and date were forgotten: 160 km is neither the sum nor much larger than a trip
        assertNull(ReportTotals.find(mordad(totalKm = "160", totalHours = "10"), 0, 1, numbers))
    }

    @Test fun aSheetWithoutATotalsRowHasNone() {
        val v = km.indices.map { r -> listOf((r + 1).toString(), "1405/05/01", null, null, km[r].toString(), hours[r].toString(), "0") }
        assertNull(ReportTotals.find(v, 0, 1, numbers))
        assertNull(ReportTotals.find(emptyList(), 0, 1, numbers))
    }

    @Test fun answersDifferingOnlyInSpacingBecomeOne() {
        // Mordad row 2: مبداء «کار تکس نیمه اول», مقصد «كارتكس نيمه اول» (Arabic letters), one row each
        val fixes = TextVocabulary.merge(mapOf("کار تکس نیمه اول" to 1, "كارتكس نيمه اول" to 1, "اصفهان" to 27))
        assertEquals("کارتکس نیمه اول", fixes["کار تکس نیمه اول"])
        assertEquals("کارتکس نیمه اول", fixes["كارتكس نيمه اول"])
        assertFalse(fixes.containsKey("اصفهان"))
        // the variant filling more rows wins even if it has the space
        val more = TextVocabulary.merge(mapOf("کار تکس" to 3, "کارتکس" to 1))
        assertEquals("کار تکس", more["کارتکس"])
        assertFalse(more.containsKey("کار تکس"))
        // the word-level spelling merge still works alongside
        val words = TextVocabulary.merge(mapOf("اصفهان" to 25, "اصلهان" to 13, "نگین - اصلهان" to 1))
        assertEquals("اصفهان", words["اصلهان"])
        assertEquals("نگین - اصفهان", words["نگین - اصلهان"])
    }

    private fun row(index: Int, values: List<String?>) = ReportRowRead(index, values.map { v ->
        ReportCell(ReportField.OTHER, "", v.orEmpty(), v.orEmpty(), 1f, true, null, false)
    }, null)
}
