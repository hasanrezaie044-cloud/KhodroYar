package com.khodroyar.app.vision

import com.khodroyar.app.core.text.PersianInput
import com.khodroyar.app.scanner.core.Gray

/**
 * 7.0.4: everything the classical (model-free) reader knows about one page (pure; unit-tested):
 * the [TableLattice], the self-taught [DigitReader], the date column and a quality score.
 *
 * The score is used to choose between the page as photographed/scanned and the perspective-rectified page. It does
 * not need the true values: the dates of a mission report are real Jalali days and run forward down the page, so the
 * number of valid dates in order ([datesOrdered]) is high only when the digits are really being read. Measured on the
 * three test pages (report pre-7.0.4 and its follow-up): it picked the better of the two pages in all three cases.
 */
class ClassicTable private constructor(
    val page: Gray,
    val lattice: TableLattice.Lattice,
    val ink: BooleanArray,
    val reader: DigitReader,
    /** Column (RTL index) whose cells are dates (most cells with 10 glyphs); null when none looks like one. */
    val dateColumn: Int?,
    /** Data rows whose date cell has any ink. */
    val datesInked: Int,
    val datesValid: Int,
    /** Longest run (not necessarily adjacent) of valid dates that never goes back in time. */
    val datesOrdered: Int,
    val elapsedMs: Long,
) {
    val ready: Boolean get() = reader.ready

    /** Higher is better: ordered dates first, then matched row numbers. */
    val score: Int get() = if (!ready) -1 else datesOrdered * 1000 + (reader.calibration?.rowsMatched ?: 0)

    /**
     * Good enough to skip perspective rectification: the row numbers calibrate on ≥ 90 % of the rows AND ≥ 90 % of
     * the inked date cells are valid dates in order. Without a date column the reading cannot be verified, so the
     * rectified page is tried too (measured: a low-resolution phone photo calibrated 36/40 row numbers unrectified but
     * read only 215/320 cells; rectified it read 309/320 and its dates were found and in order).
     */
    val confident: Boolean get() {
        val cal = reader.calibration ?: return false
        if (!ready || cal.rowsMatched < 0.9 * cal.rowsTotal) return false
        return dateColumn != null && datesInked > 0 && datesOrdered >= 0.9 * datesInked
    }

    fun summary(): Map<String, Any?> = linkedMapOf(
        "rows" to lattice.rows.size, "columns" to lattice.columns, "preambleBands" to lattice.preamble.size,
        "maxRuleDriftPx" to lattice.maxDrift(), "rowColumn" to reader.rowColumn,
        "digitHeightPx" to reader.digitHeight, "zeroDotAreaPx" to reader.dotArea,
        "firstRowNumber" to reader.calibration?.let { it.offset + 1 },
        "rowNumbersMatched" to reader.calibration?.let { "${it.rowsMatched}/${it.rowsTotal}" },
        "templatesPerDigit" to reader.calibration?.templates?.entries?.joinToString(",") { "${it.key}:${it.value}" },
        "templateAgreement" to reader.calibration?.agreement,
        "digitsMissing" to reader.calibration?.digitsMissing?.joinToString(""),
        "dateColumn" to dateColumn, "datesInked" to datesInked, "datesValid" to datesValid, "datesOrdered" to datesOrdered,
        "ready" to ready, "confident" to confident, "score" to score, "ms" to elapsedMs,
    )

    companion object {
        /** Lattice → reader → date column → score. Null when no lattice is found. */
        fun analyse(page: Gray, preferredRowColumn: Int? = null): ClassicTable? {
            val started = System.currentTimeMillis()
            val lattice = TableLattice.detect(page) ?: return null
            if (lattice.dataRows < 2 || lattice.columns < 3) return null
            val ink = BooleanArray(page.w * page.h) { (page.data[it].toInt() and 0xFF) <= lattice.threshold }
            val reader = DigitReader.findRowColumn(ink, page.w, page.h, lattice, preferredRowColumn) ?: return null
            var dateColumn: Int? = null
            var inked = 0; var valid = 0; var ordered = 0
            if (reader.ready) {
                dateColumn = findDateColumn(reader, lattice)
                if (dateColumn != null) {
                    reader.learnSlashes(dateColumn)
                    val inkedRows = (1 until lattice.rows.size).filter { r -> reader.cell(r, dateColumn).count() > 0 }
                    val dates = inkedRows.mapNotNull { r -> validDate(reader.read(r, dateColumn, date = true).text) }
                    inked = inkedRows.size
                    valid = dates.size
                    ordered = longestNonDecreasing(dates)
                }
            }
            return ClassicTable(page, lattice, ink, reader, dateColumn, inked, valid, ordered, System.currentTimeMillis() - started)
        }

        /** The column where most cells hold exactly 10 glyphs (yyyy/mm/dd), if that is ≥ 30 % of the rows. */
        internal fun findDateColumn(reader: DigitReader, lattice: TableLattice.Lattice): Int? {
            val rows = lattice.rows.size - 1
            val counts = (0 until lattice.columns).filter { it != reader.rowColumn }.associateWith { c ->
                (1 until lattice.rows.size).count { r -> reader.glyphsOf(r, c).size == 10 }
            }
            val best = counts.maxByOrNull { it.value } ?: return null
            return if (best.value >= 0.3 * rows) best.key else null
        }

        /** "1405/08/02" → the normalised date when it is a real Jalali day, else null. */
        internal fun validDate(text: String): String? = if (Regex("^[0-9]{4}/[0-9]{2}/[0-9]{2}$").matches(text)) PersianInput.date(text) else null

        internal fun longestNonDecreasing(values: List<String>): Int {
            val tails = ArrayList<String>()
            for (v in values) {
                // first tail strictly greater than v (bisect_right)
                var lo = 0; var hi = tails.size
                while (lo < hi) { val mid = (lo + hi) / 2; if (tails[mid] <= v) lo = mid + 1 else hi = mid }
                if (lo == tails.size) tails += v else tails[lo] = v
            }
            return tails.size
        }
    }
}
