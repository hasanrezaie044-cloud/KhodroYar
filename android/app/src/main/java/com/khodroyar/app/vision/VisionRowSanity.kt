package com.khodroyar.app.vision

import com.khodroyar.app.core.text.PersianInput

/**
 * 7.0.2: checks that catch a model answer that is confident but cannot be right. The token probability shown as
 * "confidence" measures how sure the model was of what it wrote, not whether it is true: on Sepahan page 143 the
 * model wrote the same date into every column at 99 %. Pure and unit-tested on that real output.
 *
 * A cell that fails a hard check becomes unreadable (value "", confidence 0, needs review) — never zero, never kept as
 * a trusted value; the raw text stays visible for the manual edit. Soft checks only ask for review.
 */
object VisionRowSanity {
    private val DATE_SHAPE = Regex("^[0-9]{2,4}\\s*[/\\-.]\\s*[0-9]{1,2}\\s*[/\\-.]\\s*[0-9]{1,2}$")
    private val NUMBER_SHAPE = Regex("^[0-9]+(?:[.,٫٬][0-9]+)*$")

    private fun norm(s: String) = PersianInput.latin(s).trim().replace(Regex("\\s+"), " ")
    private fun compact(s: String) = norm(s).replace(" ", "").replace("\u200c", "")

    /**
     * @param previous the row read just before (same page), for row-number and date order checks; null for the first.
     */
    fun check(row: ReportRowRead, previous: ReportRowRead?): ReportRowRead {
        val cells = row.cells.toMutableList()
        val rowIssues = mutableListOf<String>()

        fun fail(i: Int, why: String) {
            val c = cells[i]
            cells[i] = c.copy(value = "", readable = false, confidence = 0f, needsReview = true,
                issue = listOf(c.issue, why).filter { it.isNotEmpty() }.distinct().joinToString(" · "))
        }
        fun review(i: Int, why: String) {
            val c = cells[i]
            cells[i] = c.copy(needsReview = true, issue = listOf(c.issue, why).filter { it.isNotEmpty() }.distinct().joinToString(" · "))
        }

        // 1) The column title copied into its own cell (the model read the header instead of the row).
        cells.forEachIndexed { i, c ->
            if (c.raw.isNotBlank() && c.header.isNotBlank() && compact(c.raw) == compact(c.header)) fail(i, "عنوان ستون به‌جای مقدار")
        }

        // 2) Shape against the column: a date outside the date column is impossible; a non-number in a number column is doubtful.
        cells.forEachIndexed { i, c ->
            val text = norm(c.raw)
            if (text.isEmpty() || !cells[i].readable) return@forEachIndexed
            if (DATE_SHAPE.matches(text) && c.field != ReportField.DATE) fail(i, "تاریخ در ستونی که تاریخ نیست")
            else if (ReportField.expectsNumber(c.field, c.header) && !NUMBER_SHAPE.matches(text.replace(" ", ""))) review(i, "این ستون عدد است")
        }

        // 3) The same value in several cells of one row: the model repeated itself. Zero and one/two-digit numbers
        //    legitimately repeat (0 tolls, 0 food, 9 hours…), so only longer values count.
        //    Counted on the raw text, so a copy already rejected by (2) still condemns the copy in the date column.
        val groups = cells.withIndex().filter { (_, c) -> val k = compact(c.raw); k.length >= 3 && k.trim('0').isNotEmpty() && k.any { it.isLetterOrDigit() } }
            .groupBy { (_, c) -> compact(c.raw) }.filterValues { it.size >= 2 }
        for ((_, members) in groups) {
            if (members.size >= 3) members.forEach { (i, _) -> fail(i, "مقدار تکراری مدل در چند ستون") }
            else members.forEach { (i, c) -> if (c.field == ReportField.ORIGIN || c.field == ReportField.DESTINATION) review(i, "مبدأ و مقصد یکسان") else fail(i, "مقدار تکراری مدل") }
        }

        // 4) Row numbers run 1, 2, 3… down a page: a jump means a row was skipped, merged or read twice.
        val number = cells.firstOrNull { it.field == ReportField.ROW && it.readable }?.value?.toIntOrNull()
        val before = previous?.cells?.firstOrNull { it.field == ReportField.ROW && it.readable }?.value?.toIntOrNull()
        if (number != null && before != null && number != before + 1) rowIssues += "شمارهٔ ردیف $number پس از $before؛ ممکن است ردیفی جابه‌جا خوانده شده باشد"

        // 5) Dates on a statement do not go backwards.
        val date = cells.firstOrNull { it.field == ReportField.DATE && it.readable && it.issue.isEmpty() }?.value.orEmpty()
        val prevDate = previous?.cells?.firstOrNull { it.field == ReportField.DATE && it.readable && it.issue.isEmpty() }?.value.orEmpty()
        if (date.isNotEmpty() && prevDate.isNotEmpty() && date < prevDate) rowIssues += "تاریخ از ردیف قبل عقب‌تر است"

        // 6) A row identical to the previous one (with ≥ 3 values) was read twice.
        val values = cells.map { compact(it.raw) }
        val prevValues = previous?.cells?.map { compact(it.raw) }
        if (prevValues != null && values == prevValues && values.count { it.isNotEmpty() } >= 3) rowIssues += "عین ردیف قبل؛ احتمالاً دو بار خوانده شده"

        // 7) Mostly broken → say so plainly; the user types this row by hand.
        val filled = cells.count { it.raw.isNotBlank() }
        val broken = cells.count { !it.readable }
        if (filled > 0 && broken * 2 >= filled) rowIssues += "بیشتر خانه‌های این ردیف معتبر نیست؛ آن را دستی وارد یا حذف کنید"

        val issue = (listOf(row.issue) + rowIssues).filter { it.isNotEmpty() }.distinct().joinToString(" · ")
        return row.copy(cells = cells, issue = issue)
    }

    /** Applies [check] down a page in order (each row compared with the one before). */
    fun checkAll(rows: List<ReportRowRead>): List<ReportRowRead> {
        val out = ArrayList<ReportRowRead>(rows.size)
        for (r in rows) out += check(r, out.lastOrNull())
        return out
    }
}
