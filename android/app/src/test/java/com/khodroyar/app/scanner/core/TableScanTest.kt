package com.khodroyar.app.scanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 7.0.8 scanner core on plain JVM: a printed table photographed at an angle on an orange desk is cut at its own
 * frame; a finished flat scan is left alone by AUTO.
 */
class TableScanTest {
    private val pageW = 700
    private val pageH = 990
    /** Table frame inside the page (page pixels): left, top, right, bottom. */
    private val frame = intArrayOf(60, 90, 640, 930)

    /** The flat printed page: white, a ruled table (11 columns × 24 rows) with a 3 px outer frame, some "digits". */
    private fun page(): Gray {
        val g = Gray.of(pageW, pageH, 245)
        val (l, t, r, b) = frame.toList()
        fun hLine(y: Int, th: Int) { for (yy in y until y + th) for (x in l..r) g[x, yy] = 30 }
        fun vLine(x: Int, th: Int) { for (xx in x until x + th) for (y in t..b) g[xx, y] = 30 }
        for (i in 0..24) hLine(t + (b - t) * i / 24, if (i == 0 || i == 24) 3 else 1)
        for (j in 0..11) vLine(l + (r - l) * j / 11, if (j == 0 || j == 11) 3 else 1)
        // A small blob per cell so the page is not only rules.
        for (i in 0 until 24) for (j in 0 until 11) {
            val cx = l + (r - l) * (2 * j + 1) / 22; val cy = t + (b - t) * (2 * i + 1) / 48
            for (y in cy - 4..cy + 4) for (x in cx - 6..cx + 6) if ((x + y) % 3 != 0) g[x, y] = 60
        }
        return g
    }

    /** The page as a phone photo: perspective onto [sheet] (photo pixels) over an orange desk, ARGB + luma. */
    private fun photo(sheet: DocumentDetector.Quad, w: Int = 900, h: Int = 1200): Pair<IntArray, Gray> {
        val src = page()
        // homography(q, W, H) maps page rectangle → photo quad; invert by solving the other way round.
        val toPage = ImageOps.solveHomography(
            DoubleArray(8) { i -> if (i % 2 == 0) sheet.x[i / 2].toDouble() else sheet.y[i / 2].toDouble() },
            doubleArrayOf(0.0, 0.0, pageW.toDouble(), 0.0, pageW.toDouble(), pageH.toDouble(), 0.0, pageH.toDouble()))
        val argb = IntArray(w * h)
        val luma = Gray.of(w, h, 0)
        for (y in 0 until h) for (x in 0 until w) {
            val p = TableScan.map(toPage, x + 0.5, y + 0.5)
            val px: Int
            if (p[0] in 0.0..(pageW - 1.0) && p[1] in 0.0..(pageH - 1.0)) {
                val v = ImageOps.bilinear(src, p[0], p[1])
                px = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            } else {
                // Wooden desk: about as bright as the paper in grey, but strongly orange.
                val n = ((x * 7 + y * 13) % 23) - 11
                px = (0xFF shl 24) or ((225 + n).coerceIn(0, 255) shl 16) or ((165 + n).coerceIn(0, 255) shl 8) or (95 + n).coerceIn(0, 255)
            }
            argb[y * w + x] = px
            val r = (px shr 16) and 0xFF; val gg = (px shr 8) and 0xFF; val bb = px and 0xFF
            luma[x, y] = (r * 299 + gg * 587 + bb * 114) / 1000
        }
        return argb to luma
    }

    private val sheet = DocumentDetector.Quad(floatArrayOf(150f, 760f, 820f, 90f), floatArrayOf(110f, 140f, 1100f, 1060f))

    @Test fun `paper map separates the sheet from an equally bright orange desk`() {
        val (argb, luma) = photo(sheet)
        val pm = TableScan.paperMap(argb, luma.w, luma.h)
        val inside = pm[(pm.w * 0.5).toInt(), (pm.h * 0.5).toInt()]
        val desk = pm[3, 3]
        assertTrue("sheet bright ($inside)", inside > 200)
        assertTrue("desk dark ($desk)", desk < 60)
        // In grey the two are only ~70 levels apart (desk ≈ 175, paper 245); in the paper map ~200.
        assertTrue(abs(luma[450, 600] - luma[3, 3]) < 80)
        assertTrue(inside - desk > 150)
    }

    @Test fun `streaming paper map equals the array form`() {
        val (argb, luma) = photo(sheet)
        val a = TableScan.paperMap(argb, luma.w, luma.h, 320)
        val b = TableScan.paperMap(luma.w, luma.h, 320) { y, buf -> System.arraycopy(argb, y * luma.w, buf, 0, luma.w) }
        assertEquals(a.w, b.w); assertEquals(a.h, b.h)
        assertTrue(a.data.contentEquals(b.data))
    }

    @Test fun `the sheet is found at live and at capture resolution`() {
        val (argb, luma) = photo(sheet)
        for (edge in intArrayOf(320, TableScan.PAPER_EDGE)) {
            val pm = TableScan.paperMap(argb, luma.w, luma.h, edge)
            val found = TableScan.findPaper(pm)
            assertNotNull("sheet at $edge", found)
            val q = found!!.scaled(luma.w.toFloat() / pm.w)
            for (i in 0 until 4) {
                assertEquals("x$i at $edge", sheet.x[i], q.x[i], 14f)
                assertEquals("y$i at $edge", sheet.y[i], q.y[i], 14f)
            }
        }
    }

    @Test fun `a photo is cut at the table frame, upright and with a white margin`() {
        val (argb, luma) = photo(sheet)
        assertFalse("a photo is not scan-like", TableScan.scanLike(luma))
        val out = TableScan.process(luma, TableScan.paperMap(argb, luma.w, luma.h), TableScan.Method.AUTO)
        assertNotNull("a page", out.page)
        assertNotNull("frame found: ${out.notes}", out.frame)
        val page = out.page!!
        assertEquals(TableScan.Method.CURVED, out.method)
        // Frame aspect 580 × 840 → the output keeps it (± margin).
        val aspect = page.w.toDouble() / page.h
        assertEquals(580.0 / 840.0, aspect, 0.04)
        // White margin all round, the 3 px frame just inside it.
        val m = (maxOf(page.w, page.h) * TableScan.MARGIN_FRACTION).toInt()
        assertTrue("margin is paper", page[m / 2, page.h / 2] > 200 && page[page.w / 2, m / 2] > 200)
        val band = (m + maxOf(page.w, page.h) * 0.01).toInt() + 3
        assertTrue("left frame rule near the margin", (0..band).any { page[it, page.h / 3] < 120 })
        assertTrue("top frame rule near the margin", (0..band).any { page[page.w / 3, it] < 120 })
        // No orange desk left: the outer quarter-margin is white everywhere.
        for (x in 0 until page.w step 17) assertTrue(page[x, 1] > 200)
    }

    @Test fun `READY and AUTO on a flat scan keep the picture untouched`() {
        val scan = Gray.of(pageW + 40, pageH + 40, 255)
        val p = page()
        for (y in 0 until pageH) for (x in 0 until pageW) scan[x + 20, y + 20] = if (p[x, y] < 128) 0 else 255
        assertTrue(TableScan.scanLike(scan))
        val auto = TableScan.process(scan, null, TableScan.Method.AUTO)
        assertNull(auto.page)
        assertEquals(TableScan.Method.READY, auto.method)
        assertNull(TableScan.process(scan, null, TableScan.Method.READY).page)
    }

    @Test fun `manual corners cut exactly the chosen quad`() {
        val (_, luma) = photo(sheet)
        val out = TableScan.processQuad(luma, sheet, TableScan.Method.PHOTO)
        val page = out.page!!
        assertEquals(TableScan.Method.PHOTO, out.method)
        assertEquals(pageW.toDouble() / pageH, page.w.toDouble() / page.h, 0.04)
    }

    @Test fun `clean whitens a shadowed background and keeps ink black`() {
        val g = Gray.of(400, 400, 0)
        for (y in 0 until 400) for (x in 0 until 400) g[x, y] = 140 + x / 6 // shadow gradient 140 → 206
        for (y in 195..205) for (x in 50..350) g[x, y] = 40
        val c = TableScan.clean(g)
        assertTrue("shadowed paper → white (${c[20, 50]})", c[20, 50] > 235)
        assertTrue("bright paper → white", c[380, 50] > 235)
        assertTrue("ink stays dark (${c[200, 200]})", c[200, 200] < 80)
    }
}
