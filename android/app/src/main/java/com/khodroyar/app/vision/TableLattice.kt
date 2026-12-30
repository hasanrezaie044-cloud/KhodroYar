package com.khodroyar.app.vision

import com.khodroyar.app.scanner.core.Gray
import kotlin.math.abs

/**
 * 7.0.4: the table as a LATTICE — every row has its own column boundaries (pure; unit-tested on synthetic sheets).
 *
 * Why: [TableGrid] projects the whole page onto one axis, so a column rule must be straight and vertical over the whole
 * table. On the user's Shahrivar 1405 scan the rules drift 26–67 px from the top row to the bottom one (measured on
 * every rule), and the projection finds 2 columns instead of 11. Here the column rules are found inside each row band
 * separately and followed from a reference row up and down the page, ±[TRACK_PX] per row, so a slowly bending or
 * tilted rule is still one column. Ported 1:1 from the audited Python prototype (`lattice.py`, report pre-7.0.4).
 *
 * Row bands come from the horizontal rules (long dark runs, as in [TableGrid]); the table is the run of rows whose
 * rules agree with the reference row; the rows above it are the preamble (Sepahan title box).
 */
object TableLattice {
    /** Inclusive pixel ranges. [cells] per row are RIGHT to LEFT (Persian order); row 0 is the header row. */
    data class Lattice(
        val width: Int,
        val height: Int,
        val rows: List<IntRange>,
        val cells: List<List<IntRange>>,
        val preamble: List<IntRange>,
        /** Rules found in each row / rules of the reference row (0..1), per table row. */
        val support: List<Double>,
        val threshold: Int,
    ) {
        val columns: Int get() = cells.firstOrNull()?.size ?: 0
        val dataRows: Int get() = (rows.size - 1).coerceAtLeast(0)

        /** For code that wants one range per column (template signature, page overlay): the median over rows. */
        fun toGrid(): TableGrid.Grid {
            val cols = (0 until columns).map { c ->
                val firsts = cells.map { it[c].first }.sorted(); val lasts = cells.map { it[c].last }.sorted()
                firsts[firsts.size / 2]..lasts[lasts.size / 2]
            }
            val pre = if (preamble.isEmpty()) null else preamble.first().first..preamble.last().last
            return TableGrid.Grid(rows, cols, ruled = true, width = width, height = height, preamble = pre, rowColumns = cells)
        }

        /** Largest left-right movement of one column boundary between rows (px) — recorded in the diagnostics. */
        fun maxDrift(): Int = if (cells.isEmpty()) 0 else (0 until columns).maxOf { c ->
            val xs = cells.map { it[c].first }; xs.max() - xs.min()
        }
    }

    /** A column rule found in a row band: centre and the inclusive x-range. */
    internal data class Rule(val centre: Double, val a: Int, val b: Int)

    const val TRACK_PX = 6

    fun detect(page: Gray): Lattice? = detect(TableGrid.threshold(page), page.w, page.h, otsu(page))

    internal fun detect(ink: BooleanArray, w: Int, h: Int, threshold: Int = -1): Lattice? {
        if (w < 200 || h < 200) return null
        // Horizontal rules: ink dilated ±2 px vertically (a slightly tilted rule stays one run), gaps ≤ 6 px closed.
        val hm = dilateVertical(ink, w, h, 2)
        val cover = runsCover(hm, w, h, minRun = w / 25, gap = 3)
        val hLines = peaks(cover)
        val bands = gaps(hLines, maxOf(8, h / 140))
        if (bands.size < 3) return null
        val rules = bands.map { localRules(ink, w, it) }
        // The most common number of rules (≥ 3) is the table's; ties go to the count seen first from the top.
        val counts = LinkedHashMap<Int, Int>()
        rules.forEach { if (it.size >= 3) counts[it.size] = (counts[it.size] ?: 0) + 1 }
        val n = counts.entries.maxByOrNull { it.value }?.key ?: return null  // maxBy keeps the first of equal values
        val cand = rules.indices.filter { rules[it].size == n }
        val refI = cand[cand.size / 2]
        val (pos, hits) = track(rules, refI)
        val table = bands.indices.filter { hits[it] >= 0.6 * n }
        if (table.size < 2) return null
        val first = table.first(); val last = table.last()
        var rowsOut = (first..last).map { bands[it] }
        var cellsOut = (first..last).map { i ->
            val ru = pos[i]
            (0 until ru.size - 1).map { k -> (ru[k].second + 1)..(ru[k + 1].first - 1) }.reversed()
        }
        // Drop an edge column that holds no ink in any data row or is a sliver (outer frame doubled by a margin line).
        val k = cellsOut.first().size
        fun inkFrac(r: IntRange, c: IntRange): Double {
            if (c.last - c.first <= 6 || r.last - r.first <= 6) return 0.0
            var n1 = 0; var tot = 0
            for (y in r.first + 3..r.last - 3) for (x in c.first + 3..c.last - 3) { if (y in 0 until h && x in 0 until w && ink[y * w + x]) n1++; tot++ }
            return if (tot == 0) 0.0 else n1.toDouble() / tot
        }
        val keep = (0 until k).filter { j ->
            val edge = j == 0 || j == k - 1
            !(edge && ((1 until rowsOut.size).maxOfOrNull { inkFrac(rowsOut[it], cellsOut[it][j]) }.let { (it ?: 0.0) < 0.01 } ||
                cellsOut.minOf { it[j].last - it[j].first } < 12))
        }
        cellsOut = cellsOut.map { cs -> keep.map { cs[it] } }
        if (keep.size < 2) return null
        // Any degenerate cell (rules crossing) makes the lattice unusable rather than silently wrong.
        if (cellsOut.any { cs -> cs.any { it.last < it.first } }) return null
        rowsOut = rowsOut.toList()
        val support = (first..last).map { hits[it].toDouble() / n }
        return Lattice(w, h, rowsOut, cellsOut, bands.subList(0, first).toList(), support, threshold)
    }

    private fun otsu(g: Gray): Int {
        val hist = IntArray(256); for (b in g.data) hist[b.toInt() and 0xFF]++
        val total = g.data.size.toDouble(); var sum = 0.0
        for (i in 0..255) sum += i * hist[i].toDouble()
        var sumB = 0.0; var wB = 0.0; var best = 0.0; var t = 128
        for (i in 0..255) {
            wB += hist[i]; if (wB == 0.0) continue
            val wF = total - wB; if (wF == 0.0) break
            sumB += i * hist[i].toDouble()
            val d = sumB / wB - (sum - sumB) / wF
            val between = wB * wF * d * d
            if (between > best) { best = between; t = i }
        }
        return t
    }

    internal fun dilateVertical(ink: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (x in 0 until w) {
            var last = -1_000_000  // y of the most recent ink pixel at or above the scan position (+ look-ahead)
            // two sweeps: down then up
            for (y in 0 until h) { if (ink[y * w + x]) last = y; if (y - last <= r) out[y * w + x] = true }
            last = 1_000_000
            for (y in h - 1 downTo 0) { if (ink[y * w + x]) last = y; if (last - y <= r) out[y * w + x] = true }
        }
        return out
    }

    /** Per scan line: share of pixels inside dark runs ≥ [minRun] after closing gaps ≤ 2·[gap] px. */
    internal fun runsCover(m: BooleanArray, w: Int, h: Int, minRun: Int, gap: Int): DoubleArray {
        val out = DoubleArray(h)
        for (y in 0 until h) {
            var covered = 0; var runStart = -1; var runEnd = -1
            var x = 0
            while (x < w) {
                if (m[y * w + x]) {
                    val s = x
                    while (x + 1 < w && m[y * w + x + 1]) x++
                    if (runStart >= 0 && s - runEnd - 1 <= 2 * gap) runEnd = x
                    else { if (runStart >= 0 && runEnd - runStart + 1 >= minRun) covered += runEnd - runStart + 1; runStart = s; runEnd = x }
                }
                x++
            }
            if (runStart >= 0 && runEnd - runStart + 1 >= minRun) covered += runEnd - runStart + 1
            out[y] = covered.toDouble() / w
        }
        return out
    }

    internal fun peaks(cover: DoubleArray, rel: Double = 0.3, floor: Double = 0.2): List<IntRange> {
        val mx = cover.maxOrNull() ?: return emptyList()
        if (mx < floor) return emptyList()
        val lim = maxOf(floor * 0.5, mx * rel)
        val out = mutableListOf<IntRange>()
        var i = 0
        while (i < cover.size) {
            if (cover[i] >= lim) {
                val s = i
                while (i + 1 < cover.size && cover[i + 1] >= lim * 0.6) i++
                out += s..i
            }
            i++
        }
        return out
    }

    internal fun gaps(lines: List<IntRange>, minSize: Int): List<IntRange> =
        lines.zipWithNext().map { (a, b) -> (a.last + 1)..(b.first - 1) }.filter { it.last - it.first + 1 >= minSize }

    /** Column rules inside one row band: x positions dark in ≥ 90 % of the band's middle (±1 px tolerance). */
    internal fun localRules(ink: BooleanArray, w: Int, band: IntRange): List<Rule> {
        val pad = maxOf(2, (band.last - band.first + 1) / 8)
        val y0 = band.first + pad; val y1 = band.last - pad
        if (y1 < y0) return emptyList()
        val rowsN = y1 - y0 + 1
        val count = IntArray(w)
        for (y in y0..y1) {
            val o = y * w
            for (x in 0 until w) if (ink[o + x] || (x > 0 && ink[o + x - 1]) || (x + 1 < w && ink[o + x + 1])) count[x]++
        }
        val out = mutableListOf<IntArray>()
        for (x in 0 until w) {
            if (count[x].toDouble() / rowsN < 0.9) continue
            val lastRun = out.lastOrNull()
            if (lastRun != null && x - lastRun[1] <= 2) lastRun[1] = x else out += intArrayOf(x, x)
        }
        return out.map { Rule((it[0] + it[1]) / 2.0, it[0], it[1]) }
    }

    /** Follows the reference row's rules up and down; a rule missing in a row keeps its previous position. */
    internal fun track(rules: List<List<Rule>>, refI: Int): Pair<List<List<Pair<Int, Int>>>, IntArray> {
        val n = rules.size
        val pos = arrayOfNulls<List<Pair<Int, Int>>>(n)
        val hits = IntArray(n)
        pos[refI] = rules[refI].map { it.a to it.b }; hits[refI] = rules[refI].size
        for (order in listOf((refI + 1 until n).toList(), (refI - 1 downTo 0).toList())) {
            var prev = pos[refI]!!
            for (i in order) {
                var hit = 0
                val cur = prev.map { (a, b) ->
                    val c = (a + b) / 2.0
                    val best = rules[i].filter { abs(it.centre - c) <= TRACK_PX }.minByOrNull { abs(it.centre - c) }
                    if (best != null) { hit++; best.a to best.b } else a to b
                }
                pos[i] = cur; hits[i] = hit; prev = cur
            }
        }
        return pos.map { it!! } to hits
    }
}
