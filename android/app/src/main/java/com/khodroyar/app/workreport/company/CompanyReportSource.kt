package com.khodroyar.app.workreport.company

import android.content.Context
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.repo.AppRepository

/** 8.0.0: reads the app's records for one Jalali month and assembles the company statement (read-only). */
class CompanyReportSource(context: Context, private val repository: AppRepository) {
    private val payroll = repository.payrollStore

    companion object {
        fun profile(s: AppSettings) = CompanyProfile(
            companyName = s.companyName.trim(), firstName = s.userFirstName.trim(), lastName = s.userLastName.trim(),
            driverCode = s.driverCode.trim(), plate = s.vehiclePlate.trim(), vehicleType = s.vehicleName.trim(),
        )

        fun ServiceEntity.toCompany() = CompanyService(
            id = id, date = date, type = type, km = km, hours = hours, startTime = startTime, origin = origin,
            destination = destination, requestNumber = requestNumber, tollCount = tollCount, missionFood = missionFood,
            missionToll = missionToll, income = income, timestamp = timestamp, description = description,
        )

        fun monthKey(year: Int, month: Int) = "%04d/%02d".format(year, month)
    }

    fun payroll(year: Int, month: Int): PayrollSheet = payroll.load(monthKey(year, month))
    fun savePayroll(sheet: PayrollSheet) = payroll.save(sheet)

    suspend fun services(year: Int, month: Int): List<ServiceEntity> {
        val (from, to) = Jalali.monthRange(year, month)
        return repository.servicesInRangeOnce(from, to)
    }

    suspend fun build(year: Int, month: Int, sheet: PayrollSheet? = payroll(year, month)): CompanyFormDocument {
        val services = services(year, month)
        val years = services.mapNotNull { Jalali.parse(it.date)?.year }.distinct()
        val tollRates = years.associateWith { y -> repository.ratesFor(y).toll }
        return CompanyFormBuilder.fromServices(
            services.map { it.toCompany() }, year, month, profile(repository.currentSettings),
            { y -> tollRates[y]?.takeIf { it > 0.0 } }, Jalali.todayString(), sheet,
        )
    }

    /** «از تب مالی» proposals for the month (nothing is applied here). */
    suspend fun suggestions(year: Int, month: Int, doc: CompanyFormDocument): List<PayrollFinance.Suggestion> {
        val key = monthKey(year, month)
        val services = services(year, month)
        val loans = repository.loansOnce().associateBy { it.id }
        val rows = repository.loanInstallmentsOnce()
        val installments = rows.mapNotNull { r -> loans[r.loanId]?.let { PayrollFinance.Installment(it.title, r.dueDate, r.amount) } }.toMutableList()
        // Loans created before the installment table keep a plain schedule: one instalment a month after the loan date.
        val withRows = rows.map { it.loanId }.toSet()
        loans.values.filter { it.id !in withRows && it.monthlyInstallment > 0 && it.installmentsCount > 0 }.forEach { loan ->
            (1..loan.installmentsCount).forEach { i ->
                installments += PayrollFinance.Installment(loan.title, Jalali.addMonths(loan.date, i), Math.round(loan.monthlyInstallment))
            }
        }
        val incomes = repository.personalIncomesOnce().map { PayrollFinance.Income(it.date, it.category, it.title, it.amount) }
        val highway = doc.rows.takeIf { it.isNotEmpty() && it.all { r -> r.highway != null } }?.sumOf { it.highway ?: 0L }
        return PayrollFinance.suggest(key, services.sumOf { it.income }, services.size, incomes, installments, highway)
    }
}
