package com.khodroyar.app.scanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * KhodroYar's frame-edge rung, on a synthetic copy of the failing report photo's layout:
 * a light *textured* background above (carpet), the sheet running off the left and right
 * frame edges, an orange-ish board and a dark floor below, and a shadow on one side.
 */
class PaperBandLocatorTest {
    private val w = 924
    private val h = 2000
    private val top = 300      // paper top at the left edge
    private val topRight = 340 // the edge is tilted by perspective
    private val bottom = 1730

    private fun paperTop(x: Int) = top + (topRight - top) * x / (w - 1)

    /** The scene; [table] draws a printed lattice and text-like marks on the sheet. */
    private fun scene(table: Boolean = true, shadow: Boolean = true): Gray {
        val rnd = Random(7)
        val g = Gray.of(w, h, 0)
        for (y in 0 until h) for (x in 0 until w) {
            val v = when {
                y < paperTop(x) -> 175 + rnd.nextInt(-30, 31)           // knitted carpet: bright but rough
                y <= bottom -> 205                                        // paper
                y <= bottom + 40 -> 150 + rnd.nextInt(-12, 13)            // board edge
                else -> 68 + rnd.nextInt(-4, 5)                           // floor
            }
            g[x, y] = v
        }
        if (table) {
            var y = paperTop(w / 2) + 120
            while (y < bottom - 60) {
                for (x in 30 until w - 30) g[x, y + (x * (topRight - top)) / (w - 1)] = 60
                y += 36
            }
            for (cx in intArrayOf(40, 140, 300, 520, 700, 880)) for (yy in paperTop(cx) + 120 until bottom - 60) g[cx, yy] = 60
            for (i in 0 until 1500) {
                val x = rnd.nextInt(50, w - 50); val yy = rnd.nextInt(paperTop(x) + 130, bottom - 70)
                for (d in 0 until 6) g[(x + d).coerceAtMost(w - 1), yy] = 80
            }
        }
        if (shadow) {
            // Bottom-right shadow: paper darkens smoothly to ~120 (still smooth, still paper).
            for (y in 1200..bottom) for (x in 500 until w) {
                val k = ((y - 1200) / 530.0) * ((x - 500) / 424.0)
                val v = g[x, y]
                g[x, y] = (v - 85 * k).toInt().coerceIn(0, 255)
            }
        }
        return g
    }

    @Test
    fun `the source ladder alone does not find this sheet`() {
        val g = scene()
        assertNull(DocumentDetector.locate(g).quad)
    }

    @Test
    fun `a sheet running off both side edges is found up to the frame`() {
        val found = assertNotNull(PaperBandLocator.locate(scene()))
        val q = found.quad
        assertTrue("clipped", found.clipped)
        // Left/right corners sit on the frame edge.
        assertTrue(q.x[0] < 2f && q.x[3] < 2f)
        assertTrue(q.x[1] > w - 3f && q.x[2] > w - 3f)
        // Top follows the tilted paper edge; the crop never cuts into the sheet (outward bias:
        // a few percent of background may stay, which is harmless for OCR).
        assertTrue("top-left ${q.y[0]}", q.y[0] <= top + 2 && q.y[0] >= top - 45)
        assertTrue("top-right ${q.y[1]}", q.y[1] <= topRight + 2 && q.y[1] >= topRight - 45)
        assertTrue("bottom ${q.y[3]} ${q.y[2]}", q.y[3] >= bottom - 2 && q.y[3] <= bottom + 100)
        assertTrue("bottom-right ${q.y[2]}", q.y[2] >= bottom - 25 && q.y[2] <= bottom + 100)
    }

    @Test
    fun `the full pipeline now keeps the page portrait instead of turning it sideways`() {
        val r = ScanPipeline.run(scene(), presentMode = ScanMode.ORIGINAL, chooseOcrInput = false)
        assertEquals(PageLocator.Source.BAND, r.quadSource)
        assertTrue("${r.rectified.w}x${r.rectified.h}", r.rectified.h > r.rectified.w)
    }

    @Test
    fun `a plain bright frame without a sheet is refused`() {
        val rnd = Random(3)
        val g = Gray.of(600, 900, 0)
        for (i in g.data.indices) g.data[i] = (170 + rnd.nextInt(-30, 31)).toByte()
        assertNull(PaperBandLocator.locate(g))
    }

    @Test
    fun `a sheet filling the whole frame is left alone`() {
        val g = Gray.of(600, 900, 210)
        assertNull(PaperBandLocator.locate(g))
    }

    @Test
    fun `the line fit outvotes a disturbed band`() {
        val pts = (0 until 20).map { PaperBandLocator.Pt(it * 30.0, 100.0 + it * 2.0) } + PaperBandLocator.Pt(615.0, 400.0)
        val line = assertNotNull(PaperBandLocator.fit(pts, 1000))
        assertEquals(20, line.inliers)
        assertTrue(abs(line.b - 2.0 / 30.0) < 1e-6)
    }

    @Test
    fun `local deviation is zero on a flat image and positive on texture`() {
        val flat = PaperBandLocator.localStd(Gray.of(20, 20, 128), 2)
        assertTrue(flat.all { it < 1e-3f })
        val tex = Gray.of(20, 20, 0).also { g -> for (y in 0 until 20) for (x in 0 until 20) g[x, y] = if ((x + y) % 2 == 0) 0 else 255 }
        assertTrue(PaperBandLocator.localStd(tex, 2)[10 * 20 + 10] > 100f)
    }

    private fun <T> assertNotNull(v: T?): T { org.junit.Assert.assertNotNull(v); return v!! }
}
