package com.khodroyar.app.vision

import com.khodroyar.app.core.text.PersianInput
import java.math.BigDecimal

/** Normalised cell rectangle on the prepared page (0..1, left/top/right/bottom). */
data class CellBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** What a column holds. [OTHER] keeps any additional column the form really has, under its printed title. */
enum class ReportField(val labelFa: String) {
    ROW("ردیف"), DATE("تاریخ"), TIME("ساعت"), VEHICLE("خودرو"), KM("کیلومتر"), ORIGIN("مبدأ"), DESTINATION("مقصد"),
    SERVICE_TYPE("نوع سرویس"), DRIVER("راننده"), AMOUNT("مبلغ"),
    /** 7.0.2: a NUMBER of hours (e.g. «ساعات در اختیار» = 9), not a clock time; 7.0.0 mapped it to TIME. */
    HOURS("ساعات"),
    OTHER("سایر");

    companion object {
        private fun norm(s: String) = PersianInput.latin(s).replace(Regex("[\\s\\u200c._:\\-]+"), "").replace('أ', 'ا').replace('آ', 'ا')
        /**
         * 7.0.2: an [OTHER] column whose printed title says it holds a number (tolls, hotel, food, serial, count…).
         * Used only to flag a non-number there (e.g. a date) for review — the value itself is kept as read.
         */
        fun expectsNumber(field: ReportField, title: String): Boolean {
            if (field in setOf(ROW, KM, AMOUNT, HOURS)) return true
            if (field != OTHER) return false
            val t = norm(title)
            return NUMBER_WORDS.any { it in t } || tokens(title).any { tok -> NUMBER_WORDS.any { w -> w.length >= 4 && close(tok, w) } }
        }

        private val NUMBER_WORDS = listOf("عوارض", "هتل", "غذا", "سری", "سريال", "سریال", "تعداد", "مبلغ", "هزینه", "کرایه", "ریال", "تومان")

        /**
         * 7.0.4: printed titles as the model may misspell them. On the real Sepahan page the model wrote «ریف» for «ردیف»
         * (so the row column became OTHER) and «عوارض برزکرها» for «عوارض بزرگراه». Order matters on ties (ساعات before ساعت).
         */
        private val ALIASES: List<Pair<ReportField, String>> = listOf(
            ROW to "ردیف", DATE to "تاریخ", ORIGIN to "مبدا", DESTINATION to "مقصد",
            KM to "کیلومتر", KM to "کارکرد", KM to "مسافت", HOURS to "ساعات", HOURS to "دراختیار", TIME to "ساعت",
            AMOUNT to "مبلغ", AMOUNT to "کرایه", AMOUNT to "هزینه", DRIVER to "راننده", VEHICLE to "خودرو", VEHICLE to "پلاک",
        )

        private fun tokens(title: String): List<String> =
            PersianInput.latin(title).split(Regex("[\\s\\u200c._:\\-]+")).map(::norm).filter { it.isNotEmpty() }

        /** Edit distance ≤ 1 for words up to 5 letters, ≤ 2 for longer ones (never for words under 4 letters). */
        internal fun close(a: String, b: String): Boolean {
            if (b.length < 4) return false
            val limit = if (b.length <= 5) 1 else 2
            if (kotlin.math.abs(a.length - b.length) > limit) return false
            return levenshtein(a, b) <= limit
        }

        internal fun levenshtein(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val cur = IntArray(b.length + 1); cur[0] = i
                for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = cur
            }
            return prev[b.length]
        }

        /** Title printed in the header → field. Unknown titles stay [OTHER] with their own label. */
        fun fromHeader(title: String): ReportField {
            val exact = fromHeaderExact(title)
            if (exact != OTHER || norm(title).isEmpty()) return exact
            // 7.0.4: a misspelt title — the whole title first, then each word.
            val candidates = listOf(norm(title)) + tokens(title)
            for (c in candidates) ALIASES.firstOrNull { (_, alias) -> close(c, alias) }?.let { return it.first }
            return OTHER
        }

        private fun fromHeaderExact(title: String): ReportField {
            val t = norm(title)
            if (t.isEmpty()) return OTHER
            return when {
                listOf("ردیف", "شماره ردیف", "رديف").any { norm(it) == t } || t == "#" -> ROW
                "تاریخ" in t -> DATE
                "ساعات" in t || "دراختیار" in t || "مدت" in t || "تعدادساعت" in t -> HOURS
                "ساعت" in t || "زمان" in t -> TIME
                "مبدا" in t || "از" == t -> ORIGIN
                "مقصد" in t || "به" == t -> DESTINATION
                "کیلومتر" in t || "کارکرد" in t || "مسافت" in t || t == "km" -> KM
                "مبلغ" in t || "کرایه" in t || "ریال" in t || "تومان" in t || "هزینه" in t -> AMOUNT
                "راننده" in t -> DRIVER
                "خودرو" in t || "پلاک" in t || "ماشین" in t -> VEHICLE
                "نوع" in t || "سرویس" in t || "شرح" in t -> SERVICE_TYPE
                else -> OTHER
            }
        }
    }
}

/** One read value. An empty or unreadable cell is never turned into 0. */
data class ReportCell(
    val field: ReportField,
    val header: String,
    val raw: String,
    val value: String,
    val confidence: Float,
    val readable: Boolean,
    val box: CellBox?,
    val needsReview: Boolean,
    val issue: String = "",
    /** 7.0.6: ink signature of a text cell, so a confirmed table teaches [GlyphMemory] (not serialised). */
    val glyph: TextColumnClusters.Signature? = null,
    /** 7.3.0 review (UI only, not serialised): the user changed this cell («اصلاح‌شده», purple in the form). */
    val edited: Boolean = false,
    /** 7.3.0 review (UI only, not serialised): the user looked at this cell and accepted it as read (green). */
    val checked: Boolean = false,
) {
    val empty: Boolean get() = readable && value.isEmpty()
}

data class ReportRowRead(
    val index: Int,
    val cells: List<ReportCell>,
    val box: CellBox?,
    val issue: String = "",
    val confirmed: Boolean = false,
) {
    fun cell(field: ReportField): ReportCell? = cells.firstOrNull { it.field == field }
    fun value(field: ReportField): String = cell(field)?.takeIf { it.readable }?.value.orEmpty()
    val needsReview: Boolean get() = issue.isNotEmpty() || cells.any { it.needsReview }
    val date: String get() = value(ReportField.DATE)
    val km: BigDecimal? get() = value(ReportField.KM).takeIf { it.isNotEmpty() }?.let { PersianInput.decimal(it) }
}

/** The whole page result, serialisable to JSON. */
data class ReportRead(
    val headers: List<String>,
    val fields: List<ReportField>,
    val rows: List<ReportRowRead>,
    val ruled: Boolean,
    val templateNote: String = "",
    val modelVersion: String = VisionModelManifest.MODEL_VERSION,
    val runtimeVersion: String = VisionModelManifest.RUNTIME_VERSION,
    val elapsedMs: Long = 0,
    /** 7.0.7: the printed sums of the sheet's «جمع» row (kept out of [rows]); empty when the page has none. */
    val totals: List<ReportTotals.Column> = emptyList(),
) {
    /** 7.0.7: each printed sum against the sum of the rows as they are now (updates while cells are corrected). */
    val totalChecks: List<ReportTotals.Check> get() = ReportTotals.check(totals, rows, headers)

    val uncertainCount: Int get() = rows.sumOf { r -> r.cells.count { it.needsReview } + if (r.issue.isNotEmpty()) 1 else 0 }

    fun toJson(): org.json.JSONObject {
        val o = org.json.JSONObject()
        o.put("model", modelVersion).put("runtime", runtimeVersion).put("ruled", ruled).put("elapsedMs", elapsedMs)
        o.put("headers", org.json.JSONArray(headers))
        o.put("fields", org.json.JSONArray(fields.map { it.name }))
        if (templateNote.isNotEmpty()) o.put("template", templateNote)
        if (totals.isNotEmpty()) o.put("totals", org.json.JSONArray(totalChecks.map { t ->
            org.json.JSONObject().put("column", t.column).put("header", t.header).put("printed", t.printed).put("sum", t.sum ?: "").put("matches", t.matches)
        }))
        val rows = org.json.JSONArray()
        this.rows.forEach { r ->
            val cells = org.json.JSONArray()
            r.cells.forEach { c ->
                val cell = org.json.JSONObject().put("field", c.field.name).put("header", c.header).put("value", c.value)
                    .put("raw", c.raw).put("confidence", c.confidence.toDouble()).put("readable", c.readable).put("needsReview", c.needsReview)
                if (c.issue.isNotEmpty()) cell.put("issue", c.issue)
                c.box?.let { b -> cell.put("box", org.json.JSONArray(listOf(b.left.toDouble(), b.top.toDouble(), b.right.toDouble(), b.bottom.toDouble()))) }
                cells.put(cell)
            }
            val row = org.json.JSONObject().put("index", r.index).put("cells", cells).put("needsReview", r.needsReview)
            if (r.issue.isNotEmpty()) row.put("issue", r.issue)
            rows.put(row)
        }
        o.put("rows", rows)
        return o
    }
}

/**
 * Per-field normalisation and validation of one raw cell string (pure; unit-tested).
 * Digits become Latin, Jalali dates are checked for a real calendar day, numbers must parse exactly.
 * An empty cell stays empty; "?"/unreadable stays unreadable — never a 0.
 */
object CellRules {
    const val REVIEW_BELOW = 0.60f
    private val ZERO_DOTS = setOf(".", "·", "•", "٠", "۰", "∙", "⋅")
    private val unreadableMarks = setOf("?", "؟", "??", "؟؟", "[?]", "unreadable", "ناخوانا")

    data class Checked(val value: String, val readable: Boolean, val issue: String)

    fun check(field: ReportField, raw: String): Checked {
        val text = PersianInput.latin(raw).trim().trim('"').trim()
        if (text.lowercase() in unreadableMarks) return Checked("", false, "ناخوانا")
        if (text.isEmpty() || text == "-" || text == "—" || text == "ـ") return Checked("", true, "")
        // 7.0.3: the Persian digit zero is printed as a lone dot (Sepahan hotel/food/toll columns); the model may copy the
        // dot itself. That is the printed glyph for 0, not a guess — a blank cell never reaches this line.
        if (text in ZERO_DOTS && field != ReportField.DATE && field != ReportField.TIME) return Checked("0", true, "")
        return when (field) {
            ReportField.DATE -> date(text)
            ReportField.TIME -> time(text)
            ReportField.KM, ReportField.HOURS -> number(text, decimals = true)
            ReportField.AMOUNT -> number(text, decimals = false)
            ReportField.ROW -> text.filter { it.isDigit() }.takeIf { it.isNotEmpty() && it.length == text.length }
                ?.let { Checked(it.trimStart('0').ifEmpty { "0" }, true, "") } ?: Checked(text, true, "شمارهٔ ردیف عدد نیست")
            else -> Checked(text.replace(Regex("\\s+"), " "), true, "")
        }
    }

    private fun date(text: String): Checked {
        PersianInput.date(text)?.let { return Checked(it, true, "") }
        // Two-digit year as printed on some forms (e.g. 05/07/14 → 1405/07/14). Only 00..99 → 1400..1499.
        val p = text.replace('-', '/').replace('.', '/').split('/')
        if (p.size == 3 && p.all { it.isNotEmpty() && it.all(Char::isDigit) } && p[0].length == 2) {
            PersianInput.date("14${p[0]}/${p[1]}/${p[2]}")?.let { return Checked(it, true, "سال دورقمی؛ ۱۴ فرض شد") }
        }
        return Checked(text, true, "تاریخ شمسی معتبر نیست")
    }

    private fun time(text: String): Checked {
        val m = Regex("^([0-9]{1,2})\\s*[:٫.]\\s*([0-9]{2})$").find(text)
        if (m != null) {
            val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
            if (h in 0..23 && min in 0..59) return Checked("%02d:%02d".format(h, min), true, "")
        }
        return Checked(text, true, "ساعت معتبر نیست")
    }

    private fun amount(s: String): BigDecimal? =
        if (Regex("(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.0+)?").matches(s)) s.replace(",", "").toBigDecimalOrNull()?.takeIf { it.signum() >= 0 } else null

    private fun number(text: String, decimals: Boolean): Checked {
        var s = text.replace('٫', '.').replace('٬', ',').replace(" ", "")
        // A Persian decimal slash (۱۲/۵) only for kilometres; amounts never have decimals.
        if (decimals && Regex("^[0-9]+/[0-9]{1,3}$").matches(s)) s = s.replace('/', '.')
        if (!decimals && Regex("^[0-9]{1,3}(\\.[0-9]{3})+$").matches(s)) s = s.replace('.', ',')
        // Kilometres use the app's strict input contract (0..10,000,000). Amounts (rial/toman) may be larger,
        // so they get the same grammar without that cap.
        val value = (if (decimals) PersianInput.decimal(s) else amount(s)) ?: return Checked(text, true, "عدد معتبر نیست")
        if (!decimals && value.stripTrailingZeros().scale() > 0) return Checked(text, true, "مبلغ اعشار دارد")
        return Checked(PersianInput.display(value), true, "")
    }
}
