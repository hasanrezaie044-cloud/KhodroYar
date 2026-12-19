package com.khodroyar.app.core.reports

import com.khodroyar.app.export.XlsxWriter

/** What the export sheet («خروجی گزارش») can produce. */
enum class ReportKind(val label: String, val fileStem: String) {
    SERVICES("سرویس‌ها", "services"),
    INCOME("درآمد", "income"),
    EXPENSE("هزینه", "expenses"),
    FULL("کامل", "full"),
    /**
     * 6.8.0 (round 16): every service and mission in one chronological list — day by day, and under each
     * day all of that day's types one after another (ثابت، درخواستی، شب، …) with a subtotal per day.
     * The per-type export ([SERVICES]) is unchanged.
     */
    BY_DATE("ترکیبی", "by-date"),
}

sealed interface ExportCell {
    data class Text(val value: String) : ExportCell
    /** Counts, hours, litres: written as numbers, shown with up to two decimals. */
    data class Num(val value: Double) : ExportCell
    /** Toman amounts and kilometres: numbers with a thousands format. */
    data class Money(val value: Double) : ExportCell
}

data class ExportTable(
    val sheetName: String,
    val title: String,
    val header: List<String>,
    val rows: List<List<ExportCell>>,
    val footer: List<ExportCell>? = null,
    val weights: List<Float> = emptyList(),
    val note: String? = null,
    /** Narrower variant for A4 PDF; the workbook always gets the full table. */
    val compact: ExportTable? = null,
)

data class ExportDocument(val title: String, val subtitle: String, val tables: List<ExportTable>, val fileStem: String)

/**
 * Turns the [ReportBuilder] model into tables. The same tables become the XLSX sheets and the PDF
 * pages, so the files always carry exactly the numbers the Reports tab shows.
 */
object ReportExport {

    const val EXTRAS_NOTE = "«جانبی» = عوارضی و هزینه‌های مأموریتِ ثبت‌شده در خود سرویس؛ داخل درآمد سرویس است و در جمع هزینه دوباره شمرده نمی‌شود."
    const val HOURS_NOTE = "ساعت کارکرد همان عددی است که کاربر دستی وارد کرده است."
    const val INSTALLMENT_NOTE = "اقساط وام فقط وقتی پرداخت شده باشند (تاریخ پرداخت داخل بازه) حساب می‌شوند."

    private fun t(v: String) = ExportCell.Text(v)
    private fun n(v: Double) = ExportCell.Num(v)
    private fun n(v: Int) = ExportCell.Num(v.toDouble())
    private fun m(v: Double) = ExportCell.Money(v)
    private fun m(v: Long) = ExportCell.Money(v.toDouble())

    fun subtitle(range: ReportRange, filterLabel: String): String =
        "بازه: ${range.from} تا ${range.to}  |  $filterLabel  |  واحد مبالغ: تومان"

    fun build(
        kind: ReportKind,
        services: ServicesReport?,
        income: IncomeReport?,
        expense: ExpenseReport?,
        details: Boolean,
        filterLabel: String,
    ): ExportDocument {
        val range = services?.range ?: income?.range ?: expense?.range ?: ReportRange("", "")
        val tables = buildList {
            if ((kind == ReportKind.SERVICES || kind == ReportKind.FULL) && services != null) addAll(serviceTables(services, details))
            if ((kind == ReportKind.INCOME || kind == ReportKind.FULL) && income != null) addAll(incomeTables(income, details))
            if ((kind == ReportKind.EXPENSE || kind == ReportKind.FULL) && expense != null) addAll(expenseTables(expense, details))
            if (kind == ReportKind.FULL && income != null && expense != null) addAll(financialSummary(income, expense))
            if (kind == ReportKind.BY_DATE && services != null) addAll(byDateTables(services))
        }
        val title = when (kind) {
            ReportKind.SERVICES -> "گزارش سرویس‌ها به تفکیک نوع"
            ReportKind.INCOME -> "گزارش درآمد"
            ReportKind.EXPENSE -> "گزارش هزینه"
            ReportKind.FULL -> "گزارش کامل (سرویس‌ها، درآمد و هزینه)"
            ReportKind.BY_DATE -> "گزارش ترکیبی سرویس‌ها و مأموریت‌ها به ترتیب تاریخ"
        }
        val stem = "khodroyar-${kind.fileStem}-${range.from.replace("/", "-")}_${range.to.replace("/", "-")}"
        return ExportDocument(title, subtitle(range, filterLabel), tables, stem)
    }

    fun serviceTables(r: ServicesReport, details: Boolean): List<ExportTable> = buildList {
        val summaryHeader = listOf("نوع سرویس", "تعداد", "ساعت کارکرد (دستی)", "کیلومتر", "تعداد عوارضی", "جانبیِ داخل درآمد", "درآمد (تومان)")
        fun row(g: TypeGroup, label: String = g.label) = listOf(t(label), n(g.count), n(g.hours), m(g.km), n(g.tollCount), m(g.extras), m(g.income))
        add(ExportTable(
            sheetName = "خلاصه سرویس‌ها", title = "خلاصه به تفکیک نوع سرویس", header = summaryHeader,
            rows = r.groups.map { row(it) }, footer = row(r.total, "جمع کل"),
            weights = listOf(1.4f, 0.7f, 1.1f, 1f, 0.9f, 1.2f, 1.4f), note = "$EXTRAS_NOTE $HOURS_NOTE",
        ))
        if (details) r.groups.forEach { g ->
            val full = listOf("ردیف", "تاریخ", "شروع", "پایان", "ساعت کارکرد", "کیلومتر", "تعداد عوارضی", "مبلغ عوارضی", "هزینه مأموریت",
                "مبدأ", "مقصد", "سرنشین", "شماره درخواست", "درآمد (تومان)")
            val rows = g.lines.mapIndexed { i, l ->
                val s = l.service
                listOf(n(i + 1), t(s.date), t(s.startTime), t(s.endTime), n(s.hours), m(s.km), n(s.tollCount), m(l.tollAmount), m(l.missionAmount),
                    t(s.origin), t(s.destination), t(s.passengers), t(s.requestNumber), m(s.income))
            }
            val footer = listOf(t("جمع ${g.label}"), t(""), t(""), t(""), n(g.hours), m(g.km), n(g.tollCount), m(g.tollAmount), m(g.missionAmount),
                t(""), t(""), t(""), t(""), m(g.income))
            val compactRows = g.lines.mapIndexed { i, l ->
                val s = l.service
                val time = if (s.startTime.isBlank() && s.endTime.isBlank()) "" else "${s.startTime.ifBlank { "--:--" }}–${s.endTime.ifBlank { "--:--" }}"
                listOf(n(i + 1), t(s.date), t(time), n(s.hours), m(s.km), n(s.tollCount),
                    t(listOf(s.origin, s.destination).filter { it.isNotBlank() }.joinToString(" ← ")), m(l.extras), m(s.income))
            }
            val compact = ExportTable(
                sheetName = g.label, title = "جزئیات — ${g.label} (${g.count} سرویس)",
                header = listOf("#", "تاریخ", "شروع–پایان", "ساعت", "کم", "عوارضی", "مسیر", "جانبی", "درآمد"),
                rows = compactRows,
                footer = listOf(t(""), t("جمع ${g.label}"), t(""), n(g.hours), m(g.km), n(g.tollCount), t(""), m(g.extras), m(g.income)),
                weights = listOf(0.4f, 1.1f, 1.2f, 0.6f, 0.7f, 0.6f, 2.4f, 0.9f, 1.2f),
            )
            add(ExportTable(g.label, compact.title, full, rows, footer, emptyList(), null, compact))
        }
    }

    /** Within one day the types follow this order (the user's example: ثابت، درخواستی، شب); unknown types last. */
    val BY_DATE_TYPE_ORDER = listOf("fixed", "request", "night", "holiday", "available", "mission", "fixed-salary", "leave")

    /** «۲ آذر ۱۴۰۵ (یکشنبه)» for a stored "1405/09/02"; the raw value when it is not a date. */
    fun dayTitle(date: String): String {
        val d = com.khodroyar.app.core.jalali.Jalali.parse(date) ?: return date
        val weekday = runCatching { com.khodroyar.app.core.jalali.Jalali.weekdayName(d.year, d.month, d.day) }.getOrDefault("")
        val base = "${d.day} ${com.khodroyar.app.core.jalali.Jalali.monthName(d.month)} ${d.year}"
        return if (weekday.isBlank()) base else "$base ($weekday)"
    }

    /** The services of [r] oldest day first; inside a day by [BY_DATE_TYPE_ORDER], then start time. */
    fun chronological(r: ServicesReport): List<ServiceLine> = r.groups.flatMap { it.lines }.sortedWith(
        compareBy<ServiceLine> { it.service.date }
            .thenBy { BY_DATE_TYPE_ORDER.indexOf(it.service.type).let { i -> if (i < 0) Int.MAX_VALUE else i } }
            .thenBy { it.service.startTime.ifBlank { "99:99" } }
            .thenBy { it.service.id },
    )

    /**
     * 6.8.0: one table, day by day. Each day starts with its first service (the date is written once), all of
     * the day's services follow consecutively by type, then a «جمع <روز>» row; the footer is the range total.
     */
    fun byDateTables(r: ServicesReport): List<ExportTable> {
        val lines = chronological(r)
        val full = listOf("ردیف", "تاریخ", "نوع سرویس", "شروع", "پایان", "ساعت کارکرد", "کیلومتر", "تعداد عوارضی", "جانبی",
            "مبدأ", "مقصد", "سرنشین", "شماره درخواست", "درآمد (تومان)")
        val compactHeader = listOf("#", "تاریخ", "نوع", "شروع–پایان", "ساعت", "کم", "مسیر", "درآمد")
        val rows = ArrayList<List<ExportCell>>()
        val compactRows = ArrayList<List<ExportCell>>()
        var index = 0
        lines.groupBy { it.service.date }.forEach { (date, day) ->
            day.forEachIndexed { i, l ->
                val s = l.service
                index += 1
                val dateCell = if (i == 0) dayTitle(date) else ""
                rows += listOf(n(index), t(dateCell), t(ReportBuilder.typeLabel(s.type)), t(s.startTime), t(s.endTime), n(s.hours), m(s.km),
                    n(s.tollCount), m(l.extras), t(s.origin), t(s.destination), t(s.passengers), t(s.requestNumber), m(s.income))
                val time = if (s.startTime.isBlank() && s.endTime.isBlank()) "" else "${s.startTime.ifBlank { "--:--" }}–${s.endTime.ifBlank { "--:--" }}"
                compactRows += listOf(n(index), t(dateCell), t(ReportBuilder.typeLabel(s.type)), t(time), n(s.hours), m(s.km),
                    t(listOf(s.origin, s.destination).filter { it.isNotBlank() }.joinToString(" ← ")), m(s.income))
            }
            val hours = day.sumOf { it.service.hours }
            val km = day.sumOf { it.service.km }
            val income = day.sumOf { it.service.income }
            val label = "جمع ${dayTitle(date).substringBefore(" (")} — ${day.size} سرویس"
            rows += listOf(t(""), t(label), t(""), t(""), t(""), n(hours), m(km), n(day.sumOf { it.service.tollCount }), m(day.sumOf { it.extras }),
                t(""), t(""), t(""), t(""), m(income))
            compactRows += listOf(t(""), t(label), t(""), t(""), n(hours), m(km), t(""), m(income))
        }
        val days = lines.map { it.service.date }.distinct().size
        val compact = ExportTable(
            sheetName = "ترکیبی تاریخ", title = "همهٔ سرویس‌ها و مأموریت‌ها به ترتیب تاریخ ($days روز، ${lines.size} سرویس)",
            header = compactHeader, rows = compactRows,
            footer = listOf(t(""), t("جمع کل"), t(""), t(""), n(r.total.hours), m(r.total.km), t(""), m(r.total.income)),
            weights = listOf(0.4f, 1.7f, 0.9f, 1.2f, 0.6f, 0.8f, 2.2f, 1.2f),
        )
        return listOf(ExportTable(
            sheetName = "ترکیبی تاریخ", title = compact.title, header = full, rows = rows,
            footer = listOf(t("جمع کل"), t(""), t(""), t(""), t(""), n(r.total.hours), m(r.total.km), n(r.total.tollCount), m(r.total.extras),
                t(""), t(""), t(""), t(""), m(r.total.income)),
            note = "در هر روز همهٔ انواع سرویس پشت سر هم آمده‌اند و ردیف «جمع» آن روز بعد از آخرین سرویس است. $HOURS_NOTE",
            compact = compact,
        ))
    }

    fun incomeTables(r: IncomeReport, details: Boolean): List<ExportTable> = buildList {
        add(ExportTable(
            sheetName = "درآمد", title = "درآمد به تفکیک منبع و نوع",
            header = listOf("منبع", "نوع / دسته", "تعداد", "مبلغ (تومان)"),
            rows = r.groups.map { listOf(t(it.kindLabel), t(it.label), n(it.count), m(it.amount)) },
            footer = listOf(t("جمع درآمد"), t(""), n(r.lines.size), m(r.total)),
            weights = listOf(1.2f, 1.8f, 0.7f, 1.4f),
            note = "درآمد سرویس: ${group(r.serviceTotal)} تومان  |  درآمد شخصی: ${group(r.personalTotal)} تومان",
        ))
        if (r.buckets.isNotEmpty()) add(ExportTable(
            sheetName = "درآمد بر اساس تاریخ", title = "درآمد به تفکیک تاریخ",
            header = listOf("بازه", "از", "تا", "مبلغ (تومان)"),
            rows = r.buckets.map { listOf(t(it.label), t(it.from), t(it.to), m(it.amount)) },
            footer = listOf(t("جمع"), t(""), t(""), m(r.buckets.sumOf { it.amount })),
            weights = listOf(1.6f, 1f, 1f, 1.4f),
        ))
        if (details) add(ExportTable(
            sheetName = "جزئیات درآمد", title = "جزئیات درآمد (${r.lines.size} رکورد)",
            header = listOf("ردیف", "تاریخ", "منبع", "نوع / دسته", "شرح", "ساعت کارکرد", "کیلومتر", "مبلغ (تومان)"),
            rows = r.lines.mapIndexed { i, l ->
                listOf(n(i + 1), t(l.date), t(l.kindLabel), t(l.title), t(l.detail), n(l.hours), m(l.km), m(l.amount))
            },
            footer = listOf(t("جمع"), t(""), t(""), t(""), t(""), n(r.lines.sumOf { it.hours }), m(r.lines.sumOf { it.km }), m(r.total)),
            weights = listOf(0.5f, 1.1f, 1f, 1.1f, 2.2f, 0.8f, 0.8f, 1.3f),
        ))
    }

    fun expenseTables(r: ExpenseReport, details: Boolean): List<ExportTable> = buildList {
        add(ExportTable(
            sheetName = "هزینه", title = "هزینه به تفکیک دسته",
            header = listOf("دسته", "تعداد", "مبلغ (تومان)"),
            rows = r.groups.map { listOf(t(it.label), n(it.count), m(it.amount)) },
            footer = listOf(t("جمع هزینه"), n(r.lines.size), m(r.total)),
            weights = listOf(2f, 0.8f, 1.4f), note = INSTALLMENT_NOTE,
        ))
        if (r.subGroups.isNotEmpty()) add(ExportTable(
            sheetName = "هزینه زیردسته", title = "خرید شخصی و تعمیرات به تفکیک زیردسته",
            header = listOf("دسته", "زیردسته", "تعداد", "مبلغ (تومان)"),
            rows = r.subGroups.map { listOf(t(it.kindLabel), t(it.label), n(it.count), m(it.amount)) },
            weights = listOf(1.4f, 1.6f, 0.7f, 1.4f),
        ))
        if (r.serviceLinked.isNotEmpty()) add(ExportTable(
            sheetName = "هزینه‌های داخل سرویس", title = "هزینه‌های ثبت‌شده در خود سرویس‌ها (به تفکیک نوع سرویس)",
            header = listOf("نوع سرویس", "تعداد عوارضی", "مبلغ عوارضی", "هزینه مأموریت", "جمع جانبی"),
            rows = r.serviceLinked.map { listOf(t(it.label), n(it.tollCount), m(it.tollAmount), m(it.missionAmount), m(it.extras)) },
            footer = listOf(t("جمع"), n(r.serviceLinked.sumOf { it.tollCount }), m(r.serviceLinked.sumOf { it.tollAmount }),
                m(r.serviceLinked.sumOf { it.missionAmount }), m(r.serviceLinkedTotal)),
            weights = listOf(1.4f, 0.9f, 1.1f, 1.1f, 1.2f), note = EXTRAS_NOTE,
        ))
        if (details) add(ExportTable(
            sheetName = "جزئیات هزینه", title = "جزئیات هزینه (${r.lines.size} رکورد)",
            header = listOf("ردیف", "تاریخ", "دسته", "زیردسته / عنوان", "شرح", "مبلغ (تومان)"),
            rows = r.lines.mapIndexed { i, l -> listOf(n(i + 1), t(l.date), t(l.kindLabel), t(l.title), t(l.detail), m(l.amount)) },
            footer = listOf(t("جمع"), t(""), t(""), t(""), t(""), m(r.total)),
            weights = listOf(0.5f, 1.1f, 1.2f, 1.3f, 2.6f, 1.3f),
        ))
    }

    /** Income and expense side by side but never netted into one figure. */
    fun financialSummary(income: IncomeReport, expense: ExpenseReport): List<ExportTable> = listOf(
        ExportTable(
            sheetName = "جمع‌بندی درآمد", title = "جمع‌بندی مالی — درآمد",
            header = listOf("درآمد", "مبلغ (تومان)"),
            rows = listOf(listOf(t("درآمد سرویس"), m(income.serviceTotal)), listOf(t("درآمد شخصی"), m(income.personalTotal))),
            footer = listOf(t("جمع درآمد"), m(income.total)), weights = listOf(2f, 1.4f),
        ),
        ExportTable(
            sheetName = "جمع‌بندی هزینه", title = "جمع‌بندی مالی — هزینه",
            header = listOf("هزینه", "مبلغ (تومان)"),
            rows = ExpenseCategory.entries.map { c -> listOf(t(c.label), m(expense.groups.firstOrNull { it.key == c.key }?.amount ?: 0.0)) },
            footer = listOf(t("جمع هزینه"), m(expense.total)), weights = listOf(2f, 1.4f), note = EXTRAS_NOTE,
        ),
    )

    /**
     * The document's notes as short lines for the PDF «توضیحات» table (its cells are single-line):
     * split into sentences, de-duplicated, then wrapped at word boundaries.
     */
    fun noteLines(doc: ExportDocument, maxChars: Int = 90): List<String> =
        doc.tables.mapNotNull { it.note }
            .flatMap { it.split(Regex("(?<=[.؛])\\s+")) }
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .flatMap { wrap(it, maxChars) }

    fun wrap(text: String, maxChars: Int): List<String> {
        val lines = mutableListOf<String>()
        val line = StringBuilder()
        for (word in text.split(' ').filter { it.isNotEmpty() }) {
            if (line.isNotEmpty() && line.length + 1 + word.length > maxChars) { lines += line.toString(); line.clear() }
            if (line.isNotEmpty()) line.append(' ')
            line.append(word)
        }
        if (line.isNotEmpty()) lines += line.toString()
        return lines
    }

    /* ------------------------------------------------------------------ output */

    /** Thousands-grouped integer (Latin digits, like the existing PDF). */
    fun group(v: Double): String {
        if (!v.isFinite()) return "0"
        val r = Math.round(v)
        val s = kotlin.math.abs(r).toString()
        val sb = StringBuilder()
        for ((i, ch) in s.withIndex()) {
            if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
            sb.append(ch)
        }
        return if (r < 0) "-$sb" else sb.toString()
    }

    fun text(cell: ExportCell): String = when (cell) {
        is ExportCell.Text -> cell.value
        is ExportCell.Money -> group(cell.value)
        is ExportCell.Num -> if (cell.value >= 1000) group(cell.value) else ReportBuilder.trim(cell.value)
    }

    private fun xlsx(cell: ExportCell): XlsxWriter.Cell = when (cell) {
        is ExportCell.Text -> XlsxWriter.Cell.Text(cell.value)
        is ExportCell.Num -> XlsxWriter.Cell.Number(Math.round(cell.value * 100.0) / 100.0)
        is ExportCell.Money -> XlsxWriter.Cell.Money(Math.round(cell.value).toDouble())
    }

    /** The workbook: a «مشخصات» sheet, then one RTL sheet per table (totals as the last row). */
    fun workbook(doc: ExportDocument): XlsxWriter {
        val book = XlsxWriter()
        book.addSheet(XlsxWriter.Sheet(
            "مشخصات", listOf("مورد", "مقدار"),
            buildList {
                add(listOf(XlsxWriter.Cell.Text("عنوان"), XlsxWriter.Cell.Text(doc.title)))
                add(listOf(XlsxWriter.Cell.Text("فیلتر"), XlsxWriter.Cell.Text(doc.subtitle)))
                doc.tables.mapNotNull { it.note }.distinct().forEach { add(listOf(XlsxWriter.Cell.Text("توضیح"), XlsxWriter.Cell.Text(it))) }
            },
            listOf(XlsxWriter.Column(16.0), XlsxWriter.Column(90.0)), autoFilter = false,
        ))
        val used = mutableSetOf("مشخصات")
        doc.tables.forEach { table ->
            var name = XlsxWriter.sheetName(table.sheetName)
            var k = 2
            while (!used.add(name)) { name = XlsxWriter.sheetName(table.sheetName.take(27) + " $k"); k++ }
            val rows = table.rows.map { r -> r.map(::xlsx) } + listOfNotNull(table.footer?.map(::xlsx))
            val widths = table.header.map { h -> if (h.length > 14) 22.0 else 15.0 }
            book.addSheet(XlsxWriter.Sheet(name, table.header, rows, widths.map { XlsxWriter.Column(it) }, autoFilter = table.footer == null))
        }
        return book
    }
}
