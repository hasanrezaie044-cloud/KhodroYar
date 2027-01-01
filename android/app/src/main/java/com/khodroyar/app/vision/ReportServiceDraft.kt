package com.khodroyar.app.vision

import android.content.Context
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.text.PersianInput

/**
 * 7.3.0: one report row as the user is about to register it (board 09 «فرم کامل» / board 10 «ثبت یک‌جا»).
 * Values come from the sheet; every one of them can be changed before «ثبت». A blank cell stays blank / 0 only where
 * the app field itself is a number the user left empty (never invented from a blank sheet cell).
 */
data class ReportServiceDraft(
    val rowIndex: Int,
    val date: String,
    val type: ServiceType,
    val km: Double,
    val hours: Double = 0.0,
    val startTime: String = "",
    val endTime: String = "",
    val origin: String = "",
    val destination: String = "",
    val passengers: String = "",
    val personnelIds: String = "",
    val requestNumber: String = "",
    val tollCount: Int = 0,
    val food: Double = 0.0,
    val toll: Double = 0.0,
    val fine: Double = 0.0,
    val description: String = "",
    val attachRowCrop: Boolean = false,
) {
    companion object {
        private fun has(header: String, vararg words: String): Boolean {
            val t = PersianInput.latin(header).replace("\u200c", "").replace(" ", "")
            return words.any { it.replace(" ", "") in t }
        }

        private fun num(text: String): Double = PersianInput.decimal(text)?.toDouble() ?: 0.0

        /** The sheet's columns mapped to the app's fields (unknown columns stay out; nothing is guessed from a blank). */
        fun fromRow(row: ReportRowRead): ReportServiceDraft {
            var highway = 0.0; var toll = 0.0; var food = 0.0; var hotel = 0.0; var fine = 0.0; var serial = ""; var tollCount = 0
            row.cells.forEach { c ->
                if (!c.readable || c.value.isEmpty() || c.field != ReportField.OTHER) return@forEach
                val h = c.header
                when {
                    has(h, "تعدادعوارض") -> tollCount = PersianInput.count(c.value) ?: 0
                    has(h, "بزرگراه") -> highway = num(c.value)
                    has(h, "عوارض") -> toll = num(c.value)
                    has(h, "غذا") -> food = num(c.value)
                    has(h, "هتل") -> hotel = num(c.value)
                    has(h, "جریمه") -> fine = num(c.value)
                    has(h, "سری", "سریال", "شماره") -> serial = c.value
                }
            }
            val note = if (hotel > 0) "هتل: ${PersianInput.display(java.math.BigDecimal.valueOf(hotel))}" else ""
            return ReportServiceDraft(
                rowIndex = row.index,
                date = PersianInput.date(row.date) ?: row.date,
                type = VisionTypeGuess.guess(row.value(ReportField.SERVICE_TYPE)),
                km = row.km?.toDouble() ?: 0.0,
                hours = PersianInput.decimal(row.value(ReportField.HOURS))?.toDouble() ?: 0.0,
                startTime = row.value(ReportField.TIME),
                origin = row.value(ReportField.ORIGIN),
                destination = row.value(ReportField.DESTINATION),
                requestNumber = serial,
                tollCount = tollCount,
                food = food,
                toll = highway + toll,
                fine = fine,
                description = note,
            )
        }

        /** Minutes between two «HH:mm» times (over midnight counts forward); null when either is missing. */
        fun minutes(start: String, end: String): Int? {
            fun parse(t: String): Int? {
                val m = Regex("^(\\d{1,2}):(\\d{2})$").find(PersianInput.latin(t).trim()) ?: return null
                val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
                return if (h in 0..23 && mi in 0..59) h * 60 + mi else null
            }
            val a = parse(start) ?: return null; val b = parse(end) ?: return null
            return ((b - a) + 24 * 60) % (24 * 60)
        }
    }
}

/** 7.3.0: the «آخرین اسکن» line of the reader banner in Tools (private app preferences only). */
object ReaderLastScan {
    private const val PREFS = "vision_reader"
    fun save(context: Context, read: ReportRead) {
        val dates = read.rows.mapNotNull { PersianInput.date(it.date) }
        val month = dates.minOrNull()?.let { d -> com.khodroyar.app.core.jalali.Jalali.parse(d)?.let { "${com.khodroyar.app.core.jalali.Jalali.monthName(it.month)} ${it.year}" } }
        val line = listOfNotNull(month, "${read.rows.size} ردیف", "تأییدشده").joinToString(" · ")
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last", line).apply() }
    }
    fun line(context: Context): String = runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("last", "").orEmpty() }.getOrDefault("")
}

/** 7.3.0: the reader banner in Tools opens the reader straight into the camera or the gallery. */
object ReaderLaunch {
    enum class Start { CAMERA, GALLERY, ARCHIVE }
    @Volatile private var pending: Start? = null
    fun request(start: Start) { pending = start }
    fun take(): Start? = pending.also { pending = null }
}
