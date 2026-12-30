package com.khodroyar.app.vision

import com.khodroyar.app.scanner.core.Gray

/**
 * Finds the table structure of a rectified, enhanced page (pure; unit-tested on synthetic pages).
 *
 * Ruled forms: printed ruling lines are long dark runs. Rows whose long-run coverage is high are horizontal
 * rules; columns are found the same way inside the table's vertical span. Rows/columns are the gaps
 * between consecutive rules. Unruled pages fall back to blank-line valleys of the ink profile (rows only;
 * one column spanning the width), and the caller flags the result as less certain.
 */
object TableGrid {
    data class Grid(
        /** Pixel ranges of table rows, top to bottom (header first when present). */
        val rows: List<IntRange>,
        /** Pixel ranges of columns from RIGHT to LEFT (Persian reading order). */
        val columns: List<IntRange>,
        val ruled: Boolean,
        val width: Int,
        val height: Int,
    ) {
        fun box(row: IntRange, col: IntRange) = CellBox(col.first.toFloat() / width, row.first.toFloat() / height,
            (col.last + 1).toFloat() / width, (row.last + 1).toFloat() / height)
        fun rowBox(row: IntRange) = CellBox(columns.minOf { it.first }.toFloat() / width, row.first.toFloat() / height,
            (columns.maxOf { it.last } + 1).toFloat() / width, (row.last + 1).toFloat() / height)
        /** Column boundaries as fractions of the table width (template signature). */
        fun columnSignature(): List<Float> {
            val left = columns.minOf { it.first }; val right = columns.maxOf { it.last } + 1
            val span = (right - left).coerceAtLeast(1).toFloat()
            return columns.map { (it.last + 1 - left) / span }
        }
    }

    fun detect(page: Gray): Grid? {
        val w = page.w; val h = page.h
        if (w < 200 || h < 200) return null
        val ink = threshold(page)
        val hLines = lines(ink, w, h, horizontal = true, minRun = w / 25, minCoverage = 0.30)
        if (hLines.size >= 3) {
            val top = hLines.first().first; val bottom = hLines.last().last
            val vLines = lines(ink, w, h, horizontal = false, minRun = ((bottom - top) / 20).coerceAtLeast(10), minCoverage = 0.30,
                from = top, to = bottom)
            val rows = gaps(hLines, minSize = (h / 140).coerceAtLeast(8))
            val cols = if (vLines.size >= 2) gaps(vLines, minSize = (w / 80).coerceAtLeast(8)).reversed() else listOf(0 until w)
            if (rows.isNotEmpty()) return Grid(rows, cols, ruled = vLines.size >= 2, width = w, height = h)
        }
        // Unruled fallback: text lines separated by blank valleys.
        val rows = textRows(ink, w, h)
        return if (rows.size >= 2) Grid(rows, listOf(0 until w), ruled = false, width = w, height = h) else null
    }

    /**
     * 7.0.1: true when a ruled grid looks like a report photographed sideways. Printed report cells hold horizontal
     * text, so they are wider than tall; turned 90° the "rows" become tall and the "columns" thin. Needs ≥ 3 rows and
     * ≥ 3 columns so a single wide box or a two-column note never triggers a turn.
     */
    fun looksSideways(grid: Grid): Boolean {
        if (!grid.ruled || grid.rows.size < 3 || grid.columns.size < 3) return false
        return median(grid.rows.map { it.last - it.first + 1 }) > SIDEWAYS_RATIO * median(grid.columns.map { it.last - it.first + 1 })
    }

    /**
     * How strongly the grid has its header at the top: the header row of these reports is taller than a data row,
     * so (first-row height − last-row height) / median row height. Used only to choose between the two quarter
     * turns of a sideways page; ≈ 0 means "no evidence either way".
     */
    fun headerAtTopScore(grid: Grid): Double {
        if (grid.rows.size < 3) return 0.0
        val heights = grid.rows.map { it.last - it.first + 1 }
        val m = median(heights).coerceAtLeast(1.0)
        return (heights.first() - heights.last()) / m
    }

    private fun median(values: List<Int>): Double {
        val s = values.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2].toDouble() else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    /** Row height must exceed column width by this factor to count as sideways (normal reports are ≪ 1). */
    const val SIDEWAYS_RATIO = 1.3

    /** Dark-pixel mask using a global Otsu threshold (the page is already shadow-corrected by the scanner). */
    internal fun threshold(g: Gray): BooleanArray {
        val hist = IntArray(256)
        for (b in g.data) hist[b.toInt() and 0xFF]++
        val total = g.data.size.toDouble()
        var sum = 0.0
        for (i in 0..255) sum += i * hist[i].toDouble()
        var sumB = 0.0; var wB = 0.0; var best = 0.0; var t = 128
        for (i in 0..255) {
            wB += hist[i]; if (wB == 0.0) continue
            val wF = total - wB; if (wF == 0.0) break
            sumB += i * hist[i].toDouble()
            val mB = sumB / wB; val mF = (sum - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; t = i }
        }
        return BooleanArray(g.data.size) { (g.data[it].toInt() and 0xFF) <= t }
    }

    /**
     * For each scan line, the share of pixels inside dark runs of at least [minRun]. Lines above [minCoverage]
     * of the longest-covered line (and above an absolute floor) are rules; adjacent ones merge.
     */
    internal fun lines(ink: BooleanArray, w: Int, h: Int, horizontal: Boolean, minRun: Int, minCoverage: Double,
        from: Int = 0, to: Int = if (horizontal) w - 1 else h - 1): List<IntRange> {
        val n = if (horizontal) h else w
        val len = if (horizontal) w else (to - from + 1)
        val cover = DoubleArray(n)
        for (i in 0 until n) {
            var run = 0; var covered = 0
            val start = if (horizontal) 0 else from
            val stop = if (horizontal) w - 1 else to
            for (j in start..stop + 1) {
                val dark = j <= stop && (if (horizontal) ink[i * w + j] else ink[j * w + i])
                if (dark) run++ else { if (run >= minRun) covered += run; run = 0 }
            }
            cover[i] = covered.toDouble() / len
        }
        val max = cover.maxOrNull() ?: 0.0
        if (max < 0.2) return emptyList()
        val limit = maxOf(0.2, max * minCoverage)
        val out = mutableListOf<IntRange>()
        var i = 0
        while (i < n) {
            if (cover[i] >= limit) {
                val s = i
                while (i + 1 < n && cover[i + 1] >= limit * 0.6) i++
                out += s..i
            }
            i++
        }
        return out
    }

    /** Spaces between consecutive rules, dropping slivers smaller than [minSize]. */
    internal fun gaps(rules: List<IntRange>, minSize: Int): List<IntRange> =
        rules.zipWithNext().map { (a, b) -> (a.last + 1)..(b.first - 1) }.filter { it.last - it.first + 1 >= minSize }

    internal fun textRows(ink: BooleanArray, w: Int, h: Int): List<IntRange> {
        val profile = IntArray(h) { y -> var c = 0; for (x in 0 until w) if (ink[y * w + x]) c++; c }
        val floor = (w * 0.004).toInt().coerceAtLeast(2)
        val out = mutableListOf<IntRange>()
        var y = 0
        while (y < h) {
            if (profile[y] > floor) {
                val s = y
                while (y + 1 < h && profile[y + 1] > floor) y++
                if (y - s + 1 >= (h / 200).coerceAtLeast(6)) out += (s - 2).coerceAtLeast(0)..(y + 2).coerceAtMost(h - 1)
            }
            y++
        }
        return out
    }
}
