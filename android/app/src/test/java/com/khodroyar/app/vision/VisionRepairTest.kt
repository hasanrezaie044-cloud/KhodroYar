package com.khodroyar.app.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 7.0.5 column repairs ([DigitRepair]) and one spelling per word ([TextVocabulary]). The date column below is the
 * date column exactly as 7.0.4 read it from the first phone photo of the Aban sheet (diagnostic report of
 * 2026-12-30, Samsung SM-S711B); the truth is the audited Aban sheet.
 */
class VisionRepairTest {

    private val phoneDates = listOf(
        "1405/08/02", "1405/08/02", "1405/08/03", "00405/08/03", "1405/08/03", "1405/08/04", "1405/08/04", "1405/08/05",
        "1405/08/05", "1405/08/05", "1405/08/06", "1405/08/06", "1405/08/06", "1405/08/09", "1405/08/09", "1405/48/10",
        "1405/08/10", "1405/08/12", "1405/08/11", "1405/0/1/12", "1405/08/12", "1405/08/13", "1405/08/13", "1405/08/13",
        "1405/08/16", "1405/080/16", "1415/08/17", "1405/08/17", "1405/08/18", "1405/08/19", "1405/08/40", "1405/08/20",
        "1405/08/20", "1405/08/23", "1405/08/23", "1405/08/24", "1405/08/24", "1405/08/25", "1405/08/260", "1405/08/26")
    private val abanTruth = listOf(
        "02", "02", "03", "03", "03", "04", "04", "05", "05", "05", "06", "06", "06", "09", "09", "10", "10", "11", "11", "12",
        "12", "13", "13", "13", "16", "16", "17", "17", "18", "19", "20", "20", "20", "23", "23", "24", "24", "25", "26", "26")
        .map { "1405/08/$it" }

    @Test fun thePhoneDateColumnIsRepairedByItsOwnAgreement() {
        val fixed = DigitRepair.dates(phoneDates)
        val wrong = fixed.indices.filter { fixed[it]!!.text != abanTruth[it] }
        // 7.0.4: 8 of 40 dates wrong. Now only row 18 (read «12», truth «11»: «10» and «11» both fit) stays wrong…
        assertEquals(listOf(17), wrong)
        // …and it is shown for review; so is every date whose DAY was changed.
        assertTrue(fixed[17]!!.review != null)
        assertEquals(DigitRepair.How.DAY, fixed[30]!!.how) // «40» → «20» (only candidate between 19 and 20)
        assertTrue(fixed[30]!!.review != null)
        assertEquals(DigitRepair.How.DAY, fixed[38]!!.how) // «260» → «26»
        // year/month taken from the neighbours, not flagged
        for (i in listOf(3, 15, 19, 25, 26)) {
            assertEquals("row ${i + 1}", DigitRepair.How.YEAR_MONTH, fixed[i]!!.how)
            assertNull("row ${i + 1}", fixed[i]!!.review)
        }
        // correct dates are kept as read
        assertTrue(fixed.indices.filter { phoneDates[it] == abanTruth[it] && it != 17 && it != 18 }.all { fixed[it]!!.how == DigitRepair.How.KEPT })
    }

    @Test fun aMonthChangeInTheMiddleOfThePageIsNotRepaired() {
        val dates = listOf("1405/07/28", "1405/07/29", "1405/07/30", "1405/07/30", "1405/08/01", "1405/08/01", "1405/08/02", "1405/08/03")
        val fixed = DigitRepair.dates(dates)
        assertEquals(dates, fixed.map { it!!.text })
        assertTrue(fixed.all { it!!.how == DigitRepair.How.KEPT && it.review == null })
    }

    @Test fun anUnorderedColumnOnlyGetsTheYearMonthRepairAndFlags() {
        val dates = listOf("1405/08/20", "1405/08/03", "1405/08/15", "1415/08/01", "1405/08/27", "1405/08/09", "1405/08/41")
        val fixed = DigitRepair.dates(dates)
        assertEquals("1405/08/01", fixed[3]!!.text)
        assertEquals("1405/08/41", fixed[6]!!.text) // no order to judge the day by: left as read…
        assertTrue(fixed[6]!!.review != null)       // …and flagged
    }

    @Test fun blanksStayBlankAndGarbageIsFlagged() {
        val fixed = DigitRepair.dates(listOf(null, "", "14", "1405/08/02"))
        assertNull(fixed[0]); assertNull(fixed[1])
        assertEquals("14", fixed[2]!!.text)
        assertTrue(fixed[2]!!.review != null)
        assertEquals(listOf(0, 2, 3), DigitRepair.longestNonDecreasingMembers(listOf("a", "c", "b", "c")))
    }

    @Test fun rowNumbersFollowTheCalibratedSequenceOnlyWhenItIsTrustworthy() {
        assertEquals("19", DigitRepair.rowNumber("10", 19, rowsMatched = 38, rowsTotal = 40))
        assertNull(DigitRepair.rowNumber("19", 19, 38, 40))
        assertNull(DigitRepair.rowNumber("10", 19, rowsMatched = 20, rowsTotal = 40))
        assertEquals("0", DigitRepair.zeros("00"))
        assertEquals("100", DigitRepair.zeros("100"))
        assertEquals("0", DigitRepair.zeros("0"))
    }

    @Test fun aNumberRepeatedInAColumnOfDistinctNumbersIsShownForReview() {
        // «سری» of the phone photo (rows 21–40), truth 4132 and 4133 in rows 28 and 29.
        val serials = listOf("2063", "1805", "2062", "2759", "2760", "4131", "2758", "4131", "4131", "4134", "3333", "3334",
            "4135", "3332", "4136", "3335", "4137", "4138", "3336", "4139")
        assertEquals(setOf(5, 7, 8), DigitRepair.repeats(serials))
        // km of a sheet: the same few values again and again — not a column of distinct numbers, nothing flagged
        assertEquals(emptySet<Int>(), DigitRepair.repeats(List(20) { if (it % 2 == 0) "160" else "80" }))
        assertEquals(emptySet<Int>(), DigitRepair.repeats(listOf("4131", "4131"))) // too few to judge
    }

    @Test fun theModelsSpellingsOfOnePlaceAgreeAcrossTheTextColumns() {
        // The answers of the phone run (مبداء + مقصد) with the rows each filled.
        val answers = mapOf("اصفهان" to 25, "فولاد" to 16, "فولاد ر بالگی" to 16, "اصلهان" to 13, "لولاد" to 4,
            "فولاد و بالکسی" to 1, "برلاد" to 1, "نکین - اصلهان" to 1, "جی" to 2, "جو" to 1)
        val fixes = TextVocabulary.merge(answers)
        assertEquals("اصفهان", fixes["اصلهان"])
        assertEquals("فولاد", fixes["لولاد"])
        assertEquals("نکین - اصفهان", fixes["نکین - اصلهان"])
        assertNull(fixes["اصفهان"]); assertNull(fixes["فولاد"])
        assertNull(fixes["برلاد"])   // two letters away: left alone
        assertNull(fixes["جو"])      // too short to judge
        assertEquals("کاوه", TextVocabulary.normalise(" كاوه "))
        assertEquals(0.8, TextVocabulary.similarity("لولاد", "فولاد"), 1e-9)
    }
}
