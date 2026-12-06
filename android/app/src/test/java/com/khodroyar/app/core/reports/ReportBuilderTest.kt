package com.khodroyar.app.core.reports

import com.khodroyar.app.core.reports.ReportFixtures.fuels
import com.khodroyar.app.core.reports.ReportFixtures.incomes
import com.khodroyar.app.core.reports.ReportFixtures.installments
import com.khodroyar.app.core.reports.ReportFixtures.loans
import com.khodroyar.app.core.reports.ReportFixtures.maintenance
import com.khodroyar.app.core.reports.ReportFixtures.purchases
import com.khodroyar.app.core.reports.ReportFixtures.range
import com.khodroyar.app.core.reports.ReportFixtures.services
import com.khodroyar.app.core.reports.ReportFixtures.tollRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportBuilderTest {

    @Test fun serviceTypesComeFromTheRecordsNotFromAHardcodedList() {
        val r = ReportBuilder.services(services, range, null, tollRate)
        assertEquals(setOf("night", "fixed", "mission", "legacy-x"), r.groups.map { it.wire }.toSet())
        assertEquals(setOf("night", "fixed", "mission", "legacy-x"), r.options.map { it.key }.toSet())
        assertEquals("legacy-x", r.groups.first { it.wire == "legacy-x" }.label)
        assertEquals(2, r.options.first { it.key == "night" }.count)
        // Highest income first.
        assertEquals(listOf("night", "fixed", "mission", "legacy-x"), r.groups.map { it.wire })
    }

    @Test fun totalsEqualTheStoredRecordsInRange() {
        val r = ReportBuilder.services(services, range, null, tollRate)
        val expected = ReportFixtures.inRangeServices
        assertEquals(expected.size, r.total.count)
        assertEquals(expected.sumOf { it.income }, r.total.income)
        assertEquals(expected.sumOf { it.km }, r.total.km, 1e-9)
        // Manual hours, decimals preserved: 7.5 + 8.25 + 10.5 + 7 + 3.
        assertEquals(36.25, r.total.hours, 1e-9)
        assertEquals(r.groups.sumOf { it.income }, r.total.income)
        assertEquals(r.groups.sumOf { it.count }, r.total.count)
        val night = r.groups.first { it.wire == "night" }
        assertEquals(15.75, night.hours, 1e-9)
        assertEquals(5_352_000L, night.income)
    }

    @Test fun extrasAreOnlyTollsAndMissionCostsStoredInTheService() {
        val r = ReportBuilder.services(services, range, null, tollRate)
        val night = r.groups.first { it.wire == "night" }
        assertEquals(3, night.tollCount)
        assertEquals(120_000.0, night.tollAmount, 1e-9)
        assertEquals(0.0, night.missionAmount, 1e-9)
        val mission = r.groups.first { it.wire == "mission" }
        assertEquals(40_000.0, mission.tollAmount, 1e-9)
        assertEquals(200_000.0, mission.missionAmount, 1e-9)
        assertEquals(360_000.0, r.total.extras, 1e-9)
    }

    @Test fun typeFilterSelectsOneOrMoreTypesWithoutChangingTheOptions() {
        val r = ReportBuilder.services(services, range, setOf("night"), tollRate)
        assertEquals(listOf("night"), r.groups.map { it.wire })
        assertEquals(2, r.total.count)
        assertEquals(4, r.options.size)
        val two = ReportBuilder.services(services, range, setOf("night", "mission"), tollRate)
        assertEquals(3, two.total.count)
    }

    @Test fun incomeSeparatesServiceAndPersonalAndNeverDoubleCounts() {
        val r = ReportBuilder.income(services, incomes, range, null, tollRate)
        assertEquals(ReportFixtures.inRangeServices.sumOf { it.income }.toDouble(), r.serviceTotal, 1e-6)
        assertEquals(5_100_000.0, r.personalTotal, 1e-6)
        assertEquals(r.serviceTotal + r.personalTotal, r.total, 1e-6)
        assertEquals(r.total, r.groups.sumOf { it.amount }, 1e-6)
        assertEquals(r.total, r.lines.sumOf { it.amount }, 1e-6)
        assertEquals(r.total, r.buckets.sumOf { it.amount }, 1e-6)
        assertEquals(7, r.lines.size)
        assertTrue(r.options.any { it.key == ReportBuilder.ALL_SERVICES && it.count == 5 })
        assertTrue(r.options.any { it.key == ReportBuilder.ALL_PERSONAL && it.count == 2 })
    }

    @Test fun incomeFilterByTypeAndBySource() {
        val personal = ReportBuilder.income(services, incomes, range, ReportBuilder.ALL_PERSONAL, tollRate)
        assertEquals(0.0, personal.serviceTotal, 0.0)
        assertEquals(5_100_000.0, personal.total, 1e-6)
        val night = ReportBuilder.income(services, incomes, range, "service:night", tollRate)
        assertEquals(5_352_000.0, night.total, 1e-6)
        assertEquals(2, night.lines.size)
    }

    @Test fun expensesCountOnlyPaidInstallmentsAndNeverServiceExtras() {
        val r = ReportBuilder.expenses(purchases, fuels, maintenance, loans, installments, services, range, null, tollRate)
        val purchase = 28_650_000.0
        val installment = 8_666_667.0
        val fuel = 1_470_000.0
        val repair = 2_150_000.0
        assertEquals(purchase + installment + fuel + repair, r.total, 1e-6)
        assertEquals(installment, r.groups.first { it.key == "installment" }.amount, 1e-6)
        val inst = r.lines.filter { it.groupKey == "installment" }
        assertEquals(1, inst.size)
        assertEquals("1405/09/04", inst.single().date)
        assertEquals(r.total, r.lines.sumOf { it.amount }, 1e-6)
        assertEquals(r.total, r.buckets.sumOf { it.amount }, 1e-6)
        // Tolls/mission are reported separately and are not part of the expense total.
        assertEquals(360_000.0, r.serviceLinkedTotal, 1e-6)
        assertFalse(r.lines.any { it.groupKey.startsWith("service") })
    }

    @Test fun expenseFilterByCategoryAndSubCategory() {
        val fuel = ReportBuilder.expenses(purchases, fuels, maintenance, loans, installments, services, range, "fuel", tollRate)
        assertEquals(1_470_000.0, fuel.total, 1e-6)
        val coffee = ReportBuilder.expenses(purchases, fuels, maintenance, loans, installments, services, range, "purchase:coffee", tollRate)
        assertEquals(150_000.0, coffee.total, 1e-6)
        assertNull(coffee.groups.firstOrNull { it.key == "fuel" })
    }

    @Test fun bucketsSplitShortRangesIntoWeeksAndLongRangesIntoMonths() {
        val weeks = ReportBuilder.buckets(range, emptyList())
        assertEquals(5, weeks.size)
        assertEquals("1 تا 7", weeks.first().label)
        assertEquals("1405/09/30", weeks.last().to)
        val months = ReportBuilder.buckets(ReportRange("1405/01/01", "1405/12/29"), emptyList())
        assertEquals(12, months.size)
    }

    @Test fun hoursKeepTwoDecimals() {
        assertEquals("8.25", ReportBuilder.trim(8.25))
        assertEquals("7.5", ReportBuilder.trim(7.5))
        assertEquals("10", ReportBuilder.trim(10.0))
    }
}
