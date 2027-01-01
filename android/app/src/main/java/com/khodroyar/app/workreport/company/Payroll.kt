package com.khodroyar.app.workreport.company

/**
 * 8.0.0: the payroll lines printed under the table of «صورت حساب کارکرد». The app has no payroll of its own, so each
 * value is either typed by the user or taken — only when the user asks — from the finance records
 * (owner's answer, round 8.0). The three sums are computed exactly like the company's sheet:
 *   جمع نا خالص = حقوق + پاداش + معوقه   (the Mordad sheet: ۹۹۹٬۳۱۸٬۵۹۶ with «ع بزرگراه» printed beside, not added)
 *   جمع کسور   = the eleven deductions  (۱٬۷۹۰٬۰۰۰ + ۲۵٬۹۰۹٬۴۳۴ = ۲۷٬۶۹۹٬۴۳۴)
 *   خالص دریافتی = جمع نا خالص − جمع کسور (۹۹۹٬۳۱۸٬۵۹۶ − ۲۷٬۶۹۹٬۴۳۴ = ۹۷۱٬۶۱۹٬۱۶۲)
 */
enum class PayrollField(val key: String, val label: String, val kind: Kind) {
    SALARY("salary", "حقوق", Kind.EARNING),
    BONUS("bonus", "پاداش", Kind.EARNING),
    ARREARS("arrears", "معوقه", Kind.EARNING),
    HIGHWAY("highway", "ع بزرگراه", Kind.INFO),
    GROSS("gross", "جمع نا خالص", Kind.COMPUTED),
    LOAN_FUND("loanFund", "وام صندوق", Kind.DEDUCTION),
    LOAN_NATIONAL("loanNational", "وام ملی", Kind.DEDUCTION),
    COOP("coop", "تعاونی", Kind.DEDUCTION),
    HEALTH("health", "بیمه تکمیل درمان", Kind.DEDUCTION),
    OTHER("other", "سایرکسور", Kind.DEDUCTION),
    CAR_INSURANCE("carInsurance", "بیمه خودرو", Kind.DEDUCTION),
    SAVINGS("savings", "پس انداز", Kind.DEDUCTION),
    FINE("fine", "جریمه", Kind.DEDUCTION),
    INSURANCE("insurance", "بیمه", Kind.DEDUCTION),
    ADVANCE("advance", "علی الحساب", Kind.DEDUCTION),
    INSURANCE_SHORT("insuranceShort", "کسربیمه", Kind.DEDUCTION),
    DEDUCTIONS("deductions", "جمع کسور", Kind.COMPUTED),
    NET("net", "خالص دریافتی", Kind.COMPUTED),
    ;

    enum class Kind { EARNING, INFO, DEDUCTION, COMPUTED }

    val editable: Boolean get() = kind != Kind.COMPUTED

    companion object {
        fun fromKey(k: String): PayrollField? = entries.firstOrNull { it.key == k }
        val EARNINGS = listOf(SALARY, BONUS, ARREARS)
        val DEDUCTION_FIELDS = entries.filter { it.kind == Kind.DEDUCTION }

        /** The printed arrangement: four lines of five slots, right to left (null = empty slot), as on the sheet. */
        val GRID: List<List<PayrollField?>> = listOf(
            listOf(SALARY, BONUS, ARREARS, HIGHWAY, GROSS),
            listOf(LOAN_FUND, LOAN_NATIONAL, COOP, HEALTH, OTHER),
            listOf(CAR_INSURANCE, SAVINGS, FINE, INSURANCE, ADVANCE),
            listOf(INSURANCE_SHORT, null, DEDUCTIONS, null, NET),
        )
    }
}

enum class PayrollSource(val key: String, val label: String) {
    MANUAL("manual", "دستی"),
    FINANCE("finance", "از مالی"),
    TABLE("table", "از جدول همین ماه");

    companion object { fun fromKey(k: String?): PayrollSource = entries.firstOrNull { it.key == k } ?: MANUAL }
}

data class PayrollEntry(val amount: Long, val source: PayrollSource = PayrollSource.MANUAL, val detail: String = "")

/** The user's payroll lines of one month («YYYY/MM»). A field that was never entered is absent (printed empty). */
data class PayrollSheet(val month: String, val entries: Map<PayrollField, PayrollEntry> = emptyMap()) {
    fun amount(f: PayrollField): Long? = when (f) {
        PayrollField.GROSS -> gross
        PayrollField.DEDUCTIONS -> deductions
        PayrollField.NET -> net
        else -> entries[f]?.amount
    }

    /** null while none of حقوق / پاداش / معوقه was entered. */
    val gross: Long? get() = PayrollField.EARNINGS.mapNotNull { entries[it]?.amount }.takeIf { it.isNotEmpty() }?.sum()
    val deductions: Long? get() = PayrollField.DEDUCTION_FIELDS.mapNotNull { entries[it]?.amount }.takeIf { it.isNotEmpty() }?.sum()
    val net: Long? get() = if (gross == null && deductions == null) null else (gross ?: 0L) - (deductions ?: 0L)
    val isEmpty: Boolean get() = entries.isEmpty()

    fun with(f: PayrollField, entry: PayrollEntry?): PayrollSheet {
        require(f.editable) { "${f.label} is computed" }
        return copy(entries = if (entry == null) entries - f else entries + (f to entry))
    }
}

/**
 * «از تب مالی»: proposals for the payroll lines built only from records that exist in the app. Nothing is applied
 * until the user taps it; every proposal says which records it adds up.
 */
object PayrollFinance {
    data class Income(val date: String, val category: String, val title: String, val amount: Double)
    data class Installment(val loanTitle: String, val dueDate: String, val amount: Long)
    data class Suggestion(val field: PayrollField, val amount: Long, val source: PayrollSource, val detail: String)

    fun suggest(
        month: String,
        serviceIncome: Long,
        serviceCount: Int,
        incomes: List<Income>,
        installments: List<Installment>,
        highwayFromTable: Long?,
    ): List<Suggestion> {
        val out = mutableListOf<Suggestion>()
        fun inMonth(date: String) = date.startsWith("$month/")
        if (serviceCount > 0) out += Suggestion(PayrollField.SALARY, serviceIncome, PayrollSource.FINANCE,
            "درآمد ثبت‌شدهٔ $serviceCount سرویس این ماه")
        val bonus = incomes.filter { inMonth(it.date) && it.category == "bonus" }
        if (bonus.isNotEmpty()) out += Suggestion(PayrollField.BONUS, bonus.sumOf { Math.round(it.amount) }, PayrollSource.FINANCE,
            "${bonus.size} درآمد «پاداش» در مالی")
        if (highwayFromTable != null) out += Suggestion(PayrollField.HIGHWAY, highwayFromTable, PayrollSource.TABLE,
            "جمع ستون «عوارض برزگراه»")
        val due = installments.filter { inMonth(it.dueDate) }
        fun loans(field: PayrollField, pick: (String) -> Boolean) {
            val hit = due.filter { pick(it.loanTitle) }
            if (hit.isNotEmpty()) out += Suggestion(field, hit.sumOf { it.amount }, PayrollSource.FINANCE,
                "قسط " + hit.map { it.loanTitle.ifBlank { "وام" } }.distinct().joinToString("، "))
        }
        fun norm(t: String) = t.replace("\u200c", "").replace(" ", "")
        val fund: (String) -> Boolean = { norm(it).contains("صندوق") }
        val national: (String) -> Boolean = { !fund(it) && norm(it).contains("ملی") }
        val coop: (String) -> Boolean = { !fund(it) && !national(it) && norm(it).contains("تعاون") }
        loans(PayrollField.LOAN_FUND, fund)
        loans(PayrollField.LOAN_NATIONAL, national)
        loans(PayrollField.COOP, coop)
        loans(PayrollField.OTHER) { !fund(it) && !national(it) && !coop(it) }
        return out
    }
}
