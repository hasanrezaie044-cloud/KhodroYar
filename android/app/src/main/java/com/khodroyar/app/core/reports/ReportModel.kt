package com.khodroyar.app.core.reports

import com.khodroyar.app.core.finance.MaintenanceType
import com.khodroyar.app.core.finance.PersonalIncomeCategory
import com.khodroyar.app.core.finance.PurchaseCategory
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.FuelType
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.data.db.FuelEntity
import com.khodroyar.app.data.db.LoanEntity
import com.khodroyar.app.data.db.LoanInstallmentEntity
import com.khodroyar.app.data.db.MaintenanceEntity
import com.khodroyar.app.data.db.PersonalExpenseEntity
import com.khodroyar.app.data.db.PersonalIncomeEntity
import com.khodroyar.app.data.db.ServiceEntity

/**
 * 6.1.0 report engine: one pure model feeds the Reports tab, the PDF and the XLSX export, so
 * the three can never disagree.
 *
 * Rules (all read-only, no record is ever modified):
 *  - Service income is the stored `income` of each service; nothing is recalculated.
 *  - Working hours are the stored manual `hours` value.
 *  - «جانبی» (additional amounts) are the only expenses genuinely linked to a service: tolls
 *    (`tollCount × toll rate of the service's year`) and, for mission services, the stored
 *    mission food/toll/fine. IncomeCalculator already adds exactly these to the service income, so
 *    they are shown for information and never added to the expense total (no double counting).
 *  - Fuel, repairs and purchases have no link to a service type in the database and are never
 *    assigned or estimated per type.
 *  - Loan installments count only when actually paid (`paidDate` inside the range); unpaid
 *    scheduled installments are not expenses.
 */
data class ReportRange(val from: String, val to: String) {
    operator fun contains(date: String): Boolean = date.isNotBlank() && date >= from && date <= to
}

/* ------------------------------------------------------------------ services */

data class ServiceLine(val service: ServiceEntity, val tollAmount: Double, val missionAmount: Double) {
    val extras: Double get() = tollAmount + missionAmount
}

data class TypeGroup(
    val wire: String,
    val label: String,
    val count: Int,
    val hours: Double,
    val km: Double,
    val income: Long,
    val tollCount: Int,
    val tollAmount: Double,
    val missionAmount: Double,
    val lines: List<ServiceLine>,
) {
    val extras: Double get() = tollAmount + missionAmount
}

/** One selectable filter value with the number of records it covers in the current range. */
data class FilterOption(val key: String, val label: String, val count: Int)

data class ServicesReport(
    val range: ReportRange,
    /** null = all types. */
    val types: Set<String>?,
    /** Highest income first. */
    val groups: List<TypeGroup>,
    val total: TypeGroup,
    /** Every type that has records in the range (before the type filter), most records first. */
    val options: List<FilterOption>,
)

/* ------------------------------------------------------------ income/expense */

data class MoneyLine(
    val id: String,
    val date: String,
    /** "service:<wire>", "personal:<category>", "purchase:<category>", "installment", "fuel", "maintenance:<type>". */
    val groupKey: String,
    val groupLabel: String,
    /** Top-level kind label: «درآمد سرویس», «درآمد شخصی», «خرید شخصی», «اقساط وام», «سوخت», «تعمیرات و نگهداری». */
    val kindLabel: String,
    val title: String,
    val detail: String,
    val amount: Double,
    val hours: Double = 0.0,
    val km: Double = 0.0,
    val service: ServiceEntity? = null,
)

data class MoneyGroup(val key: String, val label: String, val kindLabel: String, val count: Int, val amount: Double, val lines: List<MoneyLine>)

data class Bucket(val label: String, val from: String, val to: String, val amount: Double)

data class IncomeReport(
    val range: ReportRange,
    val filter: String?,
    val groups: List<MoneyGroup>,
    val serviceTotal: Double,
    val personalTotal: Double,
    val lines: List<MoneyLine>,
    val buckets: List<Bucket>,
    val options: List<FilterOption>,
) {
    val total: Double get() = serviceTotal + personalTotal
}

enum class ExpenseCategory(val key: String, val label: String) {
    PURCHASE("purchase", "خرید شخصی"),
    INSTALLMENT("installment", "اقساط وام"),
    FUEL("fuel", "سوخت"),
    MAINTENANCE("maintenance", "تعمیرات و نگهداری"),
}

data class ExpenseReport(
    val range: ReportRange,
    val filter: String?,
    /** Category level (خرید شخصی، اقساط، سوخت، تعمیرات), highest first. */
    val groups: List<MoneyGroup>,
    /** Sub-groups: purchase categories and maintenance types, highest first. */
    val subGroups: List<MoneyGroup>,
    val lines: List<MoneyLine>,
    val buckets: List<Bucket>,
    /** Expenses recorded inside services (tolls/mission), per type; already inside service income. */
    val serviceLinked: List<TypeGroup>,
    val options: List<FilterOption>,
) {
    val total: Double get() = groups.sumOf { it.amount }
    val serviceLinkedTotal: Double get() = serviceLinked.sumOf { it.extras }
}

object ReportBuilder {

    const val ALL_SERVICES = "service"
    const val ALL_PERSONAL = "personal"

    fun typeLabel(wire: String): String = ServiceType.fromWireOrNull(wire)?.label ?: wire.ifBlank { "نامشخص" }

    fun line(s: ServiceEntity, tollRate: (Int) -> Double): ServiceLine {
        val year = Jalali.parse(s.date)?.year ?: 0
        val toll = if (s.tollCount > 0) s.tollCount * tollRate(year).let { if (it.isFinite()) it else 0.0 } else 0.0
        val mission = if (s.type == ServiceType.MISSION.wire) s.missionFood + s.missionToll + s.missionFine else 0.0
        return ServiceLine(s, toll, mission)
    }

    private fun group(wire: String, label: String, lines: List<ServiceLine>) = TypeGroup(
        wire = wire, label = label, count = lines.size,
        hours = lines.sumOf { it.service.hours }, km = lines.sumOf { it.service.km },
        income = lines.sumOf { it.service.income }, tollCount = lines.sumOf { it.service.tollCount },
        tollAmount = lines.sumOf { it.tollAmount }, missionAmount = lines.sumOf { it.missionAmount },
        lines = lines,
    )

    private fun sortedServices(list: List<ServiceEntity>) =
        list.sortedWith(compareByDescending<ServiceEntity> { it.date }.thenByDescending { it.startTime }.thenBy { it.id })

    fun services(all: List<ServiceEntity>, range: ReportRange, types: Set<String>?, tollRate: (Int) -> Double): ServicesReport {
        val inRange = all.filter { it.date in range }
        val options = inRange.groupBy { it.type }.map { (wire, list) -> FilterOption(wire, typeLabel(wire), list.size) }
            .sortedWith(compareByDescending<FilterOption> { it.count }.thenBy { it.label })
        val chosen = sortedServices(inRange.filter { types == null || it.type in types }).map { line(it, tollRate) }
        val groups = chosen.groupBy { it.service.type }.map { (wire, lines) -> group(wire, typeLabel(wire), lines) }
            .sortedWith(compareByDescending<TypeGroup> { it.income }.thenBy { it.label })
        return ServicesReport(range, types, groups, group("__total__", "جمع کل", chosen), options)
    }

    private fun serviceIncomeLine(l: ServiceLine): MoneyLine {
        val s = l.service
        val route = listOf(s.origin, s.destination).filter { it.isNotBlank() }.joinToString(" ← ")
        return MoneyLine(
            id = s.id, date = s.date, groupKey = "service:${s.type}", groupLabel = typeLabel(s.type), kindLabel = "درآمد سرویس",
            title = typeLabel(s.type), detail = route, amount = s.income.toDouble(), hours = s.hours, km = s.km, service = s,
        )
    }

    private fun personalIncomeLine(p: PersonalIncomeEntity): MoneyLine {
        val label = PersonalIncomeCategory.fromWire(p.category).label
        return MoneyLine(
            id = p.id, date = p.date, groupKey = "personal:${p.category}", groupLabel = "$label (درآمد شخصی)", kindLabel = "درآمد شخصی",
            title = label, detail = p.title, amount = p.amount,
        )
    }

    private fun groupsOf(lines: List<MoneyLine>): List<MoneyGroup> =
        lines.groupBy { it.groupKey }.map { (key, list) ->
            MoneyGroup(key, list.first().groupLabel, list.first().kindLabel, list.size, list.sumOf { it.amount }, list)
        }.sortedWith(compareByDescending<MoneyGroup> { it.amount }.thenBy { it.label })

    private fun matches(filter: String?, key: String): Boolean =
        filter == null || key == filter || key.startsWith("$filter:")

    fun income(
        services: List<ServiceEntity>, personal: List<PersonalIncomeEntity>, range: ReportRange, filter: String?,
        tollRate: (Int) -> Double,
    ): IncomeReport {
        val all = sortedServices(services.filter { it.date in range }).map { serviceIncomeLine(line(it, tollRate)) } +
            personal.filter { it.date in range }.map { personalIncomeLine(it) }
        val serviceCount = all.count { it.groupKey.startsWith("service:") }
        val personalCount = all.size - serviceCount
        val options = buildList {
            if (serviceCount > 0) add(FilterOption(ALL_SERVICES, "درآمد سرویس", serviceCount))
            if (personalCount > 0) add(FilterOption(ALL_PERSONAL, "درآمد شخصی", personalCount))
            groupsOf(all).forEach { add(FilterOption(it.key, it.label, it.count)) }
        }
        val chosen = all.filter { matches(filter, it.groupKey) }.sortedWith(compareByDescending<MoneyLine> { it.date }.thenBy { it.id })
        return IncomeReport(
            range = range, filter = filter, groups = groupsOf(chosen),
            serviceTotal = chosen.filter { it.groupKey.startsWith("service:") }.sumOf { it.amount },
            personalTotal = chosen.filter { it.groupKey.startsWith("personal:") }.sumOf { it.amount },
            lines = chosen, buckets = buckets(range, chosen), options = options,
        )
    }

    /** Paid installments in range only; loans without stored installment rows contribute nothing. */
    fun paidInstallments(loans: List<LoanEntity>, rows: List<LoanInstallmentEntity>, range: ReportRange): List<MoneyLine> {
        val byId = loans.associateBy { it.id }
        return rows.filter { it.paidDate.isNotBlank() && it.paidDate in range && byId.containsKey(it.loanId) }.map { row ->
            val loan = byId.getValue(row.loanId)
            val count = maxOf(loan.installmentsCount, rows.count { it.loanId == row.loanId })
            MoneyLine(
                id = row.id, date = row.paidDate, groupKey = ExpenseCategory.INSTALLMENT.key, groupLabel = ExpenseCategory.INSTALLMENT.label,
                kindLabel = ExpenseCategory.INSTALLMENT.label, title = loan.title.ifBlank { "وام" },
                detail = "قسط ${row.number} از $count  |  سررسید ${row.dueDate}", amount = row.amount.toDouble(),
            )
        }
    }

    fun expenses(
        purchases: List<PersonalExpenseEntity>, fuels: List<FuelEntity>, maintenance: List<MaintenanceEntity>,
        loans: List<LoanEntity>, installments: List<LoanInstallmentEntity>, services: List<ServiceEntity>,
        range: ReportRange, filter: String?, tollRate: (Int) -> Double,
    ): ExpenseReport {
        val purchaseLines = purchases.filter { it.date in range }.map { p ->
            val label = PurchaseCategory.fromWire(p.category).label
            MoneyLine(p.id, p.date, "purchase:${p.category}", label, ExpenseCategory.PURCHASE.label, label,
                listOf(p.title, p.notes).filter { it.isNotBlank() }.joinToString("  |  "), p.amount, km = p.km)
        }
        val fuelLines = fuels.filter { it.date in range }.map { f ->
            val label = FuelType.fromWire(f.type).label
            val liters = if (f.liters > 0) "${trim(f.liters)} لیتر" else ""
            MoneyLine(f.id, f.date, ExpenseCategory.FUEL.key, ExpenseCategory.FUEL.label, ExpenseCategory.FUEL.label, label,
                listOf(liters, f.station).filter { it.isNotBlank() }.joinToString("  |  "), f.total, km = f.km)
        }
        val maintenanceLines = maintenance.filter { it.date in range }.map { m ->
            val label = m.typeText.ifBlank { MaintenanceType.fromWire(m.type).label }
            MoneyLine(m.id, m.date, "maintenance:${m.type}", label, ExpenseCategory.MAINTENANCE.label, label,
                listOf(m.description, if (m.km > 0) "${trim(m.km)} کم" else "").filter { it.isNotBlank() }.joinToString("  |  "), m.cost, km = m.km)
        }
        val installmentLines = paidInstallments(loans, installments, range)
        val all = purchaseLines + installmentLines + fuelLines + maintenanceLines

        val categoryOf: (MoneyLine) -> ExpenseCategory = { l -> ExpenseCategory.entries.first { l.groupKey == it.key || l.groupKey.startsWith(it.key + ":") } }
        val options = buildList {
            ExpenseCategory.entries.forEach { c -> all.count { categoryOf(it) == c }.takeIf { it > 0 }?.let { add(FilterOption(c.key, c.label, it)) } }
            groupsOf(purchaseLines).forEach { add(FilterOption(it.key, it.label, it.count)) }
        }
        val chosen = all.filter { matches(filter, it.groupKey) }.sortedWith(compareByDescending<MoneyLine> { it.date }.thenBy { it.id })
        val groups = chosen.groupBy(categoryOf).map { (c, list) -> MoneyGroup(c.key, c.label, c.label, list.size, list.sumOf { it.amount }, list) }
            .sortedWith(compareByDescending<MoneyGroup> { it.amount }.thenBy { it.label })
        val subGroups = groupsOf(chosen.filter { it.groupKey.contains(':') })
        val linked = ReportBuilder.services(services, range, null, tollRate).groups.filter { it.extras > 0 }
        return ExpenseReport(range, filter, groups, subGroups, chosen, buckets(range, chosen), linked, options)
    }

    /**
     * Date buckets for the «بر اساس تاریخ» chart: 7-day slices for ranges up to 62 days,
     * calendar months up to two years, otherwise calendar years. Labels are Persian-ready strings.
     */
    fun buckets(range: ReportRange, lines: List<MoneyLine>): List<Bucket> {
        if (Jalali.parse(range.from) == null || Jalali.parse(range.to) == null || range.to < range.from) return emptyList()
        val days = Jalali.daysBetween(range.from, range.to) + 1
        val slices = mutableListOf<Triple<String, String, String>>()
        when {
            days <= 62 -> {
                var start = range.from
                while (start <= range.to) {
                    val end = minOf(Jalali.addDays(start, 6), range.to)
                    val a = Jalali.parse(start)!!; val b = Jalali.parse(end)!!
                    val label = if (a.month == b.month) "${a.day} تا ${b.day}" else "${a.day} ${Jalali.monthName(a.month)} تا ${b.day} ${Jalali.monthName(b.month)}"
                    slices += Triple(label, start, end)
                    start = Jalali.addDays(end, 1)
                }
            }
            days <= 731 -> {
                var ymd = Jalali.parse(range.from)!!
                while (true) {
                    val (ms, me) = Jalali.monthRange(ymd.year, ymd.month)
                    slices += Triple("${Jalali.monthName(ymd.month)} ${ymd.year}", maxOf(ms, range.from), minOf(me, range.to))
                    if (me >= range.to) break
                    ymd = Jalali.parse(Jalali.addDays(me, 1))!!
                }
            }
            else -> {
                val y0 = Jalali.parse(range.from)!!.year; val y1 = Jalali.parse(range.to)!!.year
                for (y in y0..y1) {
                    val ys = Jalali.format(y, 1, 1); val ye = Jalali.format(y, 12, Jalali.monthLength(y, 12))
                    slices += Triple("$y", maxOf(ys, range.from), minOf(ye, range.to))
                }
            }
        }
        return slices.map { (label, a, b) -> Bucket(label, a, b, lines.filter { it.date >= a && it.date <= b }.sumOf { it.amount }) }
    }

    /** «8.25» / «8» — manual hours keep up to two decimals. */
    fun trim(v: Double): String {
        if (!v.isFinite()) return "0"
        val r = Math.round(v * 100.0) / 100.0
        return if (r == Math.floor(r)) r.toLong().toString() else r.toString()
    }
}
