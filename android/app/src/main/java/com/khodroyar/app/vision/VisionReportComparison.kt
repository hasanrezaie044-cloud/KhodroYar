package com.khodroyar.app.vision

import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.text.PersianInput
import java.math.BigDecimal

/**
 * Report ↔ app comparison of the offline reader (pure; unit-tested). Independent of the FastOCR
 * comparison, which is unchanged. Four groups: in both, report-only, app-only, conflict.
 *
 * Matching is fuzzy but explainable: same Jalali date is required; kilometres, start time and the route
 * (origin/destination text similarity) add evidence. A pair accepted on partial evidence is marked
 * "suspicious" with its reasons. Nothing is written here — the UI inserts/edits only after confirmation
 * and never deletes or overwrites by itself.
 */
object VisionReportComparison {
    data class AppService(val id: String, val date: String, val startTime: String, val km: Double,
        val origin: String, val destination: String, val label: String)

    enum class Group(val labelFa: String) {
        BOTH("در هر دو"), REPORT_ONLY("فقط در گزارش"), APP_ONLY("فقط در برنامه"), CONFLICT("مغایرت")
    }

    data class Item(
        val group: Group,
        val row: ReportRowRead?,
        val app: AppService?,
        val score: Double,
        val suspicious: Boolean,
        val reasons: List<String>,
    )

    data class Result(val items: List<Item>, val start: String, val end: String) {
        fun count(g: Group) = items.count { it.group == g }
    }

    const val KM_TOLERANCE_ABS = 1.0
    const val KM_TOLERANCE_REL = 0.03
    const val TIME_TOLERANCE_MIN = 30

    fun compare(rows: List<ReportRowRead>, app: List<AppService>): Result {
        val dated = rows.filter { PersianInput.date(it.date) != null }
        val dates = dated.mapNotNull { PersianInput.date(it.date) }
        val start = dates.minOrNull().orEmpty(); val end = dates.maxOrNull().orEmpty()
        val pool = app.filter { start.isNotEmpty() && it.date in start..end }.toMutableList()
        val items = mutableListOf<Item>()

        // Rows without a valid date cannot be matched safely: report-only, flagged.
        rows.filter { PersianInput.date(it.date) == null }.forEach {
            items += Item(Group.REPORT_ONLY, it, null, 0.0, true, listOf("تاریخ ردیف خوانا/معتبر نیست؛ تطبیق انجام نشد"))
        }

        // Greedy best-first assignment over all candidate pairs (deterministic order).
        data class Pair(val row: ReportRowRead, val app: AppService, val score: Double, val kmOk: Boolean?, val reasons: List<String>)
        val pairs = mutableListOf<Pair>()
        for (r in dated) {
            val d = PersianInput.date(r.date)!!
            for (a in pool) {
                if (a.date != d) continue
                val (score, kmOk, reasons) = score(r, a)
                pairs += Pair(r, a, score, kmOk, reasons)
            }
        }
        val usedRows = HashSet<Int>(); val usedApp = HashSet<String>()
        for (p in pairs.sortedWith(compareByDescending<Pair> { it.score }.thenBy { it.row.index }.thenBy { it.app.id })) {
            if (p.row.index in usedRows || p.app.id in usedApp) continue
            if (p.score < 0.35) continue
            usedRows += p.row.index; usedApp += p.app.id
            val conflict = p.kmOk == false
            val suspicious = !conflict && (p.score < 0.85 || p.row.needsReview)
            items += Item(if (conflict) Group.CONFLICT else Group.BOTH, p.row, p.app, p.score, suspicious || conflict, p.reasons)
        }
        dated.filter { it.index !in usedRows }.forEach { r ->
            val sameDay = pool.count { it.date == PersianInput.date(r.date) && it.id !in usedApp }
            items += Item(Group.REPORT_ONLY, r, null, 0.0, sameDay > 0,
                if (sameDay > 0) listOf("در همان روز $sameDay سرویس دیگر هست که با هیچ ردیف جفت نشد؛ بررسی کنید") else emptyList())
        }
        pool.filter { it.id !in usedApp }.forEach { items += Item(Group.APP_ONLY, null, it, 0.0, false, emptyList()) }
        val order = compareBy<Item>({ it.row?.date ?: it.app?.date.orEmpty() }, { it.row?.index ?: Int.MAX_VALUE }, { it.app?.id.orEmpty() })
        return Result(items.sortedWith(order), start, end)
    }

    /** Score in 0..1 (+ km verdict, null = not comparable) with human-readable reasons. */
    internal fun score(r: ReportRowRead, a: AppService): Triple<Double, Boolean?, List<String>> {
        val reasons = mutableListOf<String>()
        var score = 0.35 // same day
        var weight = 0.35
        val km = r.km
        var kmOk: Boolean? = null
        if (km != null && a.km > 0) {
            val diff = (km - BigDecimal.valueOf(a.km)).abs().toDouble()
            val tol = maxOf(KM_TOLERANCE_ABS, a.km * KM_TOLERANCE_REL)
            weight += 0.35
            kmOk = diff <= tol
            if (diff < 1e-6) score += 0.35
            else if (kmOk) { score += 0.25; reasons += "کیلومتر نزدیک ولی نابرابر (${PersianInput.display(km)} / ${PersianInput.display(BigDecimal.valueOf(a.km))})" }
            else reasons += "اختلاف کیلومتر: گزارش ${PersianInput.display(km)}، برنامه ${PersianInput.display(BigDecimal.valueOf(a.km))}"
        } else reasons += "کیلومتر یکی از دو طرف خالی است"
        val rt = minutes(r.value(ReportField.TIME)); val at = minutes(a.startTime)
        if (rt != null && at != null) {
            weight += 0.15
            val d = kotlin.math.abs(rt - at)
            if (d <= 5) score += 0.15
            else if (d <= TIME_TOLERANCE_MIN) { score += 0.08; reasons += "ساعت ${d} دقیقه فرق دارد" }
            else reasons += "ساعت متفاوت (${r.value(ReportField.TIME)} / ${a.startTime})"
        }
        val ro = r.value(ReportField.ORIGIN); val rd = r.value(ReportField.DESTINATION)
        if ((ro.isNotEmpty() || rd.isNotEmpty()) && (a.origin.isNotEmpty() || a.destination.isNotEmpty())) {
            weight += 0.15
            val sim = (similarity(ro, a.origin) + similarity(rd, a.destination)) / 2
            score += 0.15 * sim
            if (sim < 0.6) reasons += "مسیر شبیه نیست"
        }
        return Triple((score / weight).coerceIn(0.0, 1.0), kmOk, reasons)
    }

    internal fun minutes(t: String): Int? {
        val m = Regex("^([0-9]{1,2}):([0-9]{2})$").find(PersianInput.latin(t).trim()) ?: return null
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) h * 60 + min else null
    }

    /** Normalised Levenshtein similarity of two place names (spaces/ZWNJ/Arabic letters ignored). */
    internal fun similarity(a: String, b: String): Double {
        val x = PersianInput.latin(a).replace(Regex("[\\s\\u200c\\-_.]+"), ""); val y = PersianInput.latin(b).replace(Regex("[\\s\\u200c\\-_.]+"), "")
        if (x.isEmpty() && y.isEmpty()) return 1.0
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        if (x.contains(y) || y.contains(x)) return 0.9
        val dp = IntArray(y.length + 1) { it }
        for (i in 1..x.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..y.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (x[i - 1] == y[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return 1.0 - dp[y.length].toDouble() / maxOf(x.length, y.length)
    }

    @Suppress("unused") private fun valid(date: String) = Jalali.parse(date) != null
}
