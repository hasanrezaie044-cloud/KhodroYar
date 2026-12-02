package com.khodroyar.app.core.records

import com.khodroyar.app.core.finance.MaintenanceType
import com.khodroyar.app.core.finance.PersonalIncomeCategory
import com.khodroyar.app.core.finance.PurchaseCategory
import com.khodroyar.app.core.rates.FuelType
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.data.db.FuelEntity
import com.khodroyar.app.data.db.MaintenanceEntity
import com.khodroyar.app.data.db.PersonalExpenseEntity
import com.khodroyar.app.data.db.PersonalIncomeEntity
import com.khodroyar.app.data.db.ServiceEntity

/**
 * 6.0.0 unified history: every record of a month in one timeline, grouped by day (newest first).
 * Pure, so it is JVM-tested; it reads existing rows only and needs no schema change.
 */
enum class HistoryFilter(val label: String, val englishLabel: String, val kinds: Set<RecordKind>) {
    ALL("همه", "All", setOf(RecordKind.SERVICE, RecordKind.FUEL, RecordKind.MAINTENANCE, RecordKind.EXPENSE, RecordKind.INCOME)),
    SERVICES("سرویس", "Trips", setOf(RecordKind.SERVICE)),
    FUEL("سوخت", "Fuel", setOf(RecordKind.FUEL)),
    MAINTENANCE("تعمیر", "Repairs", setOf(RecordKind.MAINTENANCE)),
    EXPENSES("هزینه", "Expenses", setOf(RecordKind.EXPENSE)),
    INCOME("درآمد", "Income", setOf(RecordKind.INCOME)),
}

data class HistoryEntry(
    val key: RecordKey,
    val date: String,
    val timestamp: String,
    val title: String,
    val subtitle: String,
    val amount: Double,
    /** true = money in (services, personal income); false = money out. */
    val isIncome: Boolean,
)

data class HistoryDay(val date: String, val entries: List<HistoryEntry>) {
    val income: Double get() = entries.filter { it.isIncome }.sumOf { it.amount }
    val expense: Double get() = entries.filter { !it.isIncome }.sumOf { it.amount }
}

object HistoryFeed {
    fun build(
        services: List<ServiceEntity>,
        fuels: List<FuelEntity>,
        maintenances: List<MaintenanceEntity>,
        expenses: List<PersonalExpenseEntity>,
        incomes: List<PersonalIncomeEntity>,
        filter: HistoryFilter = HistoryFilter.ALL,
    ): List<HistoryDay> {
        val kinds = filter.kinds
        val all = ArrayList<HistoryEntry>()
        if (RecordKind.SERVICE in kinds) services.filter { it.id.isNotBlank() }.forEach { s ->
            val route = listOf(s.origin, s.destination).filter { it.isNotBlank() }.joinToString(" ← ")
            all += HistoryEntry(RecordKey(RecordKind.SERVICE, s.id), s.date, s.timestamp,
                "سرویس ${ServiceType.fromWireOrNull(s.type)?.label ?: s.type}".trim(),
                listOf(route, if (s.km > 0) "${trim(s.km)} کیلومتر" else "", s.requestNumber.takeIf { it.isNotBlank() }?.let { "درخواست $it" } ?: "")
                    .filter { it.isNotBlank() }.joinToString(" | "),
                s.income.toDouble(), isIncome = true)
        }
        if (RecordKind.FUEL in kinds) fuels.filter { it.id.isNotBlank() }.forEach { f ->
            all += HistoryEntry(RecordKey(RecordKind.FUEL, f.id), f.date, f.timestamp,
                "سوخت ${FuelType.entries.firstOrNull { it.wire == f.type }?.label ?: f.type}".trim(),
                listOf(if (f.liters > 0) "${trim(f.liters)} لیتر" else "", f.station).filter { it.isNotBlank() }.joinToString(" | "),
                f.total, isIncome = false)
        }
        if (RecordKind.MAINTENANCE in kinds) maintenances.filter { it.id.isNotBlank() }.forEach { m ->
            val type = MaintenanceType.entries.firstOrNull { it.wire == m.type }
            all += HistoryEntry(RecordKey(RecordKind.MAINTENANCE, m.id), m.date, m.timestamp,
                m.typeText.ifBlank { type?.label ?: m.type.ifBlank { "تعمیر" } },
                listOf(m.description, if (m.km > 0) "${trim(m.km)} کیلومتر" else "").filter { it.isNotBlank() }.joinToString(" | "),
                m.cost, isIncome = false)
        }
        if (RecordKind.EXPENSE in kinds) expenses.filter { it.id.isNotBlank() }.forEach { e ->
            all += HistoryEntry(RecordKey(RecordKind.EXPENSE, e.id), e.date, e.timestamp,
                e.title.ifBlank { PurchaseCategory.fromWire(e.category).label },
                PurchaseCategory.entries.firstOrNull { it.wire == e.category }?.label ?: e.category,
                e.amount, isIncome = false)
        }
        if (RecordKind.INCOME in kinds) incomes.filter { it.id.isNotBlank() }.forEach { i ->
            all += HistoryEntry(RecordKey(RecordKind.INCOME, i.id), i.date, i.timestamp,
                i.title.ifBlank { PersonalIncomeCategory.fromWire(i.category).label },
                PersonalIncomeCategory.entries.firstOrNull { it.wire == i.category }?.label ?: i.category,
                i.amount, isIncome = true)
        }
        return all
            .sortedWith(compareByDescending<HistoryEntry> { normalise(it.date) }.thenByDescending { it.timestamp })
            .groupBy { normalise(it.date) }
            .map { (_, entries) -> HistoryDay(entries.first().date, entries) }
    }

    /** "1405/9/3" and "1405/09/03" must sort the same way. */
    internal fun normalise(date: String): String =
        date.split('/').joinToString("/") { part -> part.trim().padStart(2, '0') }

    private fun trim(v: Double): String =
        if (v == Math.floor(v)) com.khodroyar.app.core.analytics.Analytics.formatNumber(v.toLong())
        else (Math.round(v * 10) / 10.0).toString()
}
