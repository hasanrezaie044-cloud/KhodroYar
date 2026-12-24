package com.khodroyar.app.scanner

import com.khodroyar.app.scanner.core.DocumentDetector
import com.khodroyar.app.scanner.core.Gray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class DocumentScannerTest {
    /** A bright, ruled sheet (A4-ish, slightly tilted) on a dark desk. */
    private fun desk(): Pair<Gray, DocumentDetector.Quad> {
        val w = 1200
        val h = 1600
        val g = Gray.of(w, h, 45)
        val q = DocumentDetector.Quad(floatArrayOf(210f, 1010f, 1040f, 170f), floatArrayOf(160f, 190f, 1330f, 1300f))
        for (y in 0 until h) for (x in 0 until w) if (inside(q, x + 0.5f, y + 0.5f)) g[x, y] = 215
        val rnd = Random(1)
        var y = 260
        while (y < 1220) {
            for (x in 260 until 960) if (inside(q, x.toFloat(), y.toFloat())) g[x, y] = 70
            y += 30
        }
        repeat(800) { val x = rnd.nextInt(280, 940); val yy = rnd.nextInt(280, 1200); if (inside(q, x.toFloat(), yy.toFloat())) g[x, yy] = 90 }
        return g to q
    }

    private fun inside(q: DocumentDetector.Quad, x: Float, y: Float): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val c = (q.x[j] - q.x[i]) * (y - q.y[i]) - (q.y[j] - q.y[i]) * (x - q.x[i])
            val s = if (c > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    @Test
    fun `the sheet on a desk is detected near its true corners`() {
        val (g, truth) = desk()
        val d = DocumentScanner.detect(g)
        assertTrue(d.found)
        for (i in 0 until 4) {
            assertTrue("corner $i x ${d.quad.x[i]} vs ${truth.x[i]}", abs(d.quad.x[i] - truth.x[i]) < 25f)
            assertTrue("corner $i y ${d.quad.y[i]} vs ${truth.y[i]}", abs(d.quad.y[i] - truth.y[i]) < 25f)
        }
        assertEquals(4, d.confidence.size)
    }

    @Test
    fun `nothing found falls back to the full frame for manual corners`() {
        val g = Gray.of(800, 1000, 128)
        val d = DocumentScanner.detect(g)
        assertFalse(d.found)
        assertTrue(DocumentScanner.usable(d.quad, g.w, g.h))
        assertTrue(d.confidence.all { it < DocumentScanner.WEAK_CORNER })
    }

    @Test
    fun `the confirmed corners are warped exactly, portrait and large`() {
        val (g, truth) = desk()
        val r = requireNotNull(DocumentScanner.rectify(g, truth))
        assertTrue("${r.page.w}x${r.page.h}", r.page.h > r.page.w)
        // The warp never shrinks a page below the captured size of its long edge.
        assertTrue(r.page.h >= 1100)
        // The outside (dark desk) is gone: the rectified page is mostly paper-bright.
        val mean = r.page.data.sumOf { it.toInt() and 0xFF } / r.page.data.size
        assertTrue("mean $mean", mean > 170)
    }

    @Test
    fun `a manual quad is warped even where auto-detection would disagree`() {
        val (g, _) = desk()
        val manual = DocumentDetector.Quad(floatArrayOf(300f, 900f, 900f, 300f), floatArrayOf(400f, 400f, 1000f, 1000f))
        val r = requireNotNull(DocumentScanner.rectify(g, manual))
        // A square crop stays (close to) square: the user's corners were not replaced.
        assertTrue("${r.page.w}x${r.page.h}", abs(r.page.w - r.page.h) < r.page.w * 0.12)
    }

    @Test
    fun `degenerate or crossed corners are refused`() {
        val crossed = DocumentDetector.Quad(floatArrayOf(0f, 100f, 0f, 100f), floatArrayOf(0f, 0f, 100f, 100f))
        assertFalse(DocumentScanner.usable(crossed, 200, 200))
        val tiny = DocumentDetector.Quad(floatArrayOf(10f, 20f, 20f, 10f), floatArrayOf(10f, 10f, 20f, 20f))
        assertFalse(DocumentScanner.usable(tiny, 1000, 1000))
        val outside = DocumentDetector.Quad(floatArrayOf(-50f, 100f, 100f, 0f), floatArrayOf(0f, 0f, 100f, 100f))
        assertFalse(DocumentScanner.usable(outside, 200, 200))
        assertNull(DocumentScanner.rectify(Gray.of(200, 200, 200), crossed))
    }

    @Test
    fun `rectified output is never tonally altered and rotation turns the page`() {
        val (g, truth) = desk()
        val r = DocumentScanner.rectify(g, truth)!!
        val v = DocumentScanner.variant(r.page, DocumentScanner.Output.RECTIFIED)
        assertTrue(v.safe)
        assertTrue(v.image.data.contentEquals(r.page.data))
        val turned = DocumentScanner.variant(r.page, DocumentScanner.Output.RECTIFIED, 1)
        assertEquals(r.page.h, turned.image.w)
        assertEquals(r.page.w, turned.image.h)
    }

    @Test
    fun `the gentle variant keeps the size and either passes the stroke check or falls back`() {
        val (g, truth) = desk()
        val r = DocumentScanner.rectify(g, truth)!!
        val v = DocumentScanner.variant(r.page, DocumentScanner.Output.GENTLE)
        assertEquals(r.page.w, v.image.w)
        assertEquals(r.page.h, v.image.h)
        if (!v.safe) assertEquals(DocumentScanner.Output.RECTIFIED, v.output)
    }
}
