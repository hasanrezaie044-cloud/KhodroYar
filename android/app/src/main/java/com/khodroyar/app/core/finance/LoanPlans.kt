package com.khodroyar.app.core.finance

import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.TimeRates.jsRound
import kotlin.math.ceil
import kotlin.math.pow

/**
 * 6.8.0 (round 16): repayment plans for real Iranian bank loans.
 *
 * Before 6.8.0 every loan was «simple interest on the whole principal, equal instalments». Bank loans do not
 * work like that, so the instalments the app showed did not match the bank's table. A plan describes how the
 * bank actually collects the money:
 *
 *  - [LoanPlanKind.QARZ] قرض‌الحسنه — a کارمزد (fee, usually 4 %) instead of interest, collected
 *    • [FeeMode.YEARLY] the Central Bank pattern: the first instalment of every year (1, 13, 25, …) is that
 *      year's fee = rate % of the principal still owed at the start of the year; the other 11 instalments of the
 *      year repay principal in equal parts. (Example: 330M over 60 months → 55 × 6M principal and fees
 *      13.2M / 10.56M / 7.92M / 5.28M / 2.64M.)
 *    • [FeeMode.SPREAD] the «2400» formula: fee F = P × rate × (n + 1) / 2400 spread evenly over all instalments.
 *    • [FeeMode.FIRST] the same F collected entirely with the first instalment.
 *  - [LoanPlanKind.MURABAHA] مرابحه / ordinary bank loans: an annuity (equal instalments, PMT) at the annual rate.
 *  - [LoanPlanKind.MARRIAGE] وام ازدواج and [LoanPlanKind.CHILDBEARING] وام فرزندآوری: qard-al-hasaneh presets
 *    (4 %, yearly fee; childbearing starts after a grace period).
 *
 * On top of any plan the user can copy the bank's own figures: the first due date, the first instalment's
 * amount, the regular monthly amount and a different amount for every N-th instalment (the yearly fee
 * instalments: 13, 25, …). When any of those is set, the schedule is exactly those figures — the bank's table
 * is final.
 *
 * Storage: DB v10 has no column for this, so the plan is one marker line inside `LoanEntity.notes`
 * ([encode] / [parse]); [userNotes] strips it wherever notes are shown or edited. A loan without the marker is
 * a legacy [LoanPlanKind.SIMPLE] loan and keeps the exact pre-6.8.0 maths. Backups carry the notes, so plans
 * survive export / restore with no format change.
 */
enum class LoanPlanKind(val wire: String, val label: String) {
    SIMPLE("simple", "ساده (سود ثابت)"),
    QARZ("qarz", "قرض‌الحسنه"),
    MURABAHA("murabaha", "مرابحه / بانکی"),
    MARRIAGE("marriage", "وام ازدواج"),
    CHILDBEARING("childbearing", "وام فرزندآوری");

    /** Qard-al-hasaneh loans charge a «کارمزد», not «سود». */
    val feeBased: Boolean get() = this == QARZ || this == MARRIAGE || this == CHILDBEARING

    companion object { fun fromWire(v: String?) = entries.firstOrNull { it.wire == v } ?: SIMPLE }
}

enum class FeeMode(val wire: String, val label: String) {
    YEARLY("yearly", "سالانه (قسط اول هر سال)"),
    SPREAD("spread", "تقسیم در همهٔ اقساط"),
    FIRST("first", "همه در قسط اول");

    companion object { fun fromWire(v: String?) = entries.firstOrNull { it.wire == v } ?: YEARLY }
}

data class LoanPlan(
    val kind: LoanPlanKind = LoanPlanKind.SIMPLE,
    val feeMode: FeeMode = FeeMode.YEARLY,
    /** Months after the loan date before the first instalment is due (childbearing: 6). */
    val graceMonths: Int = 0,
    /** Explicit first due date (Jalali); blank = loan date + 1 month + [graceMonths]. */
    val firstDue: String = "",
    /** Bank figures (toman); 0 = computed from the plan. */
    val firstAmount: Long = 0,
    val regularAmount: Long = 0,
    /** Every N-th instalment after the first (N + 1, 2N + 1, …) is [periodicAmount]; 0 = none. */
    val periodicEvery: Int = 0,
    val periodicAmount: Long = 0,
) {
    val hasCustomAmounts: Boolean get() = firstAmount > 0 || regularAmount > 0 || (periodicEvery > 0 && periodicAmount > 0)
    /** A plan that changes nothing compared with a legacy loan. */
    val isLegacy: Boolean get() = this == LoanPlan()
}

/** Official presets (1405). The UI fills the form from these; every value stays editable. */
data class LoanPreset(val kind: LoanPlanKind, val label: String, val amount: Double, val months: Int, val rate: Double,
                      val feeMode: FeeMode = FeeMode.YEARLY, val graceMonths: Int = 0, val hint: String = "")

object LoanPlans {
    const val MARKER_START = "⟦loan-plan:"
    const val MARKER_END = "⟧"
    private val MARKER = Regex("""\n?⟦loan-plan:([^⟧]*)⟧""")

    /** Marriage loan 1405: 300M toman per spouse (350M when young), 120 months, 4 % yearly fee. */
    val MARRIAGE = LoanPreset(LoanPlanKind.MARRIAGE, "وام ازدواج", 300_000_000.0, 120, 4.0,
        hint = "۳۰۰ میلیون تومان برای هر زوج (مرد زیر ۲۵ یا زن زیر ۲۳ سال: ۳۵۰ میلیون)، ۱۲۰ ماهه، کارمزد ۴٪ سالانه روی مانده؛ جدول بانک ملاک است.")

    /** Childbearing loan 1405 by child order: amount (toman) and months; 4 % fee, 6-month grace. */
    val CHILDBEARING = listOf(
        LoanPreset(LoanPlanKind.CHILDBEARING, "فرزند اول", 44_000_000.0, 36, 4.0, graceMonths = 6),
        LoanPreset(LoanPlanKind.CHILDBEARING, "فرزند دوم", 88_000_000.0, 48, 4.0, graceMonths = 6),
        LoanPreset(LoanPlanKind.CHILDBEARING, "فرزند سوم", 132_000_000.0, 60, 4.0, graceMonths = 6),
        LoanPreset(LoanPlanKind.CHILDBEARING, "فرزند چهارم", 165_000_000.0, 72, 4.0, graceMonths = 6),
        LoanPreset(LoanPlanKind.CHILDBEARING, "فرزند پنجم و بعد", 220_000_000.0, 84, 4.0, graceMonths = 6),
    )
    val QARZ = LoanPreset(LoanPlanKind.QARZ, "قرض‌الحسنه", 0.0, 12, 4.0)
    /** Ordinary bank facilities: 23 % (the approved rate). */
    val MURABAHA = LoanPreset(LoanPlanKind.MURABAHA, "مرابحه / بانکی", 0.0, 36, 23.0)

    // ------------------------------------------------------------------ notes encoding

    /** A real Jalali date (month 1–12, day within the month). */
    fun validDate(value: String): Boolean {
        val d = Jalali.parse(value) ?: return false
        return d.month in 1..12 && d.day in 1..Jalali.monthLength(d.year, d.month)
    }

    /** The plan stored in [notes], or null for a legacy loan. Never throws. */
    fun parse(notes: String?): LoanPlan? {
        val body = notes?.let { MARKER.find(it)?.groupValues?.get(1) } ?: return null
        val map = body.split(';').mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) null else part.substring(0, i).trim() to part.substring(i + 1).trim()
        }.toMap()
        fun long(k: String) = map[k]?.toLongOrNull()?.coerceIn(0, 100_000_000_000) ?: 0L
        fun int(k: String, max: Int) = map[k]?.toIntOrNull()?.coerceIn(0, max) ?: 0
        val first = map["first"].orEmpty().takeIf { validDate(it) }.orEmpty()
        return LoanPlan(
            kind = LoanPlanKind.fromWire(map["kind"]),
            feeMode = FeeMode.fromWire(map["fee"]),
            graceMonths = int("grace", 60),
            firstDue = first,
            firstAmount = long("firstAmt"),
            regularAmount = long("regular"),
            periodicEvery = int("every", 120),
            periodicAmount = long("everyAmt"),
        )
    }

    /** The notes the user wrote, without the plan marker. */
    fun userNotes(notes: String?): String = notes.orEmpty().replace(MARKER, "").trimEnd()

    /** [userNotes] + the marker for [plan] (no marker for a legacy plan). */
    fun encode(userNotes: String, plan: LoanPlan?): String {
        val clean = userNotes(userNotes)
        if (plan == null || plan.isLegacy) return clean
        val body = buildList {
            add("v=1"); add("kind=${plan.kind.wire}")
            if (plan.kind.feeBased) add("fee=${plan.feeMode.wire}")
            if (plan.graceMonths > 0) add("grace=${plan.graceMonths}")
            if (plan.firstDue.isNotBlank()) add("first=${plan.firstDue}")
            if (plan.firstAmount > 0) add("firstAmt=${plan.firstAmount}")
            if (plan.regularAmount > 0) add("regular=${plan.regularAmount}")
            if (plan.periodicEvery > 0 && plan.periodicAmount > 0) { add("every=${plan.periodicEvery}"); add("everyAmt=${plan.periodicAmount}") }
        }.joinToString(";")
        val marker = "$MARKER_START$body$MARKER_END"
        return if (clean.isEmpty()) marker else "$clean\n$marker"
    }

    // ------------------------------------------------------------------ schedule maths

    /** Due date of every instalment (1-based list order). */
    fun dueDates(plan: LoanPlan, loanDate: String, count: Int): List<String> {
        val n = maxOf(1, count)
        val first = plan.firstDue.takeIf { validDate(it) } ?: Jalali.addMonths(loanDate, 1 + plan.graceMonths)
        return (0 until n).map { Jalali.addMonths(first, it) }
    }

    /** Whether instalment [index] (1-based) is one of the «every N-th» instalments (N+1, 2N+1, …). */
    fun isPeriodic(plan: LoanPlan, index: Int): Boolean =
        plan.periodicEvery > 0 && plan.periodicAmount > 0 && index > 1 && (index - 1) % plan.periodicEvery == 0

    /**
     * The amount of every instalment (toman). Computed amounts always sum exactly to [total]; bank figures
     * (custom amounts) replace the computed ones where given.
     */
    fun amounts(plan: LoanPlan, principal: Double, ratePercent: Double, count: Int): List<Long> {
        val n = maxOf(1, count)
        val p = if (principal.isFinite() && principal > 0) principal else 0.0
        val rate = if (ratePercent.isFinite() && ratePercent > 0) ratePercent else 0.0
        val base: List<Long> = when (plan.kind) {
            LoanPlanKind.SIMPLE -> equalSplit(jsRound(p * (1 + rate / 100)), n)
            LoanPlanKind.MURABAHA -> annuity(p, rate, n)
            LoanPlanKind.QARZ, LoanPlanKind.MARRIAGE, LoanPlanKind.CHILDBEARING -> when (plan.feeMode) {
                FeeMode.YEARLY -> yearlyFee(p, rate, n)
                FeeMode.SPREAD -> equalSplit(jsRound(p) + fee2400(p, rate, n), n)
                FeeMode.FIRST -> equalSplit(jsRound(p), n).toMutableList().also { it[0] += fee2400(p, rate, n) }
            }
        }
        if (!plan.hasCustomAmounts) return base
        return base.mapIndexed { i, computed ->
            val index = i + 1
            when {
                index == 1 && plan.firstAmount > 0 -> plan.firstAmount
                isPeriodic(plan, index) -> plan.periodicAmount
                index > 1 && plan.regularAmount > 0 -> plan.regularAmount
                else -> computed
            }
        }
    }

    /** Total repayable (principal + interest / fee) = the sum of [amounts]. */
    fun total(plan: LoanPlan, principal: Double, ratePercent: Double, count: Int): Long = amounts(plan, principal, ratePercent, count).sum()

    /** «2400» qard-al-hasaneh fee: P × rate × (n + 1) / 2400. */
    fun fee2400(principal: Double, ratePercent: Double, months: Int): Long =
        jsRound(principal * ratePercent * (maxOf(1, months) + 1) / 2400.0)

    /** Equal instalments; the last absorbs the rounding so the list sums to [total]. */
    fun equalSplit(total: Long, n: Int): List<Long> {
        val count = maxOf(1, n)
        val per = jsRound(total.toDouble() / count)
        return (1..count).map { if (it == count) total - per * (count - 1) else per }
    }

    /** Annuity (PMT) at [ratePercent] a year; the last instalment absorbs the rounding of the exact total. */
    fun annuity(principal: Double, ratePercent: Double, n: Int): List<Long> {
        val count = maxOf(1, n)
        if (ratePercent <= 0.0) return equalSplit(jsRound(principal), count)
        val i = ratePercent / 1200.0
        val pmt = principal * i / (1 - (1 + i).pow(-count))
        return equalSplit(jsRound(pmt * count), count)
    }

    /**
     * Central Bank qard-al-hasaneh pattern: instalments 1, 13, 25, … are the year's fee (rate % of the
     * principal owed at the start of that year); every other instalment repays principal in equal parts
     * (the last principal instalment absorbs the rounding).
     */
    fun yearlyFee(principal: Double, ratePercent: Double, n: Int): List<Long> {
        val count = maxOf(1, n)
        val total = jsRound(principal)
        if (count == 1) return listOf(total + jsRound(principal * ratePercent / 100.0))
        val feeSlots = (1..count).count { (it - 1) % 12 == 0 }
        val principalSlots = count - feeSlots
        val per = jsRound(total.toDouble() / principalSlots)
        val out = ArrayList<Long>(count)
        var repaid = 0L
        var paidSlots = 0
        for (index in 1..count) {
            if ((index - 1) % 12 == 0) {
                out += jsRound((total - repaid) * ratePercent / 100.0)
            } else {
                paidSlots += 1
                val amount = if (paidSlots == principalSlots) total - repaid else per
                repaid += amount
                out += amount
            }
        }
        return out
    }

    /** One line for details pages: «وام ازدواج · کارمزد سالانه (قسط اول هر سال) · قسط اول ۱۲٬۰۰۰٬۰۰۰ …». */
    fun describe(plan: LoanPlan): String = buildList {
        add(plan.kind.label)
        if (plan.kind.feeBased) add("کارمزد ${plan.feeMode.label}")
        if (plan.graceMonths > 0) add("${plan.graceMonths} ماه تنفس")
        if (plan.firstDue.isNotBlank()) add("اولین قسط ${plan.firstDue}")
        if (plan.firstAmount > 0) add("قسط اول ${group(plan.firstAmount)}")
        if (plan.regularAmount > 0) add("ماهانه ${group(plan.regularAmount)}")
        if (plan.periodicEvery > 0 && plan.periodicAmount > 0) add("هر ${plan.periodicEvery} قسط یک‌بار ${group(plan.periodicAmount)}")
    }.joinToString(" · ")

    private fun group(v: Long): String = "%,d".format(java.util.Locale.US, v)

    /** Years of a schedule, for UI copy («۱۰ ساله»). */
    fun years(months: Int): Int = ceil(maxOf(1, months) / 12.0).toInt()
}
