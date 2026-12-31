package com.khodroyar.app.ai

import com.khodroyar.app.data.db.FuelEntity
import com.khodroyar.app.data.db.PersonalExpenseEntity
import org.junit.Assert.*
import org.junit.Test

class InsightRulesTest {
    private fun fuel(id: String, date: String, liters: Double, total: Double, type: String = "gasoline") =
        FuelEntity(id, date, type, liters, total, "sedan", "2026-01-01T00:00:00Z")
    private fun expense(id: String, amount: Double) = PersonalExpenseEntity(id, "1404/02/01", "other", "خرید $id", amount, "2026-01-01T00:00:00Z")
    private val history = (1..6).map { fuel("h$it", "1404/01/0$it", 30.0, 45_000.0) } // 1,500 per litre

    @Test fun normalFillUpsProduceNoFinding() {
        assertTrue(InsightRules.fuel(listOf(fuel("c", "1404/02/01", 30.0, 46_000.0)), history).isEmpty())
    }

    @Test fun suspiciousPricePerLitreIsFlaggedWithTheRealNumbers() {
        val f = InsightRules.fuel(listOf(fuel("c", "1404/02/01", 3.0, 45_000.0)), history)
        assertEquals(1, f.size); assertTrue(f.single().text.contains("1404/02/01"))
    }

    @Test fun duplicateFillUpsAreFlaggedButNeedARealBaselineForPrices() {
        val dup = listOf(fuel("a", "1404/02/02", 30.0, 45_000.0), fuel("b", "1404/02/02", 30.0, 45_000.0))
        assertTrue(InsightRules.fuel(dup, emptyList()).any { it.text.contains("تکراری") })
        assertTrue("fewer than four peers: no price judgement", InsightRules.fuel(listOf(fuel("c", "1404/02/01", 3.0, 45_000.0)), history.take(2)).isEmpty())
    }

    @Test fun monthlyJumpNeedsTwoEarlierMonthsAndAMeaningfulIncrease() {
        assertNull(InsightRules.jump("سوخت", 3_000_000.0, listOf(1_000_000.0)))
        assertNull(InsightRules.jump("سوخت", 1_100_000.0, listOf(1_000_000.0, 1_000_000.0)))
        assertNotNull(InsightRules.jump("سوخت", 2_000_000.0, listOf(1_000_000.0, 1_000_000.0, 1_000_000.0)))
    }

    @Test fun onlyVeryLargeExpensesComparedToTheUsualAreFlagged() {
        val usual = (1..10).map { expense("u$it", 200_000.0) }
        assertTrue(InsightRules.bigExpenses(listOf(expense("ok", 300_000.0)), usual).isEmpty())
        assertEquals(1, InsightRules.bigExpenses(listOf(expense("big", 5_000_000.0)), usual).size)
        assertTrue("no baseline, no claim", InsightRules.bigExpenses(listOf(expense("big", 5_000_000.0)), usual.take(3)).isEmpty())
    }
}
