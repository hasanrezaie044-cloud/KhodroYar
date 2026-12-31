package com.khodroyar.app.vision

import com.khodroyar.app.vision.GlyphOps.Glyph
import com.khodroyar.app.vision.GlyphOps.Mask
import kotlin.math.roundToInt

/**
 * 7.0.4: classical reader of the printed digits of one page (pure; no model; unit-tested on synthetic sheets).
 *
 * The page teaches itself: the «ردیف» column prints the row numbers in order, so its glyphs are labelled digits in
 * the page's own font, size and print quality. They become the templates; every other digit on the page is the
 * template it resembles most (cosine similarity of a 32×32 blurred glyph). A Persian zero is a dot (small glyph);
 * the slash of a date is told apart by position (10 glyphs = yyyy/mm/dd) or by slash templates from the date column.
 * Nothing depends on one month's values: only on the printed row numbers, which every Sepahan sheet has.
 *
 * Ported 1:1 from the audited Python prototype (`reader.py`, `score.py`; report pre-7.0.4: 303/320, 315/320 and
 * 312/320 numeric cells strictly correct on the three test pages, without excluding any cell). New here: the
 * first row number may be any value ([Calibration.offset], e.g. 41 on a second page), chosen by the glyph-count
 * pattern of the column and the agreement of the templates it produces.
 */
class DigitReader private constructor(
    private val ink: BooleanArray,
    private val pageW: Int,
    private val pageH: Int,
    val lattice: TableLattice.Lattice,
    val rowColumn: Int,
) {
    /** Median digit height (px) measured on the row-number column. */
    var digitHeight = DEFAULT_H; private set
    /** Median area of a zero dot (px). */
    var dotArea = 12.0; private set
    var calibration: Calibration? = null; private set
    private var labels: List<Char> = emptyList()
    private var feats: List<DoubleArray> = emptyList()
    private var slash: List<DoubleArray> = emptyList()

    /**
     * [latinZero] (7.1.2): the row numbers print a full-height Latin «0» (10, 20, 30 …) instead of the Persian dot «٠»,
     * so «0» was learned as an ordinary template digit.
     */
    data class Calibration(val offset: Int, val rowsMatched: Int, val rowsTotal: Int, val templates: Map<Char, Int>, val agreement: Double,
                           val latinZero: Boolean = false) {
        val digitsMissing: List<Char> get() = ('1'..'9').filter { (templates[it] ?: 0) == 0 }
    }

    /** One glyph's decision, for the diagnostic report. */
    data class GlyphRead(val label: Char, val how: String, val margin: Double?, val x0: Int, val y0: Int, val w: Int, val h: Int, val area: Int)

    /**
     * [text] as printed (Latin digits, '/' in dates), "" for a cell without glyphs. [margin] = similarity of the best
     * template minus the best template of another digit (lowest over the cell's glyphs); null when no glyph needed a
     * template (only zeros / empty). A small margin means two digits looked alike.
     */
    data class CellRead(val text: String, val margin: Double?, val glyphs: List<GlyphRead>)

    // ------------------------------------------------------------------ cell crops

    /**
     * Ink of one cell: the cell widened by 1 px (rows) and 6 px (columns) so the ruling is long enough to recognise,
     * ruling erased (vertical runs > 1.5 digit heights, horizontal runs > 3), then cut 3 px inside the cell.
     */
    internal fun cell(r: Int, c: Int, h: Double = digitHeight): Mask {
        val row = lattice.rows[r]; val col = lattice.cells[r][c]
        val ay0 = row.first - 1; val ay1 = row.last + 1; val ax0 = col.first - 6; val ax1 = col.last + 6
        val a = Mask(ax1 - ax0 + 1, ay1 - ay0 + 1)
        for (y in ay0..ay1) for (x in ax0..ax1) if (y in 0 until pageH && x in 0 until pageW && ink[y * pageW + x]) a.px[(y - ay0) * a.w + (x - ax0)] = true
        val cleaned = GlyphOps.eraseRules(a, (1.5 * h).toInt() + 1, (3 * h).toInt() + 1)
        val pad = 3
        val y0 = 1 + pad; val y1 = a.h - 1 - pad; val x0 = 6 + pad; val x1 = a.w - 6 - pad
        if (y1 <= y0 || x1 <= x0) return Mask(1, 1)
        val out = Mask(x1 - x0, y1 - y0)
        for (y in 0 until out.h) for (x in 0 until out.w) out.px[y * out.w + x] = cleaned.px[(y + y0) * a.w + x + x0]
        return out
    }

    /** Drops specks, stamps and lines that are not digits or zero dots; keeps the glyphs of one number together. */
    internal fun clean(gs: List<Glyph>): List<Glyph> {
        val h = digitHeight
        val big = gs.filter { it.h >= 0.6 * h && it.h <= 1.6 * h && it.w <= 3 * h }
        return gs.filter { o ->
            if (o.h > 1.6 * h || o.w > 3 * h) return@filter false
            if (o.h < 0.6 * h) {
                if (o.area < SPECK_OF_DOT * dotArea || o.h < 2 || o.w < 2) return@filter false
                if (o.area > 3 * dotArea && o.h < 0.3 * h) return@filter false
                // 7.0.7: a small glyph must sit inside the band of the digits NEXT to it (within one run gap). 7.0.6
                // used every digit of the cell: a stray stroke at the far end of the cell (the phone photo's Aban
                // row 29) moved the band and dropped the real zero dot, so the stroke was read as «5».
                val near = big.filter { b -> maxOf(b.x0, o.x0) - minOf(b.x1, o.x1) <= RUN_GAP * h }
                if (near.isNotEmpty()) {
                    val top = GlyphOps.median(near.map { it.y0.toDouble() }); val bot = GlyphOps.median(near.map { it.y1.toDouble() })
                    if (!(o.cy >= top + 0.2 * (bot - top) && o.cy <= bot + 2)) return@filter false
                }
            }
            true
        }
    }

    /** Glyph runs: neighbours closer than [RUN_GAP] digit heights belong to one printed number. */
    internal fun runs(gs: List<Glyph>): List<List<Glyph>> {
        val out = mutableListOf<MutableList<Glyph>>()
        for (o in gs.sortedBy { it.x0 }) {
            val last = out.lastOrNull()
            if (last != null && o.x0 - last.maxOf { it.x1 } <= RUN_GAP * digitHeight) last += o else out += mutableListOf(o)
        }
        return out
    }

    private val anchors = HashMap<Int, Double?>()
    /** Typical distance (px) from a value's right end to the cell's right edge in column [c] (cells with one run). */
    private fun anchor(c: Int): Double? = anchors.getOrPut(c) {
        val d = (1 until lattice.rows.size).mapNotNull { r ->
            val m = cell(r, c); val rs = runs(rawGlyphs(r, c, m)); if (rs.size == 1) (m.w - rs[0].maxOf { it.x1 }).toDouble() else null
        }
        if (d.size < 5) null else GlyphOps.median(d)
    }

    private fun rawGlyphs(r: Int, c: Int, m: Mask = cell(r, c)): List<Glyph> = clean(GlyphOps.merge(join(GlyphOps.glyphs(m))))

    /**
     * Joins the pieces of a stroke broken at a faint joint (phone photo: «8» → «0/1», «080/»): boxes ≤ [JOIN_GAP_PX]
     * apart whose union is still one digit in size, one piece being partial ([JOIN_PART]) and neither a zero dot.
     */
    internal fun join(gs: List<Glyph>): List<Glyph> {
        val h = digitHeight
        val out = gs.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            loop@ for (i in out.indices) for (j in i + 1 until out.size) {
                val a = out[i]; val b = out[j]
                val dx = maxOf(a.x0, b.x0) - minOf(a.x1, b.x1); val dy = maxOf(a.y0, b.y0) - minOf(a.y1, b.y1)
                if (dx > JOIN_GAP_PX || dy > JOIN_GAP_PX) continue
                val x0 = minOf(a.x0, b.x0); val x1 = maxOf(a.x1, b.x1); val y0 = minOf(a.y0, b.y0); val y1 = maxOf(a.y1, b.y1)
                if (y1 - y0 > 1.3 * h || x1 - x0 > 1.0 * h) continue
                if (minOf(a.h, b.h) < 0.3 * h && minOf(a.w, b.w) <= 0.4 * h) continue
                if (minOf(a.h, b.h) >= JOIN_PART * h) continue
                val m = Mask(x1 - x0, y1 - y0)
                for (q in listOf(a, b)) for (yy in 0 until q.h) for (xx in 0 until q.w) if (q.mask[xx, yy]) m.px[(q.y0 - y0 + yy) * m.w + (q.x0 - x0 + xx)] = true
                out[i] = Glyph(x0, y0, x1, y1, a.area + b.area, m); out.removeAt(j); changed = true; break@loop
            }
        }
        return out.sortedBy { it.x0 }
    }

    /**
     * The glyphs of one value. 7.0.5: when the cell holds separate runs of glyphs (a stray mark, the tail of the
     * neighbouring row's number), the run whose right end sits where this column's values usually end is kept
     * (7.0.4 kept everything within 2.5 digit heights of the median — «25103», «200» for «80» on the phone photo).
     */
    internal fun glyphsOf(r: Int, c: Int): List<Glyph> {
        val m = cell(r, c)
        val gs = rawGlyphs(r, c, m)
        val rs = runs(gs)
        if (rs.size <= 1) return gs
        val a = anchor(c) ?: return rs.maxBy { run -> run.sumOf { it.area } }
        return rs.minBy { run -> kotlin.math.abs((m.w - run.maxOf { it.x1 }) - a) }
    }

    /**
     * 7.0.7: the cell holds a mark too large to be a digit (a punch hole, a stamp, a blot) — [clean] drops it, and a
     * digit touching it is dropped with it. Measured: the punch holes of the Mordad CamScanner page took the «1» of
     * «1639» and the «4» of «4146»; the Shahrivar scan's blots sit on cells whose number is illegible.
     */
    fun blotted(r: Int, c: Int): Boolean {
        val h = digitHeight
        return GlyphOps.merge(join(GlyphOps.glyphs(cell(r, c)))).any { it.h > 1.6 * h || it.w > 3 * h }
    }

    /**
     * 7.0.4: how many inked data cells of column [c] look like printed digits (every glyph ≤ 1.2 digit heights wide and
     * ≤ 1.5 high) → (digit-like, inked). Measured on the three test pages: digit columns 0.98–1.00, the مبداء/مقصد word
     * columns 0.03–0.45 — so the split into digit/text columns does not depend on the model reading the titles.
     */
    fun digitShape(c: Int): Pair<Int, Int> {
        var inked = 0; var like = 0
        for (r in 1 until lattice.rows.size) {
            val gs = glyphsOf(r, c)
            if (gs.isEmpty()) continue
            inked++
            if (gs.all { (it.x1 - it.x0 + 1) <= 1.2 * digitHeight && (it.y1 - it.y0 + 1) <= 1.5 * digitHeight }) like++
        }
        return like to inked
    }

    /** 32×32 blurred, normalised glyph image + its aspect ratio (the feature the templates are compared with). */
    internal fun feat(o: Glyph, s: Int = 32): DoubleArray {
        val sc = s.toDouble() / maxOf(o.h, 1)
        val nw = Math.rint(o.w * sc).toInt().coerceIn(1, s)
        val src = IntArray(o.w * o.h) { if (o.mask.px[it]) 255 else 0 }
        val resized = GlyphOps.resize(src, o.w, o.h, nw, s)
        val canvas = IntArray(s * s)
        val left = (s - nw) / 2
        for (y in 0 until s) for (x in 0 until nw) canvas[y * s + left + x] = resized[y * nw + x]
        val v = GlyphOps.normalised(GlyphOps.gaussianBlur(canvas, s, s, 1.2))
        return v + doubleArrayOf(o.w.toDouble() / o.h - 0.5)
    }

    // ------------------------------------------------------------------ calibration

    private data class Sample(val big: List<Glyph>, val small: List<Glyph>)

    private fun calibrate() {
        val n = lattice.rows.size
        if (n < 2) return
        // Digit height: median glyph height in the row-number column, measured with the default height first.
        val hs = (1 until n).flatMap { r -> GlyphOps.glyphs(cell(r, rowColumn, DEFAULT_H)).map { it.h.toDouble() } }
        digitHeight = if (hs.isEmpty()) DEFAULT_H else GlyphOps.median(hs)
        val samples = (1 until n).map { r ->
            val gs = GlyphOps.merge(GlyphOps.glyphs(cell(r, rowColumn)))
            Sample(gs.filter { it.h >= 0.6 * digitHeight }, gs.filter { it.h < 0.6 * digitHeight && it.area >= 6 })
        }
        // Persian zero: «٠» is a small dot, so a number has one big glyph per non-zero digit plus dots.
        fun matches(s: Sample, number: Int): Boolean {
            val want = number.toString(); val nz = want.count { it != '0' }
            return s.big.size == nz && s.big.size + s.small.size >= want.length
        }
        // 7.1.2 Latin zero (1403 forms, a possible 1406 form): «0» is a full-height glyph like any other digit.
        fun matchesLatin(s: Sample, number: Int): Boolean = s.big.size == number.toString().length
        // First row number: the offset whose digit-count pattern fits the most rows; ties broken by template agreement.
        val scored = (0..MAX_OFFSET).map { k -> k to samples.indices.count { matches(samples[it], it + 1 + k) } }
        val scoredLatin = (0..MAX_OFFSET).map { k -> k to samples.indices.count { matchesLatin(samples[it], it + 1 + k) } }
        // Latin only when it explains strictly more rows: below row 10 both agree, and on a Persian page «10» is one
        // big glyph + a dot, which the Latin pattern (two big glyphs) never fits — Persian pages keep the 7.1.1 path.
        val latin = scoredLatin.maxOf { it.second } > scored.maxOf { it.second }
        val use = if (latin) scoredLatin else scored
        val fits: (Sample, Int) -> Boolean = if (latin) ::matchesLatin else ::matches
        val best = use.maxOf { it.second }
        if (best == 0) return
        val candidates = use.filter { it.second == best }.map { it.first }.take(MAX_TIES)
        val built = candidates.map { k -> build(samples, k, fits, latin) }
        val chosen = built.maxWithOrNull(compareBy<Built> { it.agreement }.thenBy { -it.offset }) ?: return
        labels = chosen.labels; feats = chosen.feats; dotArea = chosen.dotArea
        calibration = Calibration(chosen.offset, best, samples.size, labels.groupingBy { it }.eachCount().toSortedMap(), chosen.agreement, latin)
    }

    private class Built(val offset: Int, val labels: List<Char>, val feats: List<DoubleArray>, val dotArea: Double, val agreement: Double)

    private fun build(samples: List<Sample>, k: Int, matches: (Sample, Int) -> Boolean, latinZero: Boolean = false): Built {
        val ls = mutableListOf<Char>(); val fs = mutableListOf<DoubleArray>(); val dots = mutableListOf<Double>()
        samples.forEachIndexed { i, s ->
            val want = (i + 1 + k).toString()
            if (!matches(s, i + 1 + k)) return@forEachIndexed
            s.big.zip((if (latinZero) want else want.filter { it != '0' }).toList()).forEach { (o, ch) -> ls += ch; fs += feat(o) }
            if ('0' in want && s.small.isNotEmpty()) dots += s.small.maxOf { it.area }.toDouble()
        }
        // Agreement: share of templates whose nearest other template carries the same digit (leave-one-out).
        var agree = 0
        for (i in fs.indices) {
            var bestJ = -1; var bestS = -2.0
            for (j in fs.indices) if (j != i) { val s = GlyphOps.dot(fs[i], fs[j]); if (s > bestS) { bestS = s; bestJ = j } }
            if (bestJ >= 0 && ls[bestJ] == ls[i]) agree++
        }
        return Built(k, ls, fs, if (dots.isEmpty()) 12.0 else GlyphOps.median(dots), if (fs.size < 2) 0.0 else agree.toDouble() / fs.size)
    }

    /** Slash templates from a date column: in cells of exactly 10 glyphs (yyyy/mm/dd) glyphs 5 and 8 are the slashes. */
    fun learnSlashes(dateColumn: Int) {
        val out = mutableListOf<DoubleArray>()
        for (r in 1 until lattice.rows.size) {
            val gs = glyphsOf(r, dateColumn)
            if (gs.size == 10) { out += feat(gs[4]); out += feat(gs[7]) }
            if (out.size >= 8) break
        }
        slash = out
    }

    /** True when every digit 1–9 has at least one template; otherwise numbers are not read classically. */
    val ready: Boolean get() = calibration != null && calibration!!.digitsMissing.isEmpty()

    // ------------------------------------------------------------------ reading

    private fun classify(o: Glyph, allowSlash: Boolean): Pair<Char, Double> {
        val f = feat(o)
        var bestL = '?'; var bestS = Double.NEGATIVE_INFINITY
        val sims = ArrayList<Pair<Char, Double>>(feats.size + slash.size)
        feats.forEachIndexed { i, t -> sims += labels[i] to GlyphOps.dot(t, f) }
        if (allowSlash) slash.forEach { t -> sims += '/' to GlyphOps.dot(t, f) }
        for ((l, s) in sims) if (s > bestS) { bestS = s; bestL = l }
        val second = sims.filter { it.first != bestL }.maxOfOrNull { it.second } ?: 0.0
        return bestL to (bestS - second)
    }

    /** Reads data row [r] (1-based lattice row), column [c]. [date] = the date column (slashes allowed). */
    fun read(r: Int, c: Int, date: Boolean = false): CellRead {
        val gs = glyphsOf(r, c)
        val sb = StringBuilder(); var margin = Double.MAX_VALUE; val det = mutableListOf<GlyphRead>()
        val positional = date && gs.size == 10
        gs.forEachIndexed { k, o ->
            val (label, how, m) = when {
                positional && (k == 4 || k == 7) -> Triple('/', "position", null)
                o.h < 0.6 * digitHeight -> Triple('0', "dot", null)
                else -> classify(o, allowSlash = date && !positional).let { (l, mg) -> Triple(l, "template", mg) }
            }
            if (m != null) margin = minOf(margin, m)
            sb.append(label)
            det += GlyphRead(label, how, m?.let { (it * 10000).roundToInt() / 10000.0 }, o.x0, o.y0, o.w, o.h, o.area)
        }
        return CellRead(sb.toString(), if (margin == Double.MAX_VALUE) null else margin, det)
    }

    companion object {
        /** Digit height assumed before it is measured (px at the 1300–2400 px working size of the test pages). */
        const val DEFAULT_H = 17.0
        /**
         * 7.0.5 (measured on 8 renderings of the 3 test pages + the Aban phone photo, 2560 numeric cells): a small
         * glyph below this share of a zero dot's area is a speck (7.0.4: 0.25 — kept «0» tails such as «260»).
         */
        const val SPECK_OF_DOT = 0.5
        /** Pieces of a stroke at most this many px apart are joined (a «8» printed in two halves read as «0/1»). */
        const val JOIN_GAP_PX = 1
        /** …and only when one piece is shorter than this share of a digit (two whole glyphs are never joined). */
        const val JOIN_PART = 0.75
        /** Glyphs farther apart than this many digit heights are separate runs; the cell keeps the run at its usual place. */
        const val RUN_GAP = 1.5
        /** Largest first row number tried (a report continued over many pages). */
        const val MAX_OFFSET = 960
        private const val MAX_TIES = 12

        /**
         * Builds the reader for a page whose lattice is known; [rowColumn] is the column printing the row numbers.
         * Never null — check [ready] (and [calibration]) before trusting it.
         */
        fun create(ink: BooleanArray, pageW: Int, pageH: Int, lattice: TableLattice.Lattice, rowColumn: Int): DigitReader =
            DigitReader(ink, pageW, pageH, lattice, rowColumn).also { it.calibrate() }

        /**
         * Tries [preferred] first, then the outer columns, and keeps the column whose row numbers calibrate best
         * (most rows matched). For a page where the header could not be read reliably.
         */
        fun findRowColumn(ink: BooleanArray, pageW: Int, pageH: Int, lattice: TableLattice.Lattice, preferred: Int?): DigitReader? {
            val order = listOfNotNull(preferred, 0, lattice.columns - 1).distinct().filter { it in 0 until lattice.columns }
            var best: DigitReader? = null
            for (c in order) {
                val r = create(ink, pageW, pageH, lattice, c)
                val cal = r.calibration ?: continue
                if (best == null || cal.rowsMatched > best.calibration!!.rowsMatched) best = r
                if (r.ready && cal.rowsMatched >= 0.6 * cal.rowsTotal) break
            }
            return best
        }
    }
}
