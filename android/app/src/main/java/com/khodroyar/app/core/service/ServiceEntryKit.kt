package com.khodroyar.app.core.service

import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.IncomeCalculator
import com.khodroyar.app.core.rates.Rates
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.rates.ServiceTypeDetector
import com.khodroyar.app.core.rates.TimeRates
import com.khodroyar.app.core.text.PersianInput

/**
 * 6.7.0 (round 15): the ways a new service can be entered. The user picks one on the service page and the
 * choice is remembered in [com.khodroyar.app.data.prefs.AppSettings.serviceEntryMode]. [WIZARD] and [ONE_PAGE]
 * are the two existing screens, unchanged; the other seven are the approved round 15 proposals.
 */
enum class ServiceEntryMode(val wire: String, val label: String, val hint: String) {
    WIZARD("wizard", "گام‌به‌گام", "سه گام کوتاه؛ روش فعلی"),
    ONE_PAGE("onepage", "یک‌صفحه‌ای کامل", "همهٔ فیلدها در یک صفحه؛ روش فعلی"),
    COMPACT("compact", "فرم فشرده", "فقط فیلدهای اصلی؛ بقیه در «جزئیات بیشتر»"),
    TEMPLATES("templates", "قالب‌های من", "با یک لمس از قالب یا آخرین سرویس"),
    LIVE("live", "شروع و پایان زنده", "شروع را بزن؛ در پایان، سرویس را ثبت کن"),
    KEYPAD("keypad", "صفحه‌کلید عددی", "هر بار یک عدد با دکمه‌های بزرگ"),
    SENTENCE("sentence", "فرم جمله‌ای", "یک جملهٔ فارسی؛ روی هر بخش رنگی بزن"),
    MULTI_DAY("multiday", "چند روز از تقویم", "چند روز را انتخاب کن و یک بار پر کن"),
    FROM_TEXT("text", "ثبت از متن", "پیامک یا یادداشت را بچسبان؛ روی گوشی خوانده می‌شود");

    companion object {
        fun fromWire(wire: String?): ServiceEntryMode = entries.firstOrNull { it.wire == wire } ?: WIZARD
    }
}

/**
 * One new service as the round 15 methods hold it. Plain strings, exactly what the user typed; [manualType]
 * null = detected from the start time, the request number and the holiday calendar (same rule as the wizard).
 * [hours] is the manual «ساعت کارکرد»: nothing here ever derives it from [startTime]/[endTime].
 */
data class ServiceDraft(
    val date: String,
    val manualType: ServiceType? = null,
    val startTime: String = "",
    val endTime: String = "",
    val hours: String = "",
    val km: String = "",
    val origin: String = "",
    val destination: String = "",
    val passengers: String = "",
    val requestNumber: String = "",
    val tollCount: String = "",
    val carType: String = "",
) {
    fun type(isHoliday: Boolean): ServiceType =
        manualType ?: ServiceTypeDetector.detect(startTime, requestNumber, isHoliday) ?: ServiceType.NIGHT

    fun kmValue(): Double = PersianInput.decimal(km)?.toDouble() ?: 0.0
    fun hoursValue(): Double = PersianInput.hours(hours)?.toDouble() ?: 0.0
    fun tollValue(): Int = PersianInput.count(tollCount) ?: 0

    fun income(type: ServiceType, rates: Rates): Long = IncomeCalculator.breakdown(
        serviceType = type, km = kmValue(), hours = hoursValue(), tollCount = tollValue(),
        missionFood = 0.0, missionToll = 0.0, missionFine = 0.0,
        startTime = startTime.ifBlank { null }, endTime = endTime.ifBlank { null }, rates = rates,
    ).finalAmount

    /** Null when the draft can be saved, otherwise the Persian reason. */
    fun problem(): String? = when {
        PersianInput.date(date) == null -> "تاریخ سرویس معتبر نیست"
        startTime.isNotBlank() && TimeRates.timeToMinutes(startTime) == null -> "ساعت شروع معتبر نیست"
        endTime.isNotBlank() && TimeRates.timeToMinutes(endTime) == null -> "ساعت پایان معتبر نیست"
        hours.isNotBlank() && PersianInput.hours(hours) == null -> "ساعت کارکرد معتبر نیست"
        km.isNotBlank() && PersianInput.decimal(km) == null -> "کیلومتر معتبر نیست"
        tollCount.isNotBlank() && PersianInput.count(tollCount) == null -> "تعداد عوارضی معتبر نیست"
        else -> null
    }
}

/** Method 4: what the big in-app keypad produces. */
object KeypadInput {
    /** Digits typed for a clock time: «8» → 08:00, «815» → 08:15, «1730» → 17:30; anything else is null. */
    fun time(digits: String): String? {
        val d = PersianInput.latin(digits).filter { it.isDigit() }
        if (d.isEmpty() || d.length > 4) return null
        val (h, m) = when (d.length) {
            1, 2 -> d.toInt() to 0
            3 -> d.take(1).toInt() to d.takeLast(2).toInt()
            else -> d.take(2).toInt() to d.takeLast(2).toInt()
        }
        return if (h in 0..23 && m in 0..59) TimeRates.minutesToTime(h * 60 + m) else null
    }

    /** One key press on a number buffer: digits, a single «.», «⌫» deletes; length is capped. */
    fun press(buffer: String, key: Char, decimal: Boolean, max: Int = 7): String = when {
        key == '⌫' -> buffer.dropLast(1)
        key == '.' -> if (!decimal || '.' in buffer) buffer else (buffer.ifEmpty { "0" } + ".")
        key.isDigit() && buffer.length < max -> if (buffer == "0") key.toString() else buffer + key
        else -> buffer
    }
}

/** Method 6: several days, one service each. */
object MultiDayPlan {
    const val MAX_DAYS = 31

    /** Valid selected dates in calendar order (at most [MAX_DAYS]). */
    fun days(selected: Collection<String>): List<String> =
        selected.mapNotNull { PersianInput.date(it) }.distinct().sorted().take(MAX_DAYS)

    /** The chosen days that already have at least one service (shown as a warning before saving). */
    fun conflicts(selected: Collection<String>, existingDates: Set<String>): List<String> =
        days(selected).filter { it in existingDates }
}

/** Method 3: a service that has been started and not yet finished. Stored as «date|HH:MM». */
data class LiveService(val date: String, val startTime: String) {
    fun encode(): String = "$date|$startTime"

    companion object {
        fun decode(raw: String?): LiveService? {
            val parts = raw?.takeIf { it.length <= 32 }?.split('|') ?: return null
            if (parts.size != 2) return null
            val date = PersianInput.date(parts[0]) ?: return null
            if (TimeRates.timeToMinutes(parts[1]) == null) return null
            return LiveService(date, parts[1])
        }
    }
}

/**
 * Method 7: reads a pasted SMS or note on the device (no network). Every field is optional; whatever is not
 * recognised stays empty for the review screen. Duration is taken only when the text states it as a number of
 * hours («۵ ساعت», «کارکرد ۵»), never computed from the start and end times.
 */
object ServiceTextParser {
    private val time = Regex("(?<![0-9:])([01]?[0-9]|2[0-3]):([0-5][0-9])(?![0-9])")
    private val range = Regex("(?<![0-9.:/])(?:از\\s*)?(?:ساعت\\s*)?([01]?[0-9]|2[0-3])(?::([0-5][0-9]))?\\s*(?:تا|-|–)\\s*(?:ساعت\\s*)?([01]?[0-9]|2[0-3])(?::([0-5][0-9]))?(?![0-9]|\\s*(?:کیلو|کم|km|ساعت))")
    private val num = "([0-9]+(?:[.٫][0-9]+)?)"
    private val hoursAfter = Regex("$num\\s*ساعت(?!\\s*[0-9])")
    private val hoursBefore = Regex("(?:کارکرد|مدت)\\s*[:：]?\\s*$num")
    private val kmAfter = Regex("$num\\s*(?:کیلومتر|کیلو|کم(?![ا-ی])|km)", RegexOption.IGNORE_CASE)
    private val kmBefore = Regex("(?:کیلومتر|km)\\s*[:：]?\\s*$num", RegexOption.IGNORE_CASE)
    private val request = Regex("(?:شماره\\s*درخواست|کد\\s*درخواست|درخواست\\s*(?:شماره)?|شماره)\\s*[:：#]?\\s*([0-9][0-9A-Za-z/-]{2,19})")
    private val tollAfter = Regex("([0-9]{1,2})\\s*(?:عوارضی|عوارض)")
    private val tollBefore = Regex("(?:عوارضی|عوارض)\\s*[:：]?\\s*([0-9]{1,2})(?![0-9])")
    private val originLabel = Regex("مبد[أا]\\s*[:：]\\s*([^\\n،,:]+)")
    private val destinationLabel = Regex("مقصد\\s*[:：]\\s*([^\\n،,:]+)")
    private val route = Regex("(?:^|[\\s،,])از\\s+([^\\d\\n،,.:]+?)\\s+(?:به|تا)\\s+([^\\d\\n،,.:]+)")
    private val passengersLabel = Regex("(?:سرنشین(?:ان|ها)?|مسافر(?:ان|ها)?)\\s*[:：]\\s*([^\\n]+)")
    private val stopWords = listOf(" ساعت", " کیلومتر", " کیلو", " عوارض", " شماره", " درخواست", " با ", " و ", " مدت", " کارکرد", " سرویس")

    fun parse(text: String, today: String = Jalali.todayString()): ServiceDraft {
        val s = PersianInput.latin(text).replace('٫', '.').replace('：', ':')
        val date = PersianInput.dates(s).firstOrNull { it != null }
            ?: when {
                "پریروز" in s -> Jalali.addDays(today, -2)
                "دیروز" in s -> Jalali.addDays(today, -1)
                else -> today
            }
        var start = ""
        var end = ""
        val withoutDates = PersianInput.datePattern.replace(s, " ")
        val times = time.findAll(withoutDates).map { TimeRates.minutesToTime(it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt()) }.toList()
        if (times.size >= 2) { start = times[0]; end = times[1] } else {
            range.find(withoutDates)?.let { m ->
                val g = m.groupValues
                start = TimeRates.minutesToTime(g[1].toInt() * 60 + (g[2].toIntOrNull() ?: 0))
                end = TimeRates.minutesToTime(g[3].toInt() * 60 + (g[4].toIntOrNull() ?: 0))
            } ?: times.firstOrNull()?.let { start = it }
        }
        val hours = (hoursBefore.find(withoutDates) ?: hoursAfter.find(withoutDates))?.groupValues?.get(1).orEmpty()
        val km = (kmAfter.find(withoutDates) ?: kmBefore.find(withoutDates))?.groupValues?.get(1).orEmpty()
        val req = request.find(withoutDates)?.groupValues?.get(1).orEmpty()
        val toll = (tollAfter.find(withoutDates) ?: tollBefore.find(withoutDates))?.groupValues?.get(1).orEmpty()
        var origin = originLabel.find(s)?.groupValues?.get(1)?.let(::place).orEmpty()
        var destination = destinationLabel.find(s)?.groupValues?.get(1)?.let(::place).orEmpty()
        if (origin.isEmpty() || destination.isEmpty()) route.findAll(s).firstOrNull { !it.groupValues[1].trim().startsWith("ساعت") }?.let { m ->
            if (origin.isEmpty()) origin = place(m.groupValues[1])
            if (destination.isEmpty()) destination = place(m.groupValues[2])
        }
        val passengers = passengersLabel.find(s)?.groupValues?.get(1)?.trim()?.take(80).orEmpty()
        return ServiceDraft(
            date = date, manualType = typeIn(s), startTime = start, endTime = end, hours = hours, km = km,
            origin = origin, destination = destination, passengers = passengers, requestNumber = req, tollCount = toll,
        )
    }

    private fun place(raw: String): String {
        var p = " " + raw.trim() + " "
        stopWords.forEach { w -> val i = p.indexOf(w); if (i > 0) p = p.substring(0, i) }
        return p.trim().trimEnd('.', '،', ',', '؛').take(40)
    }

    /** Only explicit words choose a type; otherwise detection (start time, request number, holidays) decides. */
    fun typeIn(s: String): ServiceType? = when {
        Regex("م[أا]موریت").containsMatchIn(s) -> ServiceType.MISSION
        "در اختیار" in s -> ServiceType.AVAILABLE
        "تعطیل" in s -> ServiceType.HOLIDAY
        "درخواستی" in s -> ServiceType.REQUEST
        Regex("(?:سرویس|نوع)\\s*[:：]?\\s*شب").containsMatchIn(s) || "شبانه" in s -> ServiceType.NIGHT
        Regex("(?:سرویس|نوع)\\s*[:：]?\\s*ثابت").containsMatchIn(s) -> ServiceType.FIXED
        "مرخصی" in s -> ServiceType.LEAVE
        else -> null
    }
}
