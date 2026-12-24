package com.khodroyar.app.scanner.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * KhodroYar addition (not in the source repo). It handles a sheet that runs off one or more
 * frame edges, where every rung of the source ladder fails.
 *
 * On the real report photo (1848×4000, the sheet touches the left and right frame edges, a light
 * knitted carpet above, an orange board and a dark floor below, a strong shadow bottom-right):
 *  - [DocumentDetector] finds no outline: two sides are the frame itself.
 *  - The extent path refuses, because Otsu merges the light carpet with the paper.
 *  - [LatticeLocator] does not lock.
 *  - The 90° retry then "finds" a sideways page and the warp squashes it (3577×2550 output).
 *
 * Paper is told apart by two properties that hold together only on paper:
 *  - It is bright relative to its own neighbourhood (a running maximum of the band's median,
 *    so a shadow gradient is followed rather than cut).
 *  - Its background is *smooth* (5×5 local standard deviation below 5 grey levels). Printed
 *    tables leave most pixels smooth; a knitted carpet or a board's grain does not.
 *
 * For each 20 px column band (at 600 px working width), a scan runs from the centre outwards
 * until a sustained (≥ 3 % of the height) run of non-paper rows appears. The edge points are
 * fitted with a RANSAC line, so a band disturbed by a shadow or a dense table column is
 * outvoted. Left/right are handled the same way on row bands that lie on the sheet. A side
 * with no consistent edge is the frame edge, and the result is then marked clipped.
 *
 * The fitted lines are pushed *outwards* to enclose every inlier, plus a margin: cropping a
 * few millimetres of background is harmless for OCR, while cutting a printed row is not.
 */
object PaperBandLocator {
    private const val WORK = 600
    private const val BAND = 20
    private const val RUN_FRACTION = 0.03
    private const val WINDOW_FRACTION = 0.05
    private const val SMOOTH_STD = 5f
    private const val MIN_PAPER_SHARE = 0.10
    private const val RELATIVE_BRIGHTNESS = 0.80
    private const val MIN_CONSENSUS = 0.40
    private const val MARGIN_FRACTION = 0.006

    class Found(val quad: DocumentDetector.Quad, val clipped: Boolean, val reason: String)

    fun locate(gray: Gray): Found? {
        if (gray.w < 200 || gray.h < 200) return null
        val small = if (gray.w > WORK) ImageOps.resizeToWidth(gray, WORK) else gray
        val w = small.w
        val h = small.h
        val std = localStd(small, 2)
        val vertical = edges(small, std, alongX = true)
        val horizontal = edges(small, std, alongX = false)
        val top = fit(vertical.first, h) ?: return reject("لبهٔ بالای کاغذ هم‌راستا نبود")
        val bottom = fit(vertical.second, h) ?: return reject("لبهٔ پایین کاغذ هم‌راستا نبود")
        // Only row bands that lie on the sheet vote for its sides (rows across the background
        // would vote for a false edge near the centre).
        val yTop = top.a + top.b * w / 2.0 + h * 0.05
        val yBottom = bottom.a + bottom.b * w / 2.0 - h * 0.05
        if (yBottom <= yTop) return reject("ارتفاع نوار کاغذ کافی نبود")
        val left = fit(horizontal.first.filter { it.u in yTop..yBottom }, w)
        val right = fit(horizontal.second.filter { it.u in yTop..yBottom }, w)
        val marginY = h * MARGIN_FRACTION
        val marginX = w * MARGIN_FRACTION
        // v = a + b·u, pushed outwards (top up, bottom down, left left, right right).
        val topLine = top.copy(a = top.a - top.outward(-1) - marginY)
        val bottomLine = bottom.copy(a = bottom.a + bottom.outward(1) + marginY)
        val leftLine = left?.let { it.copy(a = it.a - it.outward(-1) - marginX) }
        val rightLine = right?.let { it.copy(a = it.a + it.outward(1) + marginX) }

        fun yAt(line: Line, x: Double) = (line.a + line.b * x).coerceIn(0.0, h - 1.0)
        fun xAt(line: Line?, y: Double, frame: Double) =
            line?.let { (it.a + it.b * y).coerceIn(0.0, w - 1.0) } ?: frame
        // Intersection by fixed-point steps; both lines are within ±14° of their axis.
        fun corner(hLine: Line, vLine: Line?, frameX: Double): Pair<Double, Double> {
            var x = frameX
            var y = yAt(hLine, x)
            repeat(4) { x = xAt(vLine, y, frameX); y = yAt(hLine, x) }
            return x to y
        }
        val tl = corner(topLine, leftLine, 0.0)
        val tr = corner(topLine, rightLine, w - 1.0)
        val br = corner(bottomLine, rightLine, w - 1.0)
        val bl = corner(bottomLine, leftLine, 0.0)
        val k = gray.w.toFloat() / w
        val quad = DocumentDetector.Quad(
            floatArrayOf((tl.first * k).toFloat(), (tr.first * k).toFloat(), (br.first * k).toFloat(), (bl.first * k).toFloat()),
            floatArrayOf((tl.second * k).toFloat(), (tr.second * k).toFloat(), (br.second * k).toFloat(), (bl.second * k).toFloat()),
        )
        val area = ImageOps.quadArea(quad.x, quad.y)
        val frame = gray.w.toDouble() * gray.h
        if (area < frame * 0.30) return reject("ناحیهٔ کاغذ ${(100 * area / frame).roundToInt()}٪ کادر است")
        if (area > frame * 0.97) return reject("کاغذ تقریباً کل کادر است؛ برشی لازم نیست")
        if (!ImageOps.isConvexQuad(quad.x, quad.y)) return reject("چهارضلعی کاغذ محدب نبود")
        val clipped = left == null || right == null
        val reason = "برگه: نوار کاغذ (بالا ${top.inliers}/${vertical.first.size}، پایین ${bottom.inliers}/${vertical.second.size}" +
            (if (clipped) "، کناره‌ها لبهٔ کادر" else "") + ")"
        return Found(quad, clipped, reason)
    }

    private fun reject(why: String): Found? {
        ScanLog.add("نوار کاغذ: $why")
        return null
    }

    /** Local standard deviation over a (2r+1)² window, via integral images. */
    internal fun localStd(g: Gray, r: Int): FloatArray {
        val w = g.w
        val h = g.h
        val stride = w + 1
        val s = DoubleArray(stride * (h + 1))
        val s2 = DoubleArray(stride * (h + 1))
        for (y in 0 until h) {
            var row = 0.0
            var row2 = 0.0
            for (x in 0 until w) {
                val v = (g.data[y * w + x].toInt() and 0xFF).toDouble()
                row += v; row2 += v * v
                val i = (y + 1) * stride + x + 1
                s[i] = s[i - stride] + row
                s2[i] = s2[i - stride] + row2
            }
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - r); val y1 = min(h - 1, y + r)
            for (x in 0 until w) {
                val x0 = max(0, x - r); val x1 = min(w - 1, x + r)
                val n = ((x1 - x0 + 1) * (y1 - y0 + 1)).toDouble()
                val a = (y1 + 1) * stride + x1 + 1
                val b = y0 * stride + x1 + 1
                val c = (y1 + 1) * stride + x0
                val d = y0 * stride + x0
                val sum = s[a] - s[b] - s[c] + s[d]
                val sum2 = s2[a] - s2[b] - s2[c] + s2[d]
                val mean = sum / n
                out[y * w + x] = sqrt(max(0.0, sum2 / n - mean * mean)).toFloat()
            }
        }
        return out
    }

    /**
     * Edge points. With [alongX], bands are column strips scanned vertically (first = top,
     * second = bottom, as (bandCentreX, y)); otherwise bands are row strips scanned
     * horizontally (first = left, second = right, as (bandCentreY, x)).
     */
    private fun edges(g: Gray, std: FloatArray, alongX: Boolean): Pair<List<Pt>, List<Pt>> {
        val w = g.w
        val length = if (alongX) g.h else g.w
        val across = if (alongX) g.w else g.h
        val run = max(4, (length * RUN_FRACTION).roundToInt())
        val window = max(5, (length * WINDOW_FRACTION).roundToInt())
        val first = ArrayList<Pt>()
        val second = ArrayList<Pt>()
        val values = IntArray(BAND)
        val median = IntArray(length)
        var b0 = 0
        while (b0 + BAND <= across) {
            for (t in 0 until length) {
                for (j in 0 until BAND) values[j] = g.data[index(alongX, b0 + j, t, w)].toInt() and 0xFF
                values.sort()
                median[t] = values[BAND / 2]
            }
            val bg = runningMax(median, window)
            val paper = BooleanArray(length) { t ->
                val limit = max(40.0, RELATIVE_BRIGHTNESS * bg[t])
                var n = 0
                for (j in 0 until BAND) {
                    val idx = index(alongX, b0 + j, t, w)
                    if ((g.data[idx].toInt() and 0xFF) >= limit && std[idx] < SMOOTH_STD) n++
                }
                n >= BAND * MIN_PAPER_SHARE
            }
            val centre = b0 + BAND / 2.0
            scan(paper, length / 2, -1, run)?.let { first += Pt(centre, it.toDouble()) }
            scan(paper, length / 2, 1, run)?.let { second += Pt(centre, it.toDouble()) }
            b0 += BAND
        }
        return first to second
    }

    private fun index(alongX: Boolean, band: Int, t: Int, w: Int): Int = if (alongX) t * w + band else band * w + t

    private fun runningMax(v: IntArray, r: Int): IntArray {
        // Monotonic deque: O(n) instead of O(n·r).
        val out = IntArray(v.size)
        val dq = IntArray(v.size)
        var head = 0
        var tail = 0
        var next = 0
        for (i in v.indices) {
            val hi = min(v.size - 1, i + r)
            while (next <= hi) {
                while (tail > head && v[dq[tail - 1]] <= v[next]) tail--
                dq[tail++] = next
                next++
            }
            while (dq[head] < i - r) head++
            out[i] = v[dq[head]]
        }
        return out
    }

    /** Position of the last paper sample before a sustained non-paper run, or null if none. */
    private fun scan(paper: BooleanArray, start: Int, step: Int, run: Int): Int? {
        var t = start
        var miss = 0
        while (t in paper.indices) {
            if (!paper[t]) {
                miss++
                if (miss >= run) return t - step * miss
            } else {
                miss = 0
            }
            t += step
        }
        return null
    }

    data class Pt(val u: Double, val v: Double)

    /** v = a + b·u, with the residual range of its inliers. */
    data class Line(val a: Double, val b: Double, val inliers: Int, val minRes: Double, val maxRes: Double) {
        /** Distance to push the line so every inlier is inside ([sign] −1 = towards smaller v). */
        fun outward(sign: Int): Double = if (sign < 0) max(0.0, -minRes) else max(0.0, maxRes)
    }

    /** Deterministic RANSAC over all point pairs; needs [MIN_CONSENSUS] of the bands. */
    internal fun fit(points: List<Pt>, length: Int): Line? {
        if (points.size < 5) return null
        val tol = max(3.0, length * 0.01)
        var best: List<Pt> = emptyList()
        for (i in points.indices) for (j in i + 1 until points.size) {
            val p = points[i]
            val q = points[j]
            if (abs(q.u - p.u) < 1e-6) continue
            val b = (q.v - p.v) / (q.u - p.u)
            if (abs(b) > 0.25) continue // a sheet edge is within ±14° of the axis
            val a = p.v - b * p.u
            val inl = points.filter { abs(it.v - (a + b * it.u)) <= tol }
            if (inl.size > best.size) best = inl
        }
        if (best.size < max(5, (points.size * MIN_CONSENSUS).roundToInt())) return null
        val n = best.size.toDouble()
        val mu = best.sumOf { it.u } / n
        val mv = best.sumOf { it.v } / n
        var sxx = 0.0
        var sxy = 0.0
        for (p in best) {
            sxx += (p.u - mu) * (p.u - mu)
            sxy += (p.u - mu) * (p.v - mv)
        }
        val b = if (sxx > 1e-9) sxy / sxx else 0.0
        val a = mv - b * mu
        val res = best.map { it.v - (a + b * it.u) }
        return Line(a, b, best.size, res.min(), res.max())
    }
}
