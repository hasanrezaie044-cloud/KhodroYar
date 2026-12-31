package com.khodroyar.app.ai

import com.khodroyar.app.core.analytics.Analytics
import com.khodroyar.app.core.analytics.DrivingPace
import com.khodroyar.app.core.analytics.MaintenanceForecast
import com.khodroyar.app.core.finance.MaintenanceType
import com.khodroyar.app.core.finance.PurchaseCategory
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.db.FuelEntity
import com.khodroyar.app.data.db.PersonalExpenseEntity
import com.khodroyar.app.data.repo.AppRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.Locale

/**
 * 7.2.0 — two read-only analysis tools for the offline assistant, computed ONLY from the existing database with the
 * SAME rules the app already shows (maintenance due + [MaintenanceForecast] pace/ETA of the Home/maintenance cards).
 * Nothing is written; the model never computes numbers itself.
 */
object InsightToolSpecs {
    val tools = listOf(
        ToolSpec("predict_maintenance", ToolKind.READ,
            "پیش‌بینی موعد سرویس‌ها (روغن، تسمه، شمع، لنت، فیلتر): کیلومتر مانده و تاریخ تقریبی بر پایهٔ کارکرد ۸ هفتهٔ اخیر"),
        ToolSpec("detect_anomalies", ToolKind.READ,
            "یافتن موارد غیرعادی: قیمت/لیتر غیرعادی سوخت، سوخت‌گیری تکراری، جهش هزینهٔ سوخت یا دسته‌های خرج نسبت به ۳ ماه قبل، خرج‌های خیلی بزرگ",
            listOf(ToolParam("year", ParamType.INT, min = 1300.0, max = 1600.0), ToolParam("month", ParamType.INT, min = 1.0, max = 12.0))),
    )
    val names = tools.map { it.name }.toSet()
}

/** Pure rules (unit-tested). */
object InsightRules {
    data class Finding(val severity: Int, val text: String)

    private fun n(v: Double) = Analytics.formatNumber(v)
    private fun median(values: List<Double>): Double = values.sorted().let { s -> if (s.isEmpty()) 0.0 else if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }

    /** Price per litre far from the median of the comparison fills (same fuel type), and exact duplicate fill-ups. */
    fun fuel(current: List<FuelEntity>, reference: List<FuelEntity>): List<Finding> {
        val out = mutableListOf<Finding>()
        val ppl = { f: FuelEntity -> if (f.liters > 0) f.total / f.liters else 0.0 }
        current.filter { it.liters > 0 && it.total > 0 }.forEach { f ->
            val peers = (reference + current).filter { it.id != f.id && it.type == f.type && it.liters > 0 && it.total > 0 }.map(ppl)
            if (peers.size >= 4) {
                val m = median(peers)
                val p = ppl(f)
                if (m > 0 && (p > m * 1.6 || p < m * 0.5)) out += Finding(2,
                    "سوخت‌گیری ${f.date} (${n(f.liters)} لیتر، ${n(f.total)} تومان): قیمت هر لیتر ${n(p)} تومان است؛ معمول شما حدود ${n(m)} تومان. احتمال اشتباه در مبلغ یا لیتر.")
            }
            if (f.liters > 120) out += Finding(2, "سوخت‌گیری ${f.date}: ${n(f.liters)} لیتر برای یک باک سواری غیرعادی است؛ عدد را بررسی کنید.")
        }
        current.groupBy { Triple(it.date, it.liters, it.total) }.filter { it.value.size > 1 }.forEach { (k, rows) ->
            out += Finding(2, "${rows.size} سوخت‌گیری یکسان در ${k.first} (${n(k.second)} لیتر، ${n(k.third)} تومان) ثبت شده؛ شاید تکراری باشد.")
        }
        return out
    }

    /** Month total vs the average of up to three earlier months (only when there is a real baseline). */
    fun jump(label: String, current: Double, previous: List<Double>): Finding? {
        val base = previous.filter { it > 0 }
        if (base.size < 2 || current <= 0) return null
        val avg = base.average()
        if (avg <= 0) return null
        val ratio = current / avg
        return when {
            ratio >= 1.5 && current - avg >= 200_000 -> Finding(1, "$label این ماه ${n(current)} تومان است؛ حدود ${String.format(Locale.US, "%.0f", (ratio - 1) * 100)}٪ بیشتر از میانگین ${base.size} ماه قبل (${n(avg)} تومان).")
            else -> null
        }
    }

    /** Single expenses much larger than this user's usual expense size. */
    fun bigExpenses(current: List<PersonalExpenseEntity>, reference: List<PersonalExpenseEntity>): List<Finding> {
        val sizes = (reference + current).map { it.amount }.filter { it > 0 }
        if (sizes.size < 8) return emptyList()
        val m = median(sizes)
        return current.filter { m > 0 && it.amount >= m * 8 && it.amount >= 1_000_000 }.sortedByDescending { it.amount }.take(3).map {
            Finding(1, "خرج ${it.date} «${it.title.take(30)}»: ${n(it.amount)} تومان؛ چند برابر خرج معمول شما (${n(m)} تومان). اگر درست است مشکلی نیست.")
        }
    }

    fun etaLine(label: String, due: Analytics.ServiceDue, pace: DrivingPace?, today: String, configured: Boolean): String {
        val rem = due.remainingKm
        return "- $label: " + when {
            !configured || rem == null -> "اطلاعات کافی نیست (کیلومتر فعلی و آخرین تعویض/موعد را در تب نگهداری ثبت کنید)"
            due.isOverdue -> "موعد گذشته (${n(-rem)} کیلومتر)؛ هرچه زودتر انجام شود"
            else -> {
                val eta = MaintenanceForecast.eta(rem, pace, today, configured)
                "${n(rem)} کیلومتر مانده" + (if (eta != null) "؛ با کارکرد فعلی حدود ${eta.days} روز دیگر (≈ ${eta.date})" else "") +
                    (if (due.isDueSoon) " — نزدیک موعد" else "")
            }
        }
    }
}

class InsightAgentTools(private val repo: AppRepository) : AgentToolRunner {
    override fun describe(call: ValidatedCall): String = call.spec.desc
    override suspend fun describeTarget(call: ValidatedCall): String? = null

    override suspend fun execute(call: ValidatedCall): ToolOutcome = try {
        when (call.spec.name) {
            "predict_maintenance" -> predict()
            "detect_anomalies" -> anomalies(call)
            else -> ToolOutcome(false, "ابزار مجاز نیست.")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ToolOutcome(false, "خواندن اطلاعات برای تحلیل انجام نشد؛ چیزی تغییر نکرد.")
    }

    private suspend fun predict(): ToolOutcome {
        val s = repo.settingsNow
        val today = Jalali.todayString()
        val pace = repo.drivingPace(today).first()
        val rates = repo.ratesFor(Jalali.currentYear())
        val types = listOf(
            MaintenanceType.OIL_CHANGE to rates.oilChangeKmInterval, MaintenanceType.TIMING_BELT to rates.timingBeltKmInterval,
            MaintenanceType.SPARK_PLUG to rates.sparkPlugKmInterval, MaintenanceType.BRAKE_PAD to rates.brakePadKmInterval,
            MaintenanceType.FUEL_FILTER to rates.fuelFilterKmInterval,
        )
        val sb = StringBuilder("پیش‌بینی سرویس‌ها (امروز $today، کیلومتر فعلی ${if (s.vehicleCurrentKm > 0) Analytics.formatNumber(s.vehicleCurrentKm) else "ثبت نشده"}):\n")
        sb.append(if (pace != null) "کارکرد میانگین: ${Analytics.formatNumber(pace.kmPerDay)} کیلومتر در روز (${pace.activeDays} روز کاری در ${pace.calendarDays} روز اخیر)\n"
            else "کارکرد ۸ هفتهٔ اخیر برای تخمین تاریخ کافی نیست؛ فقط کیلومتر مانده گزارش می‌شود.\n")
        types.forEach { (mt, interval) ->
            if (interval <= 0 && s.nextKmFor(mt.wire) <= 0) return@forEach
            val due = repo.maintenanceDue(mt.wire, mt.label, interval, s.vehicleCurrentKm, s.nextKmFor(mt.wire), s.currentKmFor(mt.wire))
            val configured = due.nextKm > 0 && (due.baseCurrentKm > 0 || s.nextKmFor(mt.wire) > 0)
            sb.append(InsightRules.etaLine(mt.label, due, pace, today, configured)).append('\n')
        }
        sb.append("(تخمین تاریخ بر پایهٔ سرویس‌های ثبت‌شده است؛ کارکرد ثبت‌نشده آن را جابه‌جا می‌کند.)")
        return ToolOutcome(true, sb.toString())
    }

    private fun p2(v: Int) = String.format(Locale.US, "%02d", v)

    private suspend fun anomalies(call: ValidatedCall): ToolOutcome {
        val y = call.int("year") ?: Jalali.currentYear()
        val m = call.int("month") ?: if (call.has("year")) 12 else Jalali.today().month
        val months = (0..3).map { back -> var yy = y; var mm = m - back; while (mm < 1) { mm += 12; yy-- }; "$yy/${p2(mm)}" }
        val fuel = months.map { repo.fuelsByPrefixOnce(it) }
        val exp = months.map { repo.personalExpenses(it).first() }
        val maint = months.map { repo.maintenancesByPrefixOnce(it) }
        val findings = mutableListOf<InsightRules.Finding>()
        findings += InsightRules.fuel(fuel[0], fuel.drop(1).flatten())
        InsightRules.jump("هزینهٔ سوخت", fuel[0].sumOf { it.total }, fuel.drop(1).map { r -> r.sumOf { it.total } })?.let(findings::add)
        InsightRules.jump("هزینهٔ تعمیر و سرویس خودرو", maint[0].sumOf { it.cost }, maint.drop(1).map { r -> r.sumOf { it.cost } })?.let(findings::add)
        PurchaseCategory.entries.forEach { cat ->
            val per = exp.map { r -> r.filter { PurchaseCategory.fromWire(it.category) == cat }.sumOf { it.amount } }
            InsightRules.jump("خرج «${cat.label}»", per[0], per.drop(1))?.let(findings::add)
        }
        findings += InsightRules.bigExpenses(exp[0], exp.drop(1).flatten())
        val label = "ماه ${Jalali.monthName(months[0].substringAfter('/').toInt())} ${months[0].substringBefore('/')}"
        if (findings.isEmpty()) return ToolOutcome(true, "در $label مورد غیرعادی در سوخت، تعمیرات و خرج‌ها پیدا نشد (مقایسه با ۳ ماه قبل).")
        return ToolOutcome(true, "موارد قابل‌توجه $label (فقط هشدار؛ چیزی تغییر نکرد):\n" +
            findings.sortedByDescending { it.severity }.take(8).joinToString("\n") { "- " + it.text })
    }
}
