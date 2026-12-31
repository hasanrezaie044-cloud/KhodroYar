package com.khodroyar.app.scanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 7.1.1 «سفید کردن بیرون قاب»: a dark paper/desk band between the page border and the table frame is whitened, and
 * nothing else — never a pixel inside the frame, never on a clean page, a small page, or when the frame is unsure.
 */
class TableTrimTest {
    private val w = 1400
    private val h = 1900
    private val l = 110; private val t = 60; private val r = 1330; private val b = 1840

    /** A cleaned scanner page: white, an 11-column × 40-row table with 4 px rules, a blob per cell. */
    private fun page(frameLeft: Int = l): Gray {
        val g = Gray.of(w, h, 255)
        for (i in 0..40) { val y = t + (b - t) * i / 40; for (yy in y until y + 4) for (x in frameLeft..r) g[x, yy] = 0 }
        for (j in 0..11) { val x = frameLeft + (r - frameLeft) * j / 11; for (xx in x until x + 4) for (y in t..b + 3) g[xx, y] = 0 }
        for (i in 0 until 40) for (j in 0 until 11) {
            val cx = frameLeft + (r - frameLeft) * (2 * j + 1) / 22; val cy = t + (b - t) * (2 * i + 1) / 80
            for (y in cy - 6..cy + 6) for (x in cx - 5..cx + 5) if ((x + y) % 3 != 0) g[x, y] = 20
        }
        return g
    }

    /** A grey shadow band (the bent paper edge of the owner's scan) over columns [x0, x0+bw) and rows [y0, y0+bw). */
    private fun band(g: Gray, x0: Int, y0: Int?, bw: Int = 40) {
        for (i in 0 until bw) {
            val v = if (i < bw / 2) 200 - 320 * i / bw else 40 + 300 * (i - bw / 2) / bw
            for (y in 0 until h) g[x0 + i, y] = minOf(g[x0 + i, y], v)
            if (y0 != null) for (x in 0 until w) g[x, y0 + i] = minOf(g[x, y0 + i], v)
        }
    }

    private fun insideUnchanged(a: Gray, c: Gray, x0: Int = l, y0: Int = t, x1: Int = r + 3, y1: Int = b + 3) {
        for (y in y0..y1) for (x in x0..x1) assertEquals("pixel ($x,$y) inside the frame", a[x, y], c[x, y])
    }

    @Test fun aDarkEdgeBandOutsideTheFrameIsWhitenedAndTheTableIsUntouched() {
        val g = page(); band(g, 30, 1862, 30)
        val res = TableScan.whitenOutside(g)
        assertNotNull(TableScan.lastTrimMiss, res)
        val (out, trim) = res!!
        assertTrue("left side near the frame: $trim", trim.left in 60..l)
        insideUnchanged(g, out)
        for (y in 0 until h) for (x in 30 until 60) assertEquals("band pixel ($x,$y)", 255, out[x, y])
        for (x in 0 until w) for (y in 1862 until 1892) assertEquals("bottom band ($x,$y)", 255, out[x, y])
    }

    @Test fun aCleanPageIsLeftExactlyAsItIs() {
        assertNull(TableScan.whitenOutside(page()))
        assertTrue(TableScan.lastTrimMiss, TableScan.lastTrimMiss.contains("nothing dark"))
    }

    @Test fun aBandTouchingTheFrameRuleIsNotGuessedAt() {
        // The band swallows the outer rule, so the outermost thin rule is an inner column rule: the row rules run past
        // it, and the page must stay unchanged rather than lose its first column.
        val g = page(frameLeft = 20); band(g, 0, null, 40)
        assertNull(TableScan.whitenOutside(g))
        assertTrue(TableScan.lastTrimMiss, TableScan.lastTrimMiss.contains("rules run past"))
        // …and farther in, the inner rule is no longer at the page edge: also unchanged.
        val g2 = page(); band(g2, l - 30, null, 40)
        assertNull(TableScan.whitenOutside(g2))
    }

    @Test fun aSmallPageIsNeverTouched() {
        val g = Gray.of(900, 1200, 255)
        for (y in 0 until 1200) for (x in 20 until 50) g[x, y] = 60
        assertNull(TableScan.whitenOutside(g))
        assertTrue(TableScan.lastTrimMiss, TableScan.lastTrimMiss.contains("under"))
    }

    @Test fun aFrameFarFromThePageEdgeIsNotTrimmed() {
        // Paper crop (no frame cut): a big unboxed header above the table — whitening it would erase the header.
        val g = Gray.of(w, h + 400, 255)
        val p = page(); band(p, 30, null, 30)
        for (y in 0 until h) for (x in 0 until w) g[x, y + 400] = p[x, y]
        for (y in 100 until 140) for (x in 300 until 1100) if ((x / 7 + y) % 2 == 0) g[x, y] = 0
        assertNull(TableScan.whitenOutside(g))
        assertTrue(TableScan.lastTrimMiss, TableScan.lastTrimMiss.contains("edge"))
    }

    // ------------------------------------------------------------------ 7.1.2 «ذخیره در گالری»

    /** A flat grey band (the owner's 1405 scan of 31 Dec: ~80 grey) glued to the outside of the left frame rule and below the bottom one. */
    private fun gluedBands(g: Gray, x0: Int = l - 32, y1: Int = b + 4 + 30) {
        for (y in 0 until h) for (x in x0 until l) g[x, y] = 80
        for (y in b + 4 until y1) for (x in 0 until w) g[x, y] = 80
    }

    @Test fun theGalleryCopyLosesABandGluedToTheFrameButKeepsTheTable() {
        val g = page(); gluedBands(g)
        assertNull("the reader's page is not changed by this", TableScan.whitenOutside(g))
        val out = TableScan.forGallery(g)
        assertNotNull(TableScan.lastTrimMiss + " / " + TableScan.lastGlueMiss, out); out!!
        insideUnchanged(g, out)
        for (y in 0 until b) for (x in l - 32 until l - 3) assertEquals("left band ($x,$y)", 255, out[x, y])
        for (x in 0 until w) for (y in b + 8 until b + 34) assertEquals("bottom band ($x,$y)", 255, out[x, y])
        // The frame rules themselves stay black.
        for (y in t until b) assertEquals("left rule ($l,$y)", 0, out[l + 1, y])
    }

    @Test fun theGalleryCopyKeepsTitlesAndThinLinesOutsideTheFrame() {
        val g = page(); gluedBands(g)
        // A title above the table: separate letter blobs and a long thin underline.
        for (k in 0 until 20) for (y in 18 until 42) for (x in 400 + k * 30 until 400 + k * 30 + 18) g[x, y] = 0
        for (y in 48 until 51) for (x in 350 until 1100) g[x, y] = 0
        val out = TableScan.forGallery(g)!!
        for (y in 18 until 51) for (x in 350 until 1100) assertEquals("title ($x,$y)", g[x, y], out[x, y])
    }

    @Test fun theGalleryCopyDoesNotGuessWhenTheBandBuriesTheRule() {
        val g = page(frameLeft = 20); band(g, 0, null, 40)
        val out = TableScan.forGallery(g)
        // Either nothing is removed, or at most what lies left of the buried rule — never the table.
        if (out != null) insideUnchanged(g, out, x0 = 20)
    }

    @Test fun aCleanPageIsSavedToTheGalleryAsItIs() {
        assertNull(TableScan.forGallery(page()))
        assertNull(TableScan.forGallery(Gray.of(900, 1200, 255)))
    }
}
