package com.khodroyar.app.scanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 7.1.0 «صاف‌کن هوشمند»: the pure-Kotlin half of the UVDoc path (region, network input, grid sanity, resampling) and
 * how [TableScan] uses it — with a fake network, so it runs on the plain JVM. The real network is checked against
 * the reference implementation in tools/uvdoc and on the emulator (UvDocNativeTest).
 */
class DewarpTest {
    /** The identity grid: every flat-page point sits where it already is. */
    private fun identity(): FloatArray {
        val g = FloatArray(Dewarp.GRID_SIZE)
        val plane = Dewarp.GRID_W * Dewarp.GRID_H
        for (y in 0 until Dewarp.GRID_H) for (x in 0 until Dewarp.GRID_W) {
            g[y * Dewarp.GRID_W + x] = -1f + 2f * x / (Dewarp.GRID_W - 1)
            g[plane + y * Dewarp.GRID_W + x] = -1f + 2f * y / (Dewarp.GRID_H - 1)
        }
        return g
    }

    /** A ruled table on a grey desk-like background (not scan-like), as luma. */
    private fun photo(): Gray {
        val w = 760; val h = 1040
        val g = Gray.of(w, h, 0)
        for (y in 0 until h) for (x in 0 until w) g[x, y] = 150 + ((x * 7 + y * 13) % 23)
        val l = 80; val t = 100; val r = 680; val b = 940
        for (y in t - 30..b + 30) for (x in l - 30..r + 30) g[x, y] = 240
        for (i in 0..20) { val y = t + (b - t) * i / 20; for (yy in y until y + 2) for (x in l..r) g[x, yy] = 30 }
        for (j in 0..10) { val x = l + (r - l) * j / 10; for (xx in x until x + 2) for (y in t..b) g[xx, y] = 30 }
        return g
    }

    private fun argbOf(g: Gray, scale: Int = 2): ArgbImage {
        val w = g.w / scale; val h = g.h / scale
        return ArgbImage(w, h, IntArray(w * h) { i ->
            val v = g[(i % w) * scale, (i / w) * scale]
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        })
    }

    @Test fun `the identity grid is sane and resamples the region unchanged inside a white border`() {
        val src = photo()
        assertTrue(Dewarp.gridSane(identity()))
        val box = Dewarp.Box(40, 60, 720, 1000)
        val out = Dewarp.unwarp(src, box, identity())
        val m = Math.round(maxOf(box.w, box.h) * Dewarp.OUTPUT_MARGIN).toInt()
        assertEquals(box.w + 2 * m, out.w); assertEquals(box.h + 2 * m, out.h)
        for (y in 0 until box.h step 7) for (x in 0 until box.w step 5) {
            assertEquals("($x,$y)", src[box.x0 + x, box.y0 + y].toDouble(), out[m + x, m + y].toDouble(), 1.0)
        }
        assertEquals(255, out[1, 1]); assertEquals(255, out[out.w - 2, out.h - 2])
    }

    @Test fun `implausible grids are rejected`() {
        assertFalse(Dewarp.gridSane(null))
        assertFalse(Dewarp.gridSane(FloatArray(10)))
        assertFalse("all zero = collapsed", Dewarp.gridSane(FloatArray(Dewarp.GRID_SIZE)))
        assertFalse("NaN", Dewarp.gridSane(identity().also { it[5] = Float.NaN }))
        assertFalse("far outside", Dewarp.gridSane(identity().also { it[7] = 3f }))
        val mirrored = identity().also { g -> for (i in 0 until Dewarp.GRID_W * Dewarp.GRID_H) g[i] = -g[i] }
        assertFalse("mirrored page", Dewarp.gridSane(mirrored))
        val half = identity().also { g -> for (i in g.indices) g[i] *= 0.3f }
        assertFalse("page shrunk to a third", Dewarp.gridSane(half))
    }

    @Test fun `the region is the sheet plus a little background, or the frame plus more, or everything`() {
        val sheet = DocumentDetector.Quad(floatArrayOf(100f, 900f, 900f, 100f), floatArrayOf(100f, 100f, 1100f, 1100f))
        val p = Dewarp.region(1000, 1200, sheet, null)
        assertEquals(70, p.x0); assertEquals(70, p.y0); assertEquals(930, p.x1); assertEquals(1130, p.y1)
        val f = Dewarp.region(1000, 1200, null, sheet)
        assertEquals(20, f.x0); assertEquals(980, f.x1); assertEquals(1180, f.y1)
        assertEquals(Dewarp.Box(0, 0, 1000, 1200), Dewarp.region(1000, 1200, null, null))
        val edge = DocumentDetector.Quad(floatArrayOf(-5f, 990f, 990f, -5f), floatArrayOf(-5f, -5f, 1195f, 1195f))
        assertEquals(Dewarp.Box(0, 0, 1000, 1200), Dewarp.region(1000, 1200, edge, null))
    }

    @Test fun `the network input is planar RGB in 0 to 1 at 488 by 712`() {
        val px = IntArray(300 * 400) { (0xFF shl 24) or (255 shl 16) or (128 shl 8) }
        val x = Dewarp.input(ArgbImage(300, 400, px), Dewarp.Box(10, 20, 290, 380))
        assertEquals(3 * Dewarp.IN_W * Dewarp.IN_H, x.size)
        val plane = Dewarp.IN_W * Dewarp.IN_H
        assertEquals(1f, x[123], 1e-6f); assertEquals(128f / 255f, x[plane + 4567], 1e-6f); assertEquals(0f, x[2 * plane + 99], 1e-6f)
    }

    private class FakeModel(val grid: FloatArray?) : Dewarp.GridModel {
        var calls = 0
        override fun predict(rgb: FloatArray): FloatArray? { calls++; assertEquals(3 * Dewarp.IN_W * Dewarp.IN_H, rgb.size); return grid }
    }

    @Test fun `an explicit curved scan takes the smart page on a tie`() {
        val src = photo()
        val model = FakeModel(identity())
        val out = TableScan.process(src, null, TableScan.Method.CURVED, TableScan.Smart(argbOf(src), model) { TableScan.Check(5, false) })
        assertEquals(1, model.calls)
        assertTrue(out.notes.toString(), out.dewarped)
        assertTrue(out.notes.any { it.startsWith("صاف‌کن هوشمند (UVDoc)") })
        assertTrue(out.page!!.w > 100)
    }

    @Test fun `the smart page is dropped when the table check prefers the rule flatten`() {
        val src = photo()
        var n = 0
        val out = TableScan.process(src, null, TableScan.Method.CURVED,
            TableScan.Smart(argbOf(src), FakeModel(identity())) { TableScan.Check(if (n++ == 0) 10 else 5, false) })
        assertFalse(out.dewarped)
        assertTrue(out.notes.toString(), out.notes.any { it.contains("بهتر خوانده نشد") })
    }

    @Test fun `a failing model keeps the rule result`() {
        val src = photo()
        val out = TableScan.process(src, null, TableScan.Method.CURVED, TableScan.Smart(argbOf(src), FakeModel(null)) { TableScan.Check(5, true) })
        assertFalse(out.dewarped)
        assertTrue(out.notes.toString(), out.notes.any { it.contains("نتیجهٔ قابل‌اعتمادی نداد") })
    }

    @Test fun `AUTO skips the model when the rule flatten is sure`() {
        val src = photo()
        val model = FakeModel(identity())
        val out = TableScan.process(src, null, TableScan.Method.AUTO, TableScan.Smart(argbOf(src), model) { TableScan.Check(40_040, true) })
        assertEquals(TableScan.Method.CURVED, out.method)
        if (out.flattened != null) {
            assertEquals(0, model.calls)
            assertTrue(out.notes.any { it.contains("لازم نشد") })
        } else {
            assertEquals("no trustworthy bend → unsure → the model is tried", 1, model.calls)
        }
    }

    @Test fun `PHOTO and READY never touch the model`() {
        val src = photo()
        val model = FakeModel(identity())
        val smart = TableScan.Smart(argbOf(src), model) { TableScan.Check(5, false) }
        assertFalse(TableScan.process(src, null, TableScan.Method.PHOTO, smart).dewarped)
        TableScan.process(src, null, TableScan.Method.READY, smart)
        assertEquals(0, model.calls)
    }
}
