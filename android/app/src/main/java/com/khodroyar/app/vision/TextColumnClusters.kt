package com.khodroyar.app.vision

import kotlin.math.abs
import kotlin.math.ln

/**
 * 7.0.4: groups the cells of a text column (مبداء / مقصد) that print the same word, so the model reads ONE cell per
 * group instead of every row (pure; unit-tested). Ported 1:1 from the audited prototype (`clus.py`): every group was
 * pure on the three test pages (Aban 5 + 8 groups, Ordibehesht 3 + 10, Shahrivar 2 + 6 for 40 rows each).
 *
 * A cell's signature is its ink cropped to the ink's bounding box, resized to 96×24 and blurred. A cell joins the
 * first group whose first member is ≥ [MIN_SIMILARITY] alike and has nearly the same width/height ratio; otherwise it
 * starts a new group. Purity is not guaranteed on every future sheet, so a group's value is shown for review when the
 * model's own confidence is low, and the user can still edit any single cell.
 */
object TextColumnClusters {
    const val MIN_SIMILARITY = 0.80
    const val MAX_LOG_ASPECT = 0.25

    data class Group(val rows: List<Int>) {
        /** The member handed to the model. */
        val representative: Int get() = rows.first()
    }

    data class Result(val groups: List<Group>, val blank: List<Int>, val tiny: List<Int>)

    /**
     * 7.0.5: ink touching the top/bottom of a cell and shorter than this share of it is a tail crossing the rule from
     * the row above/below. Measured on 8 renderings (3 pages + the phone photo): 95 → 80 groups, still 0 impure
     * members against the audited text truth; the phone photo 15 → 9 groups (6 fewer model calls). 0.5 dropped real
     * letters on Ordibehesht (169 groups, 2 impure).
     */
    const val EDGE_TAIL = 0.3
    /** Ink farther than this many cell heights from the word… */
    const val STRAY_GAP = 1.0
    /** …and with less than this share of the word's ink is a stray mark (a stroke from another row, a dot). */
    const val STRAY_SHARE = 0.3

    /** The word itself: tails from the neighbouring rows dropped, then small runs of ink far from the word. */
    internal fun mainInk(gs: List<GlyphOps.Glyph>, w: Int, h: Int): List<GlyphOps.Glyph> {
        val inner = gs.filterNot { (it.y0 <= 1 || it.y1 >= h - 1) && it.h < EDGE_TAIL * h }.ifEmpty { return gs }
        val runs = mutableListOf<MutableList<GlyphOps.Glyph>>()
        for (g in inner.sortedBy { it.x0 }) {
            val last = runs.lastOrNull()
            if (last != null && g.x0 - last.maxOf { it.x1 } <= STRAY_GAP * h) last += g else runs += mutableListOf(g)
        }
        val biggest = runs.maxOf { r -> r.sumOf { it.area } }
        return runs.filter { r -> r.sumOf { it.area } >= STRAY_SHARE * biggest }.flatten()
    }

    /** 7.0.6: public, as the key of [GlyphMemory] carried by [ReportCell.glyph]. */
    class Signature(val v: DoubleArray, val aspect: Double)

    internal fun signature(a: GlyphOps.Mask): Signature? {
        // Specks (< 8 px components) are dropped first, then tails and stray marks ([mainInk]).
        val keep = GlyphOps.Mask(a.w, a.h)
        mainInk(GlyphOps.glyphs(a, minArea = 8, dropRules = false), a.w, a.h).forEach { g ->
            for (y in 0 until g.h) for (x in 0 until g.w) if (g.mask[x, y]) keep.px[(g.y0 + y) * a.w + g.x0 + x] = true
        }
        var n = 0; var x0 = a.w; var x1 = -1; var y0 = a.h; var y1 = -1
        for (y in 0 until a.h) for (x in 0 until a.w) if (keep[x, y]) { n++; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
        if (n < 15) return null
        val w = x1 - x0 + 1; val h = y1 - y0 + 1
        val src = IntArray(w * h) { if (keep[x0 + it % w, y0 + it / w]) 255 else 0 }
        val img = GlyphOps.gaussianBlur(GlyphOps.resize(src, w, h, 96, 24), 96, 24, 1.0)
        return Signature(GlyphOps.normalised(img), w.toDouble() / h)
    }

    /**
     * Groups data rows `1 until rows` of [column]; [cell] gives the rule-free ink of a cell (as [DigitReader.cell]).
     * Rows without any ink are [Result.blank]; rows with only a few pixels of ink are [Result.tiny] (read one by one).
     */
    internal fun group(rows: Int, cell: (Int) -> GlyphOps.Mask): Result {
        data class G(val sig: Signature, val members: MutableList<Int>)
        val groups = mutableListOf<G>(); val blank = mutableListOf<Int>(); val tiny = mutableListOf<Int>()
        for (r in 1 until rows) {
            val a = cell(r)
            if (a.count() == 0) { blank += r; continue }
            val s = signature(a)
            if (s == null) { tiny += r; continue }
            var best = -1; var bs = 0.0
            groups.forEachIndexed { k, g ->
                val sim = GlyphOps.dot(g.sig.v, s.v)
                if (sim > bs && abs(ln(s.aspect / g.sig.aspect)) < MAX_LOG_ASPECT) { best = k; bs = sim }
            }
            if (best >= 0 && bs >= MIN_SIMILARITY) groups[best].members += r else groups += G(s, mutableListOf(r))
        }
        return Result(groups.map { Group(it.members.toList()) }, blank, tiny)
    }
}
