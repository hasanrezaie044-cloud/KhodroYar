package com.khodroyar.app.core.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6.8.0 (round 16): bank repayment plans, checked against published examples. */
class LoanPlansTest {
    private val qarzYearly = LoanPlan(LoanPlanKind.QARZ, FeeMode.YEARLY)

    @Test fun centralBankYearlyFeeMatchesThePublishedTable() {
        // 330M over 60 months: 55 × 6M principal; fees 13.2M / 10.56M / 7.92M / 5.28M / 2.64M at 1, 13, 25, 37, 49.
        val a = LoanPlans.amounts(qarzYearly, 330_000_000.0, 4.0, 60)
        assertEquals(60, a.size)
        assertEquals(listOf(13_200_000L, 10_560_000L, 7_920_000L, 5_280_000L, 2_640_000L), listOf(1, 13, 25, 37, 49).map { a[it - 1] })
        assertTrue((1..60).filter { (it - 1) % 12 != 0 }.all { a[it - 1] == 6_000_000L })
        assertEquals(330_000_000L + 39_600_000L, a.sum())
    }

    @Test fun marriageLoanComputedScheduleMatchesTheBankPattern() {
        val plan = LoanPlan(LoanPlanKind.MARRIAGE, FeeMode.YEARLY)
        val a = LoanPlans.amounts(plan, 300_000_000.0, 4.0, 120)
        assertEquals(12_000_000L, a[0])            // year 1 fee = 4 % of 300M
        assertEquals(2_727_273L, a[1])             // 300M / 110 principal instalments
        assertEquals(10_800_000L, a[12])           // year 2 fee on 270M
        assertEquals(300_000_000L, (1..120).filter { (it - 1) % 12 != 0 }.sumOf { a[it - 1] }) // principal exact
    }

    @Test fun bankFiguresFromTheUserReplaceTheComputedAmounts() {
        // The user's marriage loan: first instalment 1405/08/20 = 12M, monthly 2.7M, every 12th instalment 10M.
        val plan = LoanPlan(LoanPlanKind.MARRIAGE, FeeMode.YEARLY, firstDue = "1405/08/20", firstAmount = 12_000_000,
            regularAmount = 2_700_000, periodicEvery = 12, periodicAmount = 10_000_000)
        val s = LoanCalculator.schedule("1405/07/15", 300_000_000.0, 4.0, 120, emptyList(), today = "1405/08/01", plan = plan)
        assertEquals("1405/08/20", s[0].dueDate)
        assertEquals("1405/09/20", s[1].dueDate)
        assertEquals("1406/08/20", s[12].dueDate)
        assertEquals(12_000_000L, s[0].amount)
        assertEquals(2_700_000L, s[1].amount)
        assertEquals(10_000_000L, s[12].amount)   // instalment 13
        assertEquals(10_000_000L, s[24].amount)   // instalment 25
        assertEquals(2_700_000L, s[11].amount)
        val expected = 12_000_000L + 9 * 10_000_000L + 110 * 2_700_000L
        assertEquals(expected, s.sumOf { it.amount })
        val summary = LoanCalculator.summarize("1405/07/15", 300_000_000.0, 4.0, 120, listOf(1), plan = plan)
        assertEquals(expected, summary.totalWithInterest)
        assertEquals(expected - 12_000_000L, summary.remainingAmount)
    }

    @Test fun formula2400SpreadAndFirst() {
        // 120M at 4 % over 12 months → fee 2.6M.
        assertEquals(2_600_000L, LoanPlans.fee2400(120_000_000.0, 4.0, 12))
        val spread = LoanPlans.amounts(LoanPlan(LoanPlanKind.QARZ, FeeMode.SPREAD), 120_000_000.0, 4.0, 12)
        assertEquals(122_600_000L, spread.sum())
        assertTrue(spread.dropLast(1).all { it == spread[0] })
        val first = LoanPlans.amounts(LoanPlan(LoanPlanKind.QARZ, FeeMode.FIRST), 120_000_000.0, 4.0, 12)
        assertEquals(12_600_000L, first[0]); assertEquals(10_000_000L, first[1]); assertEquals(122_600_000L, first.sum())
    }

    @Test fun murabahaIsAnAnnuity() {
        val a = LoanPlans.amounts(LoanPlan(LoanPlanKind.MURABAHA), 100_000_000.0, 23.0, 36)
        // PMT(23 %/12, 36, 100M) ≈ 3,870,9xx
        assertTrue(a[0] in 3_860_000L..3_880_000L)
        assertTrue(a.dropLast(1).all { it == a[0] })
        assertTrue(a.sum() > 100_000_000L)
    }

    @Test fun childbearingGraceMovesTheFirstDueDate() {
        val plan = LoanPlan(LoanPlanKind.CHILDBEARING, FeeMode.YEARLY, graceMonths = 6)
        val dues = LoanPlans.dueDates(plan, "1405/01/10", 36)
        assertEquals("1405/08/10", dues.first())
        assertEquals(36, dues.size)
        assertEquals(LoanPlans.CHILDBEARING.map { it.months }, listOf(36, 48, 60, 72, 84))
    }

    @Test fun notesMarkerRoundTripsAndIsHiddenFromTheUser() {
        val plan = LoanPlan(LoanPlanKind.MARRIAGE, FeeMode.YEARLY, 0, "1405/08/20", 12_000_000, 2_700_000, 12, 10_000_000)
        val stored = LoanPlans.encode("بانک ملی، شعبه مرکزی", plan)
        assertEquals(plan, LoanPlans.parse(stored))
        assertEquals("بانک ملی، شعبه مرکزی", LoanPlans.userNotes(stored))
        // Re-encoding never duplicates the marker.
        assertEquals(stored, LoanPlans.encode(stored, plan))
        assertEquals("", LoanPlans.userNotes(LoanPlans.encode("", plan)))
        assertNull(LoanPlans.parse("یادداشت معمولی"))
        assertEquals("یادداشت", LoanPlans.encode("یادداشت", LoanPlan()))
        assertEquals("یادداشت", LoanPlans.encode("یادداشت", null))
        // Damaged values are clamped / dropped, never thrown.
        val damaged = LoanPlans.parse("⟦loan-plan:kind=zzz;first=1405/13/40;regular=-5;every=x⟧")!!
        assertEquals(LoanPlanKind.SIMPLE, damaged.kind); assertEquals("", damaged.firstDue); assertEquals(0L, damaged.regularAmount)
    }

    @Test fun legacyLoansKeepTheExactOldMaths() {
        val old = LoanCalculator.schedule("1405/01/01", 10_000_000.0, 18.0, 12, listOf(1, 2), today = "1405/06/01")
        val viaNull = LoanCalculator.schedule("1405/01/01", 10_000_000.0, 18.0, 12, listOf(1, 2), today = "1405/06/01", plan = null)
        val viaLegacy = LoanCalculator.schedule("1405/01/01", 10_000_000.0, 18.0, 12, listOf(1, 2), today = "1405/06/01", plan = LoanPlan())
        assertEquals(old, viaNull); assertEquals(old, viaLegacy)
        assertEquals(11_800_000L, old.sumOf { it.amount })
        // A SIMPLE plan with only a first due date follows the same amounts on the new dates.
        val moved = LoanCalculator.schedule("1405/01/01", 10_000_000.0, 18.0, 12, emptyList(), plan = LoanPlan(firstDue = "1405/03/05"))
        assertEquals(old.map { it.amount }, moved.map { it.amount })
        assertEquals("1405/03/05", moved.first().dueDate)
    }

    @Test fun describeNamesThePlanForDetailsPages() {
        val text = LoanPlans.describe(LoanPlan(LoanPlanKind.MARRIAGE, FeeMode.YEARLY, regularAmount = 2_700_000))
        assertTrue(text, text.contains("وام ازدواج") && text.contains("2,700,000"))
    }
}
