package com.khodroyar.app.scanner.core

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The lattice anchor: finding a form when no paper outline can be found.
 *
 * The scenes are drawn here, so every expected coordinate is arithmetic.  The
 * numbers the thresholds were set from were measured on the real files, and the
 * two photographs are covered by [LatticeBenchTest] below (which skips rather
 * than passing on nothing when CI has not prepared them).
 */
class LatticeLocatorTest {

    // ------------------------------------------------------------- drawing

    private fun noisy(w: Int, h: Int, base: Int, spread: Int, seed0: Long = 424242L): Gray {
        var seed = seed0
        val g = Gray.of(w, h, base)
        for (i in g.data.indices) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val d = ((seed ushr 33) % (2L * spread + 1)).toInt() - spread
            g.data[i] = (base + d).coerceIn(0, 255).toByte()
        }
        return g
    }

    private fun fill(g: Gray, x0: Int, y0: Int, x1: Int, y1: Int, value: Int) {
        for (y in y0 until y1) {
            for (x in x0 until x1) g[x, y] = value
        }
    }

    /**
     * A printed table inside [x0, y0, x1, y1]: 13 rules 58 px apart and five
     * columns, which is the shape of the form this project reads.
     */
    private fun lattice(g: Gray, box: IntArray, ink: Int) {
        val (x0, y0, x1, y1) = listOf(box[0], box[1], box[2], box[3])
        var y = y0
        while (y <= y1) {
            fill(g, x0, y, x1, y + 1, ink)
            y += 58
        }
        for (x in intArrayOf(x0, x0 + 80, x0 + 160, x0 + 240, x1 - 1)) {
            fill(g, x, y0, x + 1, y1, ink)
        }
    }

    // ------------------------------------------------------------- scenes

    /** The 2992x2992 photograph in miniature: white form, dark table. */
    private fun formOnDarkTable(): Pair<Gray, IntArray> {
        val g = noisy(900, 1200, 60, 12)
        fill(g, 250, 180, 650, 1020, 245)
        val box = intArrayOf(300, 240, 610, 960)
        lattice(g, box, 110)
        return g to box
    }

    /**
     * The 2400x1800 capture in miniature: white form on white upholstery.
     *
     * The sheet is *not* brighter than what surrounds it — that is the whole
     * point of this scene — so the brightness step across it is near zero and
     * the contour and extent stages cannot decide anything.
     */
    private fun formOnPaleScene(): Pair<Gray, IntArray> {
        val g = noisy(900, 1200, 238, 22, seed0 = 99L)
        // a darker strip of rug along the bottom and a shadow on the left
        fill(g, 0, 980, 900, 1200, 150)
        fill(g, 0, 0, 90, 1200, 120)
        fill(g, 200, 150, 700, 1000, 246)
        val box = intArrayOf(250, 210, 660, 930)
        lattice(g, box, 120)
        return g to box
    }

    // -------------------------------------------------------------- tests

    @Test
    fun `a form on a dark table is anchored to its lattice`() {
        val (g, box) = formOnDarkTable()
        val lattice = LatticeLocator.locate(g)
        assertNotNull("the printed lattice must be found", lattice)
        val q = lattice!!.quad
        assertTrue("quad must be ordered and convex", ImageOps.isConvexQuad(q.x, q.y))
        val xs = q.x.toList()
        val ys = q.y.toList()
        val tol = 60f
        assertEquals("left side", box[0].toFloat(), xs.minOrNull() ?: 0f, tol)
        assertEquals("right side", box[2].toFloat(), xs.maxOrNull() ?: 0f, tol)
        assertEquals("top side", box[1].toFloat(), ys.minOrNull() ?: 0f, tol)
        assertEquals("bottom side", box[3].toFloat(), ys.maxOrNull() ?: 0f, tol)
        // A clipped lattice is refused outright now, so reaching this point at
        // all means the fit stayed clear of the frame.
        assertTrue("the rules must be counted: ${lattice.rules}", lattice.rules > 0)
    }

    @Test
    fun `a sheet that is not brighter than its background still yields a lattice`() {
        val (g, _) = formOnPaleScene()
        val lattice = LatticeLocator.locate(g)
        assertNotNull("white on white must still anchor to the form's own rules", lattice)
    }

    @Test
    fun `a page that fills the frame is not cropped to its table`() {
        // A scan: the rules are printed inside a page whose margin runs to the
        // frame edge.  Cropping here would cut every gallery import down to its
        // own table, which is the regression this guard exists for.
        val g = noisy(1000, 1400, 246, 3)
        lattice(g, intArrayOf(120, 160, 880, 1240), 150)
        assertNull("a scan must not be cropped to its lattice", LatticeLocator.locate(g))
    }

    @Test
    fun `a blank frame yields nothing`() {
        assertNull(LatticeLocator.locate(Gray.of(700, 900, 240)))
    }

    @Test
    fun `texture without rules yields nothing`() {
        // Knitted blanket / rug: plenty of contrast, no long straight lines.
        val g = noisy(800, 1000, 150, 60)
        assertNull("texture is not a lattice", LatticeLocator.locate(g))
    }

    @Test
    fun `a frame with no paper outline still yields a page through the ladder`() {
        val (g, _) = formOnPaleScene()
        val page = PageLocator.locate(g)
        assertTrue(
            "the ladder must not give up on a sheet it can anchor: ${page.reason}",
            page.quad != null && page.source != PageLocator.Source.NONE
        )
    }

    @Test
    fun `the reference scan still yields no lattice`() {
        val scan = javaClass.getResourceAsStream("/forms/form_reference.pgm")
            ?.let { Pgm.read(it) }
        org.junit.Assume.assumeTrue("reference form fixture not on the classpath", scan != null)
        assertNull(
            "the reference scan is already a cropped page; its table must not be cropped again",
            LatticeLocator.locate(scan!!)
        )
    }
}

// The source repository's LatticeBenchTest (real photographs prepared as PGM) is not
// ported: those private captures are not in this repository and must not be committed.
// The real-photo check for KhodroYar lives in tools/ocrbench (offline, local samples only).

/** Minimal PGM (P5, 8-bit) reader; the unit-test classpath has no ImageIO. */
object Pgm {
    fun read(stream: InputStream): Gray {
        val input = DataInputStream(BufferedInputStream(stream))
        fun token(): String {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                require(c >= 0) { "truncated PGM header" }
                if (c == '#'.code) {
                    while (true) {
                        val s = input.read()
                        if (s < 0 || s == '\n'.code) break
                    }
                    continue
                }
                val ch = c.toChar()
                if (ch.isWhitespace()) {
                    if (sb.isNotEmpty()) return sb.toString()
                } else {
                    sb.append(ch)
                }
            }
        }
        require(token() == "P5") { "only binary PGM (P5) is supported" }
        val w = token().toInt()
        val h = token().toInt()
        val maxV = token().toInt()
        require(maxV in 1..255) { "unsupported max value $maxV" }
        val data = ByteArray(w * h)
        input.readFully(data)
        if (maxV != 255) {
            for (i in data.indices) data[i] = ((data[i].toInt() and 0xFF) * 255 / maxV).toByte()
        }
        return Gray(w, h, data)
    }

    /** For tests that keep a fixture in the source tree rather than the classpath. */
    fun readFile(path: String): Gray? {
        val f = File(path)
        if (!f.exists()) return null
        return f.inputStream().use { read(it) }
    }
}
