package com.khodroyar.app.core.reports

import com.khodroyar.app.data.db.FuelEntity
import com.khodroyar.app.data.db.LoanEntity
import com.khodroyar.app.data.db.LoanInstallmentEntity
import com.khodroyar.app.data.db.MaintenanceEntity
import com.khodroyar.app.data.db.PersonalExpenseEntity
import com.khodroyar.app.data.db.PersonalIncomeEntity
import com.khodroyar.app.data.db.ServiceEntity

/** A small, hand-checkable data set for the 6.1.0 report tests (Azar 1405). */
object ReportFixtures {
    val range = ReportRange("1405/09/01", "1405/09/30")
    /** Toll rate per Jalali year, as the rate table would give it. */
    val tollRate: (Int) -> Double = { year -> if (year == 1405) 40_000.0 else 30_000.0 }

    fun service(
        id: String, date: String, type: String, hours: Double, km: Double, income: Long,
        tolls: Int = 0, food: Double = 0.0, missionToll: Double = 0.0, fine: Double = 0.0, start: String = "", end: String = "",
    ) = ServiceEntity(
        id = id, date = date, type = type, carType = "tara", km = km, hours = hours, workHours = hours, startTime = start, endTime = end,
        origin = "مبارکه", destination = "اصفهان", passengers = "", requestNumber = "", tollCount = tolls,
        missionFood = food, missionToll = missionToll, missionFine = fine, income = income, timestamp = "2026-01-01T00:00:00Z",
    )

    val services = listOf(
        service("s1", "1405/09/02", "night", 7.5, 95.0, 2_812_000, tolls = 2, start = "18:10", end = "21:40"),
        service("s2", "1405/09/10", "night", 8.25, 85.0, 2_540_000, tolls = 1),
        service("s3", "1405/09/11", "fixed", 10.5, 160.0, 2_940_000),
        service("s4", "1405/09/20", "mission", 7.0, 50.0, 1_600_000, tolls = 1, food = 120_000.0, missionToll = 60_000.0, fine = 20_000.0),
        // Unknown/legacy wire value keeps its own row.
        service("s5", "1405/09/25", "legacy-x", 3.0, 10.0, 300_000),
        // Outside the range: must never be counted.
        service("s6", "1405/08/30", "night", 9.0, 100.0, 9_999_999, tolls = 5),
        service("s7", "1405/10/01", "fixed", 9.0, 100.0, 8_888_888),
    )

    val incomes = listOf(
        PersonalIncomeEntity("i1", "1405/09/05", "bonus", "پاداش آذر", 3_000_000.0, ""),
        PersonalIncomeEntity("i2", "1405/09/28", "other", "سایر", 2_100_000.0, ""),
        PersonalIncomeEntity("i3", "1405/10/02", "gift", "خارج از بازه", 7_000_000.0, ""),
    )

    val purchases = listOf(
        PersonalExpenseEntity("p1", "1405/09/25", "home", "یخچال", 28_500_000.0, ""),
        PersonalExpenseEntity("p2", "1405/09/03", "coffee", "قهوه", 150_000.0, ""),
        PersonalExpenseEntity("p3", "1405/07/03", "coffee", "خارج", 999.0, ""),
    )

    val fuels = listOf(
        FuelEntity("f1", "1405/09/23", "gov", 38.0, 570_000.0, "tara", "", station = "سپاهان"),
        FuelEntity("f2", "1405/09/29", "free", 20.0, 900_000.0, "tara", ""),
    )

    val maintenance = listOf(
        MaintenanceEntity("m1", "1405/09/18", "oil-change", "", 2_150_000.0, 150_000.0, "tara", "تعویض روغن و فیلتر", ""),
    )

    val loans = listOf(LoanEntity("L1", "وام ازدواج", 300_000_000.0, 4.0, "1404/01/10", 36, "", ""))

    val installments = listOf(
        // Paid inside the range → counted, on its paid date.
        LoanInstallmentEntity("r1", "L1", 20, 8_666_667, dueDate = "1405/08/10", paidDate = "1405/09/04"),
        // Paid, but outside the range → not counted.
        LoanInstallmentEntity("r2", "L1", 19, 8_666_667, dueDate = "1405/07/10", paidDate = "1405/07/09"),
        // Due inside the range but unpaid → not an expense.
        LoanInstallmentEntity("r3", "L1", 21, 8_666_667, dueDate = "1405/09/10", paidDate = ""),
        // Orphan row whose loan was deleted → ignored.
        LoanInstallmentEntity("r4", "GONE", 1, 1_000_000, dueDate = "1405/09/10", paidDate = "1405/09/10"),
    )

    val inRangeServices get() = services.filter { it.date >= range.from && it.date <= range.to }
}
