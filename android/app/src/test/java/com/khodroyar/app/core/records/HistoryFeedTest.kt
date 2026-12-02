package com.khodroyar.app.core.records

import com.khodroyar.app.data.db.FuelEntity
import com.khodroyar.app.data.db.MaintenanceEntity
import com.khodroyar.app.data.db.PersonalExpenseEntity
import com.khodroyar.app.data.db.PersonalIncomeEntity
import com.khodroyar.app.data.db.ServiceEntity
import org.junit.Assert.*
import org.junit.Test

class HistoryFeedTest {
    private fun service(id: String, date: String, income: Long, ts: String = "1") = ServiceEntity(id, date, "night", "soren", 80.0, 3.5, 3.5,
        "08:00", "11:30", "دفتر", "فرودگاه", "", "RQ-123456789012345", 0, 0.0, 0.0, 0.0, income, ts)
    private val fuel = FuelEntity("f1", "1405/09/10", "gov", 25.0, 375_000.0, "soren", "2")
    private val repair = MaintenanceEntity("m1", "1405/09/11", "oil-change", "", 1_200_000.0, 150_325.0, "soren", "", "3")
    private val expense = PersonalExpenseEntity("e1", "1405/09/10", "coffee", "قهوه", 90_000.0, "4")
    private val income = PersonalIncomeEntity("i1", "1405/09/09", "bonus", "", 2_000_000.0, "5")

    @Test fun everyKindIsMergedAndGroupedByDayNewestFirst() {
        val days = HistoryFeed.build(listOf(service("s1", "1405/09/10", 1_500_000), service("s2", "1405/9/11", 900_000)),
            listOf(fuel), listOf(repair), listOf(expense), listOf(income))
        assertEquals(listOf("1405/09/11", "1405/09/10", "1405/09/09"), days.map { HistoryFeed.normalise(it.date) })
        assertEquals(6, days.sumOf { it.entries.size })
        val tenth = days[1]
        assertEquals(1_500_000.0, tenth.income, 0.0)
        assertEquals(375_000.0 + 90_000.0, tenth.expense, 0.0)
        val svc = tenth.entries.first { it.key.kind == RecordKind.SERVICE }
        assertEquals("سرویس شب", svc.title)
        assertTrue("long request numbers are shown whole", svc.subtitle.contains("RQ-123456789012345"))
        assertEquals("تعویض روغن", days[0].entries.first { it.key.kind == RecordKind.MAINTENANCE }.title)
        assertEquals("پاداش", days[2].entries.single().title)
    }

    @Test fun filterKeepsOnlyTheChosenKind() {
        val days = HistoryFeed.build(listOf(service("s1", "1405/09/10", 1)), listOf(fuel), listOf(repair), listOf(expense), listOf(income),
            HistoryFilter.FUEL)
        assertEquals(1, days.size)
        assertEquals(RecordKind.FUEL, days.single().entries.single().key.kind)
        assertFalse(days.single().entries.single().isIncome)
        assertTrue(HistoryFeed.build(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()).isEmpty())
    }

    @Test fun sameDayEntriesAreOrderedByTimestampDescending() {
        val days = HistoryFeed.build(listOf(service("a", "1405/09/10", 1, "100"), service("b", "1405/09/10", 1, "200")),
            emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(listOf("b", "a"), days.single().entries.map { it.key.id })
    }
}
