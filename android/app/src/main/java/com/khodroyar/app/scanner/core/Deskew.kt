package com.khodroyar.app.scanner.core

import kotlin.math.abs

/**
 * Rotation normalisation for pages that are upside-down or rotated.
 *
 * `autoRotate` used to be `fun autoRotate(g: Gray): Gray = g` -- a no-op with a
 * doc comment describing work it did not do.  The reference detector always
 * deskews before it looks for rules (`ocrlib.prepare`), so every accuracy figure
 * was measured on straightened pages while the shipped app fed the detector
 * whatever the camera produced.  A handheld photo is tilted by a degree or two;
 * the reference scans happen to be almost perfectly straight, which is why the
 * tests never caught it.
 *
 * The skew search below is the same one `evaluate.py` uses, applied here rather
 * than skipped, and it is bounded to a couple of degrees because anything
 * larger is a page photographed at an angle, which a rotation cannot fix.
 */
object Deskew {

    /**
     * Smallest correction that is applied.
     *
     * This was 0.30 on the reasoning that resampling costs accuracy for
     * nothing, which is true in isolation and wrong in context.  Measured on a
     * reference scan, the horizontal-rule coverage that the grid detector needs
     * collapses far faster than that:
     *
     *     tilt 0.0 deg -> coverage 0.91 -> 43 rules -> 38 rows
     *     tilt 0.3 deg -> coverage 0.91 -> 38
     *     tilt 0.5 deg -> coverage 0.66 -> 30 rules
     *     tilt 1.0 deg -> coverage 0.30 ->  0 rules -> 0 rows
     *
     * So a page left uncorrected at 0.25-0.30 deg is landing on the cliff
     * edge.  The threshold is now 0.10: at that magnitude a quarter-degree
     * resample is a genuine trade of a little sharpness for a lattice that
     * survives, and with the correction applied the same sweep gives 38 rows at
     * every tilt from 0 to 2 degrees.
     */
    private const val MIN_CORRECTION = 0.10

    fun autoRotate(g: Gray): Gray {
        val deg = estimateSkew(g)
        if (deg.isNaN()) {
            ScanLog.add("صاف‌کردن صفحه: رد شد (ساختار کافی نبود)")
            return g
        }
        if (abs(deg) < MIN_CORRECTION) return g
        ScanLog.add("صاف‌کردن صفحه: %.2f°".format(deg))
        return ImageOps.rotate(g, deg)
    }

    /**
     * Estimate residual skew from the printed horizontal rules.
     *
     * The score is the **sum of the squared horizontal projection**, not its
     * variance.  When the printed rules are level each rule collapses into one
     * very tall bin, so squaring the profile rewards that concentration.  A
     * variance score cannot work here: a rotation is not area preserving at the
     * image border, so variance grows with any rotation at all and the search
     * always returns the last angle it tried.  That is the bug this replaces --
     * the previous implementation used variance and `autoRotate` ignored the
     * result entirely, so the page was never straightened.
     *
     * The search runs on the ink mask at 900 px wide: enough to resolve a
     * quarter degree, cheap enough to try ~50 angles on a phone.
     */
    /**
     * Widest rotation the search considers.
     *
     * Six degrees was too tight.  A hand-held photo of a form routinely lands
     * four to eight degrees off: measured with a Hough transform on the printed
     * rules of one real capture, 120 near-horizontal lines had a median tilt of
     * 4.01 degrees, and a page at 7 degrees is entirely normal for someone
     * holding a phone over a desk.  With a 6-degree limit those pages hit the
     * end of the search, and the previous code then applied that end value as a
     * *correction* -- rotating a 7-degree page by 6 degrees the wrong way.
     *
     * Twelve degrees covers any photo a person would actually take while still
     * leaving the search cheap: 97 angles at a quarter degree.
     */
    private const val MAX_SKEW_DEG = 12.0

    /**
     * If the best angle is this close to the limit, the search is not finding a
     * real peak -- it is running downhill off the edge of its range, which means
     * the frame has no usable horizontal structure.  Reported as NaN so the
     * caller can decline to rotate instead of applying a wrong correction.
     */
    private const val LIMIT_MARGIN_DEG = 0.5

    fun estimateSkew(g: Gray, maxDeg: Double = MAX_SKEW_DEG, step: Double = 0.25): Double {
        val small = ImageOps.downscale(g, 900)
        val ink = ImageOps.adaptiveInk(small, window = 41, k = 0.50)
        var best = 0.0
        var bestScore = -1.0
        var a = -maxDeg
        while (a <= maxDeg) {
            // rotateMask, not rotate: see ImageOps.rotateMask.  Rotating a
            // mask with the photograph's out-of-bounds value (255 = white =
            // paper for a photo, but INK for a mask) made the score grow
            // monotonically with the angle, so the search always returned the
            // end of its range and the true peak was never seen.
            val r = ImageOps.rotateMask(ink, a)
            // Project the mask onto the vertical axis and sum the squares.
            val prof = DoubleArray(r.h)
            for (y in 0 until r.h) {
                var c = 0.0
                for (x in 0 until r.w) if (r[x, y] != 0) c += 1.0
                prof[y] = c
            }
            var score = 0.0
            for (v in prof) score += v * v
            if (score > bestScore) {
                bestScore = score
                best = a
            }
            a += step
        }
        // A peak pinned to either end of the range is not a peak.
        if (abs(best) >= maxDeg - LIMIT_MARGIN_DEG) return Double.NaN
        return best
    }

    fun applySkew(g: Gray): Gray {
        val s = estimateSkew(g)
        return if (abs(s) < MIN_CORRECTION) g else ImageOps.rotate(g, s)
    }
}
