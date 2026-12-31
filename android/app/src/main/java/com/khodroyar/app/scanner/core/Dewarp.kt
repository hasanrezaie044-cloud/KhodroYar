package com.khodroyar.app.scanner.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 7.1.0 «صاف‌کن هوشمند» — the pure-Kotlin half of the UVDoc page unwarping (the network itself runs in native code,
 * see src/main/cpp/uvdoc.cpp; the weights are downloaded on demand).
 *
 * UVDoc looks at the sheet (with a little of the desk around it) at 488×712 and predicts a 31×45 grid: for every
 * point of the flat page, where it lies in the picture. Here: choosing that region ([region]), building the network
 * input from the colour picture ([input]) and resampling the full-resolution grey picture through the grid
 * ([unwarp]; bilinear grid upsampling and bilinear sampling, align_corners = true, as in the reference code).
 *
 * Measured on the owner's phone photo of آبان (cells read correctly, of 360): rule flatten 345; UVDoc on the frame
 * region + 8 % 346, + rule flatten 349. On the same page bent hard on purpose (140 px bow + 40 px wave) the rule
 * flatten finds no trustworthy bend and the reader gets 1/198; UVDoc + rule flatten 327/360.
 */
object Dewarp {
    const val IN_W = 488
    const val IN_H = 712
    const val GRID_W = 31
    const val GRID_H = 45
    const val GRID_SIZE = 2 * GRID_W * GRID_H

    /** Margin around a detected sheet / table frame given to the network (it expects some background). */
    const val PAPER_MARGIN = 0.03
    const val FRAME_MARGIN = 0.08
    /** White border added around the unwarped page so the frame search sees all four rules. */
    const val OUTPUT_MARGIN = 0.03

    /** The network: planar RGB 3×[IN_H]×[IN_W] in 0..1 → grid 2×[GRID_H]×[GRID_W] (x plane, y plane) or null. */
    fun interface GridModel {
        fun predict(rgb: FloatArray): FloatArray?
    }

    /** Pixel rectangle [x0, x1) × [y0, y1). */
    data class Box(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        val w: Int get() = x1 - x0
        val h: Int get() = y1 - y0
        fun scaled(f: Double, maxW: Int, maxH: Int) = Box(
            (x0 * f).roundToInt().coerceIn(0, maxW - 1), (y0 * f).roundToInt().coerceIn(0, maxH - 1),
            (x1 * f).roundToInt().coerceIn(1, maxW), (y1 * f).roundToInt().coerceIn(1, maxH))
    }

    /**
     * What the network sees, in picture pixels: the sheet + [PAPER_MARGIN] when it was found, else the table frame +
     * [FRAME_MARGIN], else the whole picture. (The whole picture of a sheet lying on a desk reads worse — 341 vs 349 —
     * because the page then covers less of the 488×712 input.)
     */
    fun region(w: Int, h: Int, paper: DocumentDetector.Quad?, frame: DocumentDetector.Quad?): Box {
        val q = paper ?: frame ?: return Box(0, 0, w, h)
        val margin = if (paper != null) PAPER_MARGIN else FRAME_MARGIN
        val x0 = q.x.min(); val x1 = q.x.max(); val y0 = q.y.min(); val y1 = q.y.max()
        val m = max(x1 - x0, y1 - y0) * margin
        val box = Box(floor(x0 - m).toInt().coerceIn(0, w - 1), floor(y0 - m).toInt().coerceIn(0, h - 1),
            (x1 + m).toInt().coerceIn(1, w), (y1 + m).toInt().coerceIn(1, h))
        return if (box.w < 64 || box.h < 64) Box(0, 0, w, h) else box
    }

    /**
     * The network input: [box] of [color] area-averaged to [IN_W]×[IN_H], planar R, G, B in 0..1. (The weights were
     * trained on resized photos; averaging keeps fine print from aliasing into noise.)
     */
    fun input(color: ArgbImage, box: Box): FloatArray {
        val out = FloatArray(3 * IN_W * IN_H)
        val plane = IN_W * IN_H
        val sx = box.w.toDouble() / IN_W
        val sy = box.h.toDouble() / IN_H
        val xa = IntArray(IN_W); val xb = IntArray(IN_W)
        for (x in 0 until IN_W) {
            xa[x] = (box.x0 + floor(x * sx).toInt()).coerceIn(box.x0, box.x1 - 1)
            xb[x] = max(xa[x] + 1, min(box.x1, box.x0 + floor((x + 1) * sx).toInt()))
        }
        for (y in 0 until IN_H) {
            val ya = (box.y0 + floor(y * sy).toInt()).coerceIn(box.y0, box.y1 - 1)
            val yb = max(ya + 1, min(box.y1, box.y0 + floor((y + 1) * sy).toInt()))
            for (x in 0 until IN_W) {
                var r = 0L; var g = 0L; var b = 0L
                for (yy in ya until yb) {
                    val row = yy * color.w
                    for (xx in xa[x] until xb[x]) {
                        val p = color.data[row + xx]
                        r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
                    }
                }
                val n = ((yb - ya) * (xb[x] - xa[x])).toFloat() * 255f
                val i = y * IN_W + x
                out[i] = r / n; out[plane + i] = g / n; out[2 * plane + i] = b / n
            }
        }
        return out
    }

    /**
     * A usable grid: the right size, finite, inside the picture (with slack), and keeping the page's orientation — the
     * x coordinate grows along every row and y down every column for at least 90 % of the steps. A model that went
     * wrong (corrupt file, a picture with no page) fails this and the scanner keeps the rule-based result.
     */
    fun gridSane(grid: FloatArray?): Boolean {
        if (grid == null || grid.size != GRID_SIZE) return false
        val plane = GRID_W * GRID_H
        for (v in grid) if (!v.isFinite() || abs(v) > 1.25f) return false
        var good = 0; var total = 0
        for (gy in 0 until GRID_H) for (gx in 0 until GRID_W) {
            val i = gy * GRID_W + gx
            if (gx + 1 < GRID_W) { total++; if (grid[i + 1] > grid[i]) good++ }
            if (gy + 1 < GRID_H) { total++; if (grid[plane + i + GRID_W] > grid[plane + i]) good++ }
        }
        if (good < 0.9 * total) return false
        // The page must not collapse: the grid spans at least a third of the region both ways.
        val spanX = grid[GRID_W - 1] - grid[0]
        val spanY = grid[plane + (GRID_H - 1) * GRID_W] - grid[plane]
        return spanX > 0.66f && spanY > 0.66f
    }

    /**
     * [src] (the full-resolution grey picture) resampled through [grid] predicted for [box]: the flat page at the
     * region's size, plus a white border of [OUTPUT_MARGIN]. Points the grid sends outside the picture become white.
     */
    fun unwarp(src: Gray, box: Box, grid: FloatArray): Gray {
        val ow = box.w; val oh = box.h
        val m = (max(ow, oh) * OUTPUT_MARGIN).roundToInt()
        val tw = ow + 2 * m; val th = oh + 2 * m
        val out = ByteArray(tw * th) { -1 }
        val plane = GRID_W * GRID_H
        val gxScale = (GRID_W - 1).toDouble() / max(1, ow - 1)
        val gyScale = (GRID_H - 1).toDouble() / max(1, oh - 1)
        val rowX = DoubleArray(GRID_W); val rowY = DoubleArray(GRID_W)
        val bx = (box.w - 1) / 2.0; val by = (box.h - 1) / 2.0
        for (y in 0 until oh) {
            // The grid interpolated to this output row once (bilinear = rows, then along the row).
            val fy = y * gyScale
            val g0 = min(floor(fy).toInt(), GRID_H - 2); val ty = fy - g0
            for (gx in 0 until GRID_W) {
                val a = g0 * GRID_W + gx; val b = a + GRID_W
                rowX[gx] = grid[a] * (1 - ty) + grid[b] * ty
                rowY[gx] = grid[plane + a] * (1 - ty) + grid[plane + b] * ty
            }
            val dst = (y + m) * tw + m
            for (x in 0 until ow) {
                val fx = x * gxScale
                val c0 = min(floor(fx).toInt(), GRID_W - 2); val tx = fx - c0
                val nx = rowX[c0] * (1 - tx) + rowX[c0 + 1] * tx
                val ny = rowY[c0] * (1 - tx) + rowY[c0 + 1] * tx
                // align_corners = true: −1 → pixel 0, +1 → pixel (size − 1) of the region.
                val px = box.x0 + (nx + 1) * bx
                val py = box.y0 + (ny + 1) * by
                out[dst + x] = sample(src, px, py)
            }
        }
        return Gray(tw, th, out)
    }

    private fun sample(g: Gray, x: Double, y: Double): Byte {
        if (x < 0 || y < 0 || x > g.w - 1 || y > g.h - 1) return -1
        val x0 = min(x.toInt(), g.w - 2).coerceAtLeast(0); val y0 = min(y.toInt(), g.h - 2).coerceAtLeast(0)
        val fx = x - x0; val fy = y - y0
        val i = y0 * g.w + x0
        val d = g.data
        val a = d[i].toInt() and 0xFF; val b = d[i + 1].toInt() and 0xFF
        val c = d[i + g.w].toInt() and 0xFF; val e = d[i + g.w + 1].toInt() and 0xFF
        val v = (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + e * fx) * fy
        return v.roundToInt().coerceIn(0, 255).toByte()
    }
}
