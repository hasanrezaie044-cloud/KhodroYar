package com.khodroyar.app.vision

import java.math.BigDecimal

/**
 * 7.0.7: the «جمع» (totals) row at the foot of a report sheet (pure; unit-tested).
 *
 * The Mordad 1405 CamScanner page (33 trips) ends with a row that has no row number and no date but 4900 in the
 * kilometre column and 140 in the hours column — the sums of the 33 rows — and «جمع» written in the destination
 * column. 7.0.6 read it as trip 34 (and asked the model for the word «جمع»). Now that row is recognised, kept out of
 * the trips, and its printed sums are compared with the sums of the rows: a free checksum for the km and hours
 * columns that stays live while the user corrects cells.
 *
 * A row is the totals row only when ALL of these hold:
 * - it is the last row with any number in it, below the last row that has a row number;
 * - its row-number cell and its date cell are blank;
 * - at least one of its numbers equals the sum of that column above it, or is at least [LARGE_FACTOR] times the
 *   largest value of that column (a sum is much larger than any single trip even when one cell was misread).
 */
object ReportTotals {
    const val LARGE_FACTOR = 2

    /** A printed total: grid column (RTL, 0-based) and the value as read. */
    data class Column(val column: Int, val printed: String)

    /** Printed total vs the sum of the rows as they are now; [sum] null when a cell of the column is not a number. */
    data class Check(val column: Int, val header: String, val printed: String, val sum: String?, val matches: Boolean)

    /**
     * [values]: per data row (top to bottom) the read text of every grid column (null/blank = empty). Returns the
     * 0-based index of the totals row, or null.
     */
    fun find(values: List<List<String?>>, rowColumn: Int, dateColumn: Int?, numberColumns: List<Int>): Int? {
        fun blank(r: Int, c: Int?) = c == null || values[r].getOrNull(c).isNullOrBlank()
        val lastNumbered = values.indices.lastOrNull { !blank(it, rowColumn) } ?: return null
        val candidate = values.indices.lastOrNull { r -> numberColumns.any { !blank(r, it) } } ?: return null
        if (candidate <= lastNumbered || !blank(candidate, rowColumn) || !blank(candidate, dateColumn)) return null
        val above = 0 until candidate
        val evidence = numberColumns.any { c ->
            val printed = number(values[candidate].getOrNull(c)) ?: return@any false
            if (printed.signum() <= 0) return@any false
            val column = above.mapNotNull { number(values[it].getOrNull(c)) }
            if (column.isEmpty()) return@any false
            column.fold(BigDecimal.ZERO, BigDecimal::add).compareTo(printed) == 0 ||
                printed >= column.max().multiply(BigDecimal(LARGE_FACTOR))
        }
        return if (evidence) candidate else null
    }

    /** The printed totals of row [r] (non-blank cells of [numberColumns]). */
    fun columns(values: List<List<String?>>, r: Int, numberColumns: List<Int>): List<Column> =
        numberColumns.mapNotNull { c -> values[r].getOrNull(c)?.takeIf { it.isNotBlank() }?.let { Column(c, it) } }

    /** Compares every printed total with the sum of [rows] as they stand (blank cells count as nothing). */
    fun check(totals: List<Column>, rows: List<ReportRowRead>, headers: List<String>): List<Check> = totals.map { t ->
        var sum: BigDecimal? = BigDecimal.ZERO
        for (row in rows) {
            val cell = row.cells.getOrNull(t.column) ?: continue
            if (cell.value.isBlank() && cell.readable) continue
            val v = number(cell.value)
            sum = if (v == null || sum == null) null else sum.add(v)
        }
        val printed = number(t.printed)
        Check(t.column, headers.getOrElse(t.column) { "" }, t.printed, sum?.let { display(it) },
            sum != null && printed != null && sum.compareTo(printed) == 0)
    }

    private fun display(v: BigDecimal): String = v.stripTrailingZeros().toPlainString()

    internal fun number(text: String?): BigDecimal? {
        val s = text?.trim()?.replace(",", "")?.replace("٬", "")?.replace('٫', '.') ?: return null
        return if (Regex("^[0-9]+(\\.[0-9]+)?$").matches(s)) s.toBigDecimalOrNull() else null
    }
}
