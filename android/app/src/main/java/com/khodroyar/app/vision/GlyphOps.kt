package com.khodroyar.app.vision

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 7.0.4: small binary-image tools of the classical digit reader (pure; unit-tested).
 *
 * The resize and blur reproduce Pillow's `BILINEAR` resample and `GaussianBlur` (3 box passes per axis, 8-bit
 * fixed point), because the reader was validated with them in the audited Python prototype.
 */
internal object GlyphOps {
    /** Binary image, row-major, true = ink. */
    class Mask(val w: Int, val h: Int, val px: BooleanArray = BooleanArray(w * h)) {
        operator fun get(x: Int, y: Int) = px[y * w + x]
        fun count(): Int = px.count { it }
    }

    /** One connected glyph: bounding box ([x1], [y1] exclusive), area and its own pixels inside the box. */
    class Glyph(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val area: Int, val mask: Mask) {
        val w: Int get() = x1 - x0
        val h: Int get() = y1 - y0
        val cx: Double get() = (x0 + x1) / 2.0
        val cy: Double get() = (y0 + y1) / 2.0
    }

    /**
     * 8-connected components in raster order of their first pixel; components < [minArea] px dropped, and so are
     * remnants of a ruling line (as tall as the crop and ≤ 4 px wide, or as wide and ≤ 4 px tall). Sorted by left edge.
     */
    fun glyphs(b: Mask, minArea: Int = 6, dropRules: Boolean = true): List<Glyph> {
        val label = IntArray(b.w * b.h)
        val out = mutableListOf<Glyph>()
        val stack = IntArray(b.w * b.h)
        var next = 0
        for (start in 0 until b.w * b.h) {
            if (!b.px[start] || label[start] != 0) continue
            next++
            var sp = 0; stack[sp++] = start; label[start] = next
            var x0 = Int.MAX_VALUE; var y0 = Int.MAX_VALUE; var x1 = -1; var y1 = -1; var area = 0
            val members = ArrayList<Int>()
            while (sp > 0) {
                val p = stack[--sp]; members += p; area++
                val px = p % b.w; val py = p / b.w
                if (px < x0) x0 = px; if (px > x1) x1 = px; if (py < y0) y0 = py; if (py > y1) y1 = py
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = px + dx; val ny = py + dy
                    if (nx < 0 || ny < 0 || nx >= b.w || ny >= b.h) continue
                    val q = ny * b.w + nx
                    if (b.px[q] && label[q] == 0) { label[q] = next; stack[sp++] = q }
                }
            }
            if (area < minArea) continue
            val gw = x1 - x0 + 1; val gh = y1 - y0 + 1
            if (dropRules && gh >= b.h - 1 && gw <= 4) continue
            if (dropRules && gw >= b.w - 2 && gh <= 4) continue
            val m = Mask(gw, gh)
            for (p in members) m.px[(p / b.w - y0) * gw + (p % b.w - x0)] = true
            out += Glyph(x0, y0, x1 + 1, y1 + 1, area, m)
        }
        return out.sortedBy { it.x0 } // stable: ties keep raster order
    }

    /** Joins glyphs that overlap horizontally by ≥ half the narrower one (a digit printed in two pieces). */
    fun merge(gs: List<Glyph>): List<Glyph> {
        val out = mutableListOf<Glyph>()
        for (o in gs) {
            val p = out.lastOrNull()
            if (p != null) {
                val ov = min(p.x1, o.x1) - max(p.x0, o.x0)
                if (ov >= 0.5 * min(p.w, o.w)) {
                    val x0 = min(p.x0, o.x0); val x1 = max(p.x1, o.x1); val y0 = min(p.y0, o.y0); val y1 = max(p.y1, o.y1)
                    val m = Mask(x1 - x0, y1 - y0)
                    for (q in listOf(p, o)) for (yy in 0 until q.h) for (xx in 0 until q.w)
                        if (q.mask[xx, yy]) m.px[(q.y0 - y0 + yy) * m.w + (q.x0 - x0 + xx)] = true
                    out[out.size - 1] = Glyph(x0, y0, x1, y1, p.area + o.area, m)
                    continue
                }
            }
            out += o
        }
        return out
    }

    /** Removes vertical runs ≥ [vLen] and horizontal runs ≥ [hLen] (ruling lines), both measured on the input. */
    fun eraseRules(a: Mask, vLen: Int, hLen: Int): Mask {
        val kill = BooleanArray(a.w * a.h)
        for (x in 0 until a.w) {
            var y = 0
            while (y < a.h) {
                if (a[x, y]) { val s = y; while (y + 1 < a.h && a[x, y + 1]) y++; if (y - s + 1 >= vLen) for (k in s..y) kill[k * a.w + x] = true }
                y++
            }
        }
        for (y in 0 until a.h) {
            var x = 0
            while (x < a.w) {
                if (a[x, y]) { val s = x; while (x + 1 < a.w && a[x + 1, y]) x++; if (x - s + 1 >= hLen) for (k in s..x) kill[y * a.w + k] = true }
                x++
            }
        }
        return Mask(a.w, a.h, BooleanArray(a.w * a.h) { a.px[it] && !kill[it] })
    }

    // ------------------------------------------------------------------ Pillow-compatible resample and blur

    private const val PRECISION_BITS = 32 - 8 - 2

    private class Coeffs(val bounds: IntArray, val k: Array<IntArray>)

    /** Pillow `ImagingResample` coefficients for the triangle (bilinear) filter, 8-bit fixed point. */
    private fun coeffs(inSize: Int, outSize: Int): Coeffs {
        val scale = inSize.toDouble() / outSize
        val filterscale = max(scale, 1.0)
        val support = 1.0 * filterscale
        val ss = 1.0 / filterscale
        val bounds = IntArray(outSize * 2)
        val ks = Array(outSize) { xx ->
            val center = (xx + 0.5) * scale
            val xmin = max((center - support + 0.5).toInt(), 0)
            val xmax = min((center + support + 0.5).toInt(), inSize) - xmin
            val w = DoubleArray(xmax) { x -> val t = (x + xmin - center + 0.5) * ss; val a = kotlin.math.abs(t); if (a < 1.0) 1.0 - a else 0.0 }
            val sum = w.sum()
            bounds[xx * 2] = xmin; bounds[xx * 2 + 1] = xmax
            IntArray(xmax) { x -> val v = if (sum != 0.0) w[x] / sum else 0.0; if (v < 0) (-0.5 + v * (1 shl PRECISION_BITS)).toInt() else (0.5 + v * (1 shl PRECISION_BITS)).toInt() }
        }
        return Coeffs(bounds, ks)
    }

    private fun clip8(v: Long): Int { val s = (v shr PRECISION_BITS).toInt(); return if (s < 0) 0 else if (s > 255) 255 else s }

    /** 8-bit grey resize (Pillow `Image.resize(..., BILINEAR)`): horizontal pass first, then vertical. */
    fun resize(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
        var cur = src; var cw = sw
        if (dw != sw) {
            val c = coeffs(sw, dw)
            val out = IntArray(dw * sh)
            for (y in 0 until sh) for (xx in 0 until dw) {
                val xmin = c.bounds[xx * 2]; val n = c.bounds[xx * 2 + 1]; val k = c.k[xx]
                var acc = 1L shl (PRECISION_BITS - 1)
                for (x in 0 until n) acc += cur[y * cw + xmin + x].toLong() * k[x]
                out[y * dw + xx] = clip8(acc)
            }
            cur = out; cw = dw
        }
        if (dh != sh) {
            val c = coeffs(sh, dh)
            val out = IntArray(cw * dh)
            for (yy in 0 until dh) {
                val ymin = c.bounds[yy * 2]; val n = c.bounds[yy * 2 + 1]; val k = c.k[yy]
                for (x in 0 until cw) {
                    var acc = 1L shl (PRECISION_BITS - 1)
                    for (y in 0 until n) acc += cur[(ymin + y) * cw + x].toLong() * k[y]
                    out[yy * cw + x] = clip8(acc)
                }
            }
            cur = out
        }
        return cur
    }

    /** Pillow's box radius for a Gaussian of [radius] made of [passes] box blurs. */
    internal fun boxRadius(radius: Double, passes: Int = 3): Double {
        val sigma2 = radius * radius / passes
        val l0 = sqrt(12.0 * sigma2 + 1.0)
        val l = floor((l0 - 1.0) / 2.0)
        var a = (2 * l + 1) * (l * (l + 1) - 3 * sigma2)
        a /= 6 * (sigma2 - (l + 1) * (l + 1))
        return l + a
    }

    /** Pillow `GaussianBlur(radius)` on an 8-bit grey image (3 box passes horizontally, then 3 vertically, edges clamped). */
    fun gaussianBlur(src: IntArray, w: Int, h: Int, radius: Double): IntArray {
        val fr = boxRadius(radius)
        val r = fr.toInt()
        val ww = ((1L shl 24) / (fr * 2 + 1)).toLong()
        val fw = ((1L shl 24) - (r * 2 + 1) * ww) / 2
        var cur = src.copyOf()
        fun line(get: (Int) -> Int, n: Int, put: (Int, Int) -> Unit) {
            for (x in 0 until n) {
                var acc = 0L
                for (k in -r..r) acc += get((x + k).coerceIn(0, n - 1))
                val bulk = acc * ww + (get((x - r - 1).coerceIn(0, n - 1)) + get((x + r + 1).coerceIn(0, n - 1))).toLong() * fw
                put(x, ((bulk + (1L shl 23)) shr 24).toInt().coerceIn(0, 255))
            }
        }
        repeat(3) {
            val out = IntArray(w * h)
            for (y in 0 until h) { val c = cur; line({ c[y * w + it] }, w) { x, v -> out[y * w + x] = v } }
            cur = out
        }
        repeat(3) {
            val out = IntArray(w * h)
            for (x in 0 until w) { val c = cur; line({ c[it * w + x] }, h) { y, v -> out[y * w + x] = v } }
            cur = out
        }
        return cur
    }

    /** Mean-centred, unit-length vector of an 8-bit image. */
    fun normalised(img: IntArray): DoubleArray {
        val mean = img.average()
        val v = DoubleArray(img.size) { img[it] - mean }
        var n = 0.0; for (x in v) n += x * x
        val norm = sqrt(n) + 1e-9
        for (i in v.indices) v[i] /= norm
        return v
    }

    fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }

    fun median(values: List<Double>): Double {
        val s = values.sorted(); val n = s.size
        return if (n == 0) Double.NaN else if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }
}
