package com.khodroyar.app.vision

import com.khodroyar.app.scanner.core.Gray
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 7.0.3: the images handed to the model (pure; unit-tested).
 *
 * Why column crops: on the Sepahan page the 7.0.2 band read (header + 3 whole rows, 1600 px wide) came back with the
 * header titles in LEFT-to-RIGHT order (سری … تاریخ, «ردیف» dropped) and rows with 16 values for 11 columns, so every
 * value landed under the wrong title. A crop of ONE column (or one cell) has no left/right order to get wrong: the
 * model only lists cells top to bottom, and each crop can be enlarged so the printed digits are big for the model.
 */
object VisionCrops {
    /** Printed row height (px) the model sees after enlarging; Sepahan rows are ≈ 46 px at the 2400 px working size. */
    const val TARGET_ROW_PX = 72.0
    const val MAX_UPSCALE = 3.0
    /** Qwen3-VL: 16 px patches merged 2×2 → one vision token per 32 × 32 px. */
    const val PX_PER_TOKEN = 32
    /** Kept well under VisionSession.IMAGE_MAX_TOKENS (1024) so llama.cpp never shrinks the crop again. */
    const val MAX_TOKENS = 900
    /** Separator kept around each piece so the ruling line between two cells stays visible. */
    const val PAD = 3

    fun tokens(w: Int, h: Int): Int = ((w + PX_PER_TOKEN - 1) / PX_PER_TOKEN) * ((h + PX_PER_TOKEN - 1) / PX_PER_TOKEN)

    /** Scale so a printed row is ≈ [TARGET_ROW_PX] tall, never above [MAX_UPSCALE], shrunk until ≤ [MAX_TOKENS]. */
    fun scaleFor(rowHeights: List<Int>, width: Int, stackedHeight: Int): Double {
        val median = rowHeights.sorted().let { if (it.isEmpty()) TARGET_ROW_PX.toInt() else it[it.size / 2] }.coerceAtLeast(1)
        var s = (TARGET_ROW_PX / median).coerceIn(1.0, MAX_UPSCALE)
        while (s > 0.25 && tokens((width * s).roundToInt(), (stackedHeight * s).roundToInt()) > MAX_TOKENS) s *= 0.9
        return s
    }

    /** The pieces as they are stacked: each row range widened by [PAD] (inside the page). */
    fun pieces(page: Gray, rows: List<IntRange>): List<IntRange> =
        rows.map { r -> (r.first - PAD).coerceAtLeast(0)..(r.last + PAD).coerceAtMost(page.h - 1) }

    /**
     * Crops columns [x] (inclusive pixel range) of the given row ranges, stacks them top to bottom and resamples by
     * [scale] (bilinear when enlarging, box-average when shrinking). Returns a new grey image.
     */
    fun stack(page: Gray, x: IntRange, rows: List<IntRange>, scale: Double): Gray {
        val left = x.first.coerceIn(0, page.w - 1)
        val right = (x.last + 1).coerceIn(left + 1, page.w)
        val pieces = pieces(page, rows)
        val srcRows = IntArray(pieces.sumOf { it.last - it.first + 1 }).also { a -> var k = 0; pieces.forEach { p -> for (y in p) a[k++] = y } }
        val srcW = right - left
        val srcH = srcRows.size
        val w = (srcW * scale).roundToInt().coerceAtLeast(16)
        val h = (srcH * scale).roundToInt().coerceAtLeast(16)
        val out = ByteArray(w * h)
        val sx = srcW.toDouble() / w
        val sy = srcH.toDouble() / h
        fun px(xx: Int, vy: Int): Int = page.data[srcRows[vy.coerceIn(0, srcH - 1)] * page.w + left + xx.coerceIn(0, srcW - 1)].toInt() and 0xFF
        for (y in 0 until h) {
            for (xx in 0 until w) {
                val v = if (scale >= 1.0) {
                    val fx = (xx + 0.5) * sx - 0.5; val fy = (y + 0.5) * sy - 0.5
                    val x0 = floor(fx).toInt(); val y0 = floor(fy).toInt()
                    val ax = fx - x0; val ay = fy - y0
                    val top = px(x0, y0) * (1 - ax) + px(x0 + 1, y0) * ax
                    val bottom = px(x0, y0 + 1) * (1 - ax) + px(x0 + 1, y0 + 1) * ax
                    (top * (1 - ay) + bottom * ay).roundToInt()
                } else {
                    val x0 = (xx * sx).toInt(); val x1 = ((xx + 1) * sx).toInt().coerceAtLeast(x0 + 1).coerceAtMost(srcW)
                    val y0 = (y * sy).toInt(); val y1 = ((y + 1) * sy).toInt().coerceAtLeast(y0 + 1).coerceAtMost(srcH)
                    var sum = 0; var n = 0
                    for (vy in y0 until y1) for (vx in x0 until x1) { sum += px(vx, vy); n++ }
                    sum / n.coerceAtLeast(1)
                }
                out[y * w + xx] = v.coerceIn(0, 255).toByte()
            }
        }
        return Gray(w, h, out)
    }

    /**
     * 7.0.4: one strip made of each row's OWN column span ([spans][i] for [rows][i], each widened by [PAD] lines
     * above and below), left-aligned on white. Returns the strip and the rows' ranges inside it, ready for [stack].
     * Needed because the rules of a scanned sheet bend: one x-range for 10 rows cut neighbouring columns into the crop.
     */
    fun stitch(page: Gray, spans: List<IntRange>, rows: List<IntRange>): Pair<Gray, List<IntRange>> {
        require(spans.size == rows.size)
        val clipped = spans.map { it.first.coerceIn(0, page.w - 1)..it.last.coerceIn(0, page.w - 1) }
        val w = clipped.maxOf { it.last - it.first + 1 }.coerceAtLeast(1)
        val pieces = pieces(page, rows)
        val h = pieces.sumOf { it.last - it.first + 1 }
        val out = ByteArray(w * h) { 255.toByte() }
        val inner = ArrayList<IntRange>(rows.size)
        var y = 0
        for (i in rows.indices) {
            val p = pieces[i]; val x = clipped[i]
            for (sy in p) {
                System.arraycopy(page.data, sy * page.w + x.first, out, (y + sy - p.first) * w, x.last - x.first + 1)
            }
            inner += (y + rows[i].first - p.first)..(y + rows[i].last - p.first)
            y += p.last - p.first + 1
        }
        return Gray(w, h, out) to inner
    }

    /** Grey → packed RGB for the native engine. */
    fun rgb(g: Gray): ByteArray {
        val out = ByteArray(g.w * g.h * 3)
        for (i in 0 until g.w * g.h) { val v = g.data[i]; out[i * 3] = v; out[i * 3 + 1] = v; out[i * 3 + 2] = v }
        return out
    }

    /**
     * Dark pixels inside a cell, the ruling lines excluded (2 px in from the column lines, 3 px from the row lines).
     * Only an exact 0 counts as blank: a Persian zero is a single dot of a few pixels next to the column line
     * (Sepahan hotel/food/toll columns), so any ink at all is sent to the model.
     */
    fun ink(mask: BooleanArray, pageW: Int, row: IntRange, col: IntRange): Int {
        // Too small to look inside: never call such a cell blank, let the model read it.
        if (row.last - row.first < 8 || col.last - col.first < 6) return 1
        var n = 0
        for (y in row.first + 3..row.last - 3) for (x in col.first + 2..col.last - 2) if (mask[y * pageW + x]) n++
        return n
    }
}
