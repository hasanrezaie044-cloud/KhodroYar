package com.khodroyar.app.workreport.company

import com.khodroyar.app.core.jalali.Jalali

/**
 * 8.0.0 «صورت حساب کارکرد» in the company's own layout (شرکت آتیه تعاون سپاهان; see the CamScanner sheets of
 * Mordad/Aban 1405). Pure Kotlin: the same document feeds the PDF, the XLSX and the JVM tests.
 *
 * Columns are listed right-to-left exactly as printed; [REQUEST] («شماره درخواست») is the one column the owner asked
 * to add (round 8.0 answer) and sits after «سری» at the left edge so the original order is untouched.
 * Widths are the measured proportions of the printed sheet (page ≈ 2032 px wide for the 11 original columns).
 */
enum class CompanyColumn(val title: String, val lines: List<String>, val weight: Float, val numeric: Boolean) {
    ROW("ردیف", listOf("ردیف"), 84f, true),
    DATE("تاریخ", listOf("تاریخ"), 233f, false),
    ORIGIN("مبداء", listOf("مبداء"), 273f, false),
    DESTINATION("مقصد", listOf("مقصد"), 356f, false),
    KM("کیلومتر", listOf("کیلومتر"), 105f, true),
    HOURS("ساعات دراختیار", listOf("ساعات", "دراختیار"), 113f, true),
    // «برزگراه» is the company's own spelling on the printed sheet; reproduced as printed.
    HIGHWAY("عوارض برزگراه", listOf("عوارض", "برزگراه"), 173f, true),
    HOTEL("هتل", listOf("هتل"), 216f, true),
    FOOD("غذا", listOf("غذا"), 196f, true),
    TOLL("عوارض", listOf("عوارض"), 173f, true),
    SERIAL("سری", listOf("سری"), 110f, true),
    REQUEST("شماره درخواست", listOf("شماره", "درخواست"), 150f, false),
    ;

    companion object {
        /** Columns summed on the «جمـع» row (the printed sheet shows every numeric column from کیلومتر to عوارض). */
        val SUMMED: List<CompanyColumn> = listOf(KM, HOURS, HIGHWAY, HOTEL, FOOD, TOLL)
        /** The «جمـع» label spans ردیف … مقصد. */
        val TOTAL_LABEL_SPAN: List<CompanyColumn> = listOf(ROW, DATE, ORIGIN, DESTINATION)
    }
}

/** Header values; everything comes from the user profile (Settings › پروفایل). Blank stays blank, never guessed. */
data class CompanyProfile(
    val companyName: String = "",
    val firstName: String = "",
    val lastName: String = "",
    val driverCode: String = "",
    val plate: String = "",
    val vehicleType: String = "",
) {
    val driverName: String get() = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ").trim()
    /** Fields the printed header needs that are still empty (shown as a hint before exporting). */
    fun missing(): List<String> = buildList {
        if (companyName.isBlank()) add("نام شرکت")
        if (driverName.isBlank()) add("نام راننده")
        if (driverCode.isBlank()) add("کد راننده")
        if (plate.isBlank()) add("شماره خودرو")
    }
}

/** One registered service as the form needs it (mapped from ServiceEntity by the app; kept Room-free for tests). */
data class CompanyService(
    val id: String,
    val date: String,
    val type: String,
    val km: Double,
    val hours: Double,
    val startTime: String = "",
    val origin: String = "",
    val destination: String = "",
    val requestNumber: String = "",
    val tollCount: Int = 0,
    val missionFood: Double = 0.0,
    val missionToll: Double = 0.0,
    val income: Long = 0,
    val timestamp: String = "",
    val description: String = "",
)

/**
 * One printed row. A null number is «unknown» (printed empty); 0 is a real zero (printed «۰», as the company does).
 * [notes] explains how a value was obtained when it is not a plain copy of a field (e.g. the highway toll).
 */
data class CompanyRow(
    val ordinal: Int,
    val date: String,
    val origin: String,
    val destination: String,
    val km: Double?,
    val hours: Double?,
    val highway: Long?,
    val hotel: Long?,
    val food: Long?,
    val toll: Long?,
    val serial: String,
    val request: String,
    val serviceId: String = "",
    val notes: List<String> = emptyList(),
) {
    fun number(column: CompanyColumn): Double? = when (column) {
        CompanyColumn.ROW -> ordinal.toDouble()
        CompanyColumn.KM -> km
        CompanyColumn.HOURS -> hours
        CompanyColumn.HIGHWAY -> highway?.toDouble()
        CompanyColumn.HOTEL -> hotel?.toDouble()
        CompanyColumn.FOOD -> food?.toDouble()
        CompanyColumn.TOLL -> toll?.toDouble()
        else -> null
    }

    /** Cell text as printed (Latin digits here; [CompanyText.fa] turns them Persian at drawing time). */
    fun text(column: CompanyColumn): String = when (column) {
        CompanyColumn.ROW -> ordinal.toString()
        CompanyColumn.DATE -> date
        CompanyColumn.ORIGIN -> origin
        CompanyColumn.DESTINATION -> destination
        CompanyColumn.SERIAL -> serial
        CompanyColumn.REQUEST -> request
        else -> number(column)?.let { CompanyText.plain(it) } ?: ""
    }
}

/** The whole monthly statement (all pages). */
data class CompanyFormDocument(
    val profile: CompanyProfile,
    val year: Int,
    val month: Int,
    val from: String,
    val to: String,
    /** «تاریخ گزارش»: the Jalali day the statement was produced. */
    val reportDate: String,
    val rows: List<CompanyRow>,
    val payroll: PayrollSheet? = null,
    /** Where the rows came from, e.g. «۳۳ سرویس ثبت‌شده» or «اسکن ۱۴۰۵/۱۰/۱۱ ۱۳:۰۵». */
    val source: String = "",
    /** Records of the month that are not trips (مرخصی / حقوق ثابت) and therefore not rows of the form. */
    val excluded: Int = 0,
    /** Services whose highway toll could not be priced (no toll rate for their year). */
    val unpricedTolls: Int = 0,
) {
    val monthTitle: String get() = "${Jalali.monthName(month)} ماه $year"

    fun total(column: CompanyColumn): Double = rows.sumOf { it.number(column) ?: 0.0 }
}

/** Digits and number formatting shared by the PDF, the XLSX and the screen preview. */
object CompanyText {
    private const val FA_DIGITS = "۰۱۲۳۴۵۶۷۸۹"

    fun fa(s: String): String = buildString(s.length) {
        for (ch in s) append(if (ch in '0'..'9') FA_DIGITS[ch - '0'] else if (ch == '.') '٫' else ch)
    }

    fun latin(s: String): String = buildString(s.length) {
        for (ch in s) append(
            when (ch) {
                in '۰'..'۹' -> '0' + (ch - '۰')
                in '٠'..'٩' -> '0' + (ch - '٠')
                '٫' -> '.'
                else -> ch
            }
        )
    }

    /** Table numbers: no separators (the printed sheet writes ۱۵۰۰۰۰۰۰), decimals only when present. */
    fun plain(v: Double): String =
        if (v == Math.floor(v) && !v.isInfinite() && kotlin.math.abs(v) < 1e15) v.toLong().toString()
        else java.math.BigDecimal(v).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    /** Footer amounts: thousands separated like the printed payroll lines (۹۹۹٬۳۱۸٬۵۹۶). */
    fun grouped(v: Long): String {
        val neg = v < 0
        val digits = kotlin.math.abs(v).toString()
        val sb = StringBuilder()
        digits.forEachIndexed { i, c ->
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append('٬')
            sb.append(c)
        }
        return (if (neg) "-" else "") + sb.toString()
    }
}

/**
 * Builds the statement from the app's own records. The mapping (owner's answers, round 8.0):
 *  - ردیف: 1… in date order · تاریخ / مبداء / مقصد / کیلومتر: the service fields as registered
 *  - ساعات دراختیار: «ساعت کارکرد» of the service (the same field the reader fills from this column)
 *  - عوارض برزگراه: «تعداد عوارضی» × the toll rate of the service's own year (Settings › نرخ‌ها)
 *  - عوارض: «عوارضی مأموریت» · غذا: «هزینه غذا»
 *  - هتل: the app has no hotel field; a «هتل: …» amount kept in the description by the reader is used, otherwise ۰
 *  - سری: the app has no such field → left empty · شماره درخواست (added column): «شماره درخواست»
 * مرخصی / حقوق ثابت are pay records, not trips: they are counted in [CompanyFormDocument.excluded], not printed.
 */
object CompanyFormBuilder {
    private val NON_TRIP_TYPES = setOf("fixed-salary", "leave")
    private val HOTEL = Regex("هتل\\s*[:：]\\s*([0-9۰-۹٠-٩,٬،]+)")

    fun monthOf(year: Int, month: Int): Pair<String, String> {
        require(month in 1..12) { "month must be 1..12" }
        return Jalali.monthRange(year, month)
    }

    fun fromServices(
        services: List<CompanyService>,
        year: Int,
        month: Int,
        profile: CompanyProfile,
        tollRate: (Int) -> Double?,
        reportDate: String,
        payroll: PayrollSheet? = null,
    ): CompanyFormDocument {
        val (from, to) = monthOf(year, month)
        val inMonth = services.filter { it.date in from..to && Jalali.parse(it.date) != null }
        val trips = inMonth.filter { it.type !in NON_TRIP_TYPES }
            .sortedWith(compareBy<CompanyService>({ it.date }, { it.startTime.ifBlank { "99:99" } }, { it.timestamp }, { it.id }))
        var unpriced = 0
        val rows = trips.mapIndexed { i, s ->
            val notes = mutableListOf<String>()
            val highway: Long? = if (s.tollCount <= 0) 0L else {
                val rate = Jalali.parse(s.date)?.year?.let(tollRate)
                if (rate == null || rate <= 0.0) { unpriced++; notes += "نرخ عوارضی سال ثبت نشده"; null }
                else { notes += "${s.tollCount} × ${CompanyText.plain(rate)}"; Math.round(s.tollCount * rate) }
            }
            val hotel = HOTEL.find(s.description)?.groupValues?.get(1)
                ?.let { CompanyText.latin(it).filter(Char::isDigit).toLongOrNull() }
            if (hotel != null) notes += "هتل از توضیحات سرویس"
            CompanyRow(
                ordinal = i + 1,
                date = s.date,
                origin = s.origin.trim(),
                destination = s.destination.trim(),
                km = s.km,
                hours = s.hours,
                highway = highway,
                hotel = hotel ?: 0L,
                food = Math.round(s.missionFood),
                toll = Math.round(s.missionToll),
                serial = "",
                request = s.requestNumber.trim(),
                serviceId = s.id,
                notes = notes,
            )
        }
        return CompanyFormDocument(
            profile = profile, year = year, month = month, from = from, to = to, reportDate = reportDate,
            rows = rows, payroll = payroll,
            source = "${rows.size} سرویس ثبت‌شده",
            excluded = inMonth.size - trips.size,
            unpricedTolls = unpriced,
        )
    }

    /**
     * 8.0.0 scan archive: the «فرم ساخته‌شده» of a scan — the table exactly as it was read / corrected, put into
     * the company layout. [rows] are the sheet's cells keyed by their printed header; columns are matched by title.
     */
    fun fromScan(
        headers: List<String>,
        rows: List<List<String>>,
        profile: CompanyProfile,
        reportDate: String,
        source: String,
    ): CompanyFormDocument {
        val index = headers.map { column(it) }
        fun cell(r: List<String>, c: CompanyColumn): String =
            index.indexOf(c).takeIf { it >= 0 }?.let { r.getOrNull(it) }.orEmpty().trim()
        fun num(s: String): Double? = CompanyText.latin(s).replace(",", "").replace("٬", "").trim().toDoubleOrNull()
        val printed = rows.mapIndexed { i, r ->
            CompanyRow(
                ordinal = num(cell(r, CompanyColumn.ROW))?.toInt() ?: (i + 1),
                date = CompanyText.latin(cell(r, CompanyColumn.DATE)),
                origin = cell(r, CompanyColumn.ORIGIN),
                destination = cell(r, CompanyColumn.DESTINATION),
                km = num(cell(r, CompanyColumn.KM)),
                hours = num(cell(r, CompanyColumn.HOURS)),
                highway = num(cell(r, CompanyColumn.HIGHWAY))?.toLong(),
                hotel = num(cell(r, CompanyColumn.HOTEL))?.toLong(),
                food = num(cell(r, CompanyColumn.FOOD))?.toLong(),
                toll = num(cell(r, CompanyColumn.TOLL))?.toLong(),
                serial = CompanyText.latin(cell(r, CompanyColumn.SERIAL)),
                request = CompanyText.latin(cell(r, CompanyColumn.REQUEST)),
            )
        }
        val dates = printed.mapNotNull { Jalali.parse(it.date) }.filter { Jalali.isValid(it.year, it.month, it.day) }
        val first = dates.minByOrNull { it.toString() }
        val year = first?.year ?: Jalali.parse(reportDate)?.year ?: 1400
        val month = first?.month ?: 1
        val (from, to) = Jalali.monthRange(year, month)
        return CompanyFormDocument(profile, year, month, from, to, reportDate, printed, null, source)
    }

    /** The company column a printed header belongs to (null when the sheet has a column the form does not). */
    fun column(header: String): CompanyColumn? {
        val h = CompanyText.latin(header).replace("\u200c", "").replace(" ", "").replace("\n", "")
        return when {
            h.contains("ردیف") -> CompanyColumn.ROW
            h.contains("تاریخ") -> CompanyColumn.DATE
            h.contains("مبدا") || h.contains("مبدأ") -> CompanyColumn.ORIGIN
            h.contains("مقصد") -> CompanyColumn.DESTINATION
            h.contains("کیلومتر") || h.contains("کارکرد") && h.contains("کیلو") -> CompanyColumn.KM
            h.contains("ساعات") || h.contains("اختیار") || h.contains("ساعت") -> CompanyColumn.HOURS
            h.contains("بزرگراه") || h.contains("برزگراه") -> CompanyColumn.HIGHWAY
            h.contains("هتل") -> CompanyColumn.HOTEL
            h.contains("غذا") -> CompanyColumn.FOOD
            h.contains("عوارض") -> CompanyColumn.TOLL
            h.contains("درخواست") -> CompanyColumn.REQUEST
            h.contains("سری") -> CompanyColumn.SERIAL
            else -> null
        }
    }
}
