package com.khodroyar.app.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 7.0.6 «حافظهٔ خواندن» ([GlyphMemory]): titles and words read on an earlier page come back without the model, the
 * user's confirmed spelling wins, and nothing else is ever taken for a remembered word. Synthetic "words" (strokes in
 * a cell); accuracy on the real sheets was measured with the audit pages (see [GlyphMemory]).
 */
class VisionMemoryTest {

    /** A cell of [w]×[h] with filled rectangles (x, y, width, height), shifted by [dx]/[dy] and stretched by [sx]. */
    private fun cell(vararg rects: IntArray, dx: Int = 0, dy: Int = 0, sx: Double = 1.0, w: Int = 160, h: Int = 40): GlyphOps.Mask {
        val m = GlyphOps.Mask(w, h)
        for (r in rects) {
            val x0 = (20 + r[0] * sx).toInt() + dx; val x1 = (20 + (r[0] + r[2]) * sx).toInt() + dx
            for (y in r[1] + dy until r[1] + r[3] + dy) for (x in x0 until x1) if (x in 0 until w && y in 0 until h) m.px[y * w + x] = true
        }
        return m
    }

    // Two "words": the same overall size, different strokes (as «اصفهان» and «فولاد» in a مبداء column).
    private fun wordA(dx: Int = 0, dy: Int = 0, sx: Double = 1.0) =
        cell(intArrayOf(0, 24, 110, 5), intArrayOf(0, 8, 5, 20), intArrayOf(40, 8, 5, 20), intArrayOf(80, 12, 5, 16), dx = dx, dy = dy, sx = sx)
    private fun wordB(dx: Int = 0, dy: Int = 0, sx: Double = 1.0) =
        cell(intArrayOf(0, 10, 110, 5), intArrayOf(20, 10, 5, 19), intArrayOf(60, 15, 5, 14), intArrayOf(100, 6, 5, 22), dx = dx, dy = dy, sx = sx)

    private fun sig(m: GlyphOps.Mask) = TextColumnClusters.signature(m)!!
    private val T = GlyphMemory.Kind.TEXT

    @Test fun aRememberedWordIsRecognisedOnAnotherPrintButAnotherWordIsNot() {
        val mem = GlyphMemory()
        mem.remember(T, 0, sig(wordA()), "اصفهان", 0.9f, user = false)
        val again = mem.lookup(T, 0, sig(wordA(dx = 7, dy = 2, sx = 1.06)))
        assertNotNull(again)
        assertEquals("اصفهان", again!!.text)
        assertEquals(0.9f, again.confidence) // the model's confidence is kept: a doubtful read stays shown for review
        assertFalse(again.user)
        assertTrue(GlyphOps.dot(sig(wordA()).v, sig(wordB()).v) < GlyphMemory.MIN_SIMILARITY)
        assertNull(mem.lookup(T, 0, sig(wordB())))
        assertNull(mem.lookup(T, 0, null))
    }

    @Test fun theUsersConfirmedSpellingBeatsTheModelAndIsNeverOverwrittenByIt() {
        val mem = GlyphMemory()
        // The model misread «فولاد و بالعکس» on the Aban phone photo (7.0.5 diagnostic report).
        mem.remember(T, 0, sig(wordA()), "فولاد ر بالگی", 0.6f, user = false)
        val row = ReportRowRead(1, listOf(ReportCell(ReportField.DESTINATION, "مقصد", "فولاد و بالعکس", "فولاد و بالعکس", 1f, true, null, false,
            glyph = sig(wordA(dx = 3)))), null)
        mem.learn(listOf(row))
        val hit = mem.lookup(T, 0, sig(wordA(dx = -4, sx = 0.97)))!!
        assertEquals("فولاد و بالعکس", hit.text)
        assertTrue(hit.user)
        assertEquals(1f, hit.confidence)
        assertEquals(1, mem.size) // the wrong model answer is gone
        // A later model answer for the same ink does not replace (or join) the confirmed one.
        mem.remember(T, 0, sig(wordA(dy = 1)), "فولاد ر بالگی", 0.6f, user = false)
        assertEquals("فولاد و بالعکس", mem.lookup(T, 0, sig(wordA()))!!.text)
        assertEquals(1, mem.size)
    }

    @Test fun aConfirmedTableAddsEachRenderingOnceAndSkipsBlankOrUnreadableCells() {
        val mem = GlyphMemory()
        fun c(v: String, m: GlyphOps.Mask?, readable: Boolean = true) =
            ReportCell(ReportField.ORIGIN, "مبداء", v, v, 1f, readable, null, false, glyph = m?.let { sig(it) })
        val rows = (1..20).map { r ->
            ReportRowRead(r, listOf(c(if (r % 2 == 0) "اصفهان" else "فولاد", if (r % 2 == 0) wordA(dx = r % 5) else wordB(dy = r % 3)),
                c("", null), c("؟", wordB(), readable = false)), null)
        }
        mem.learn(rows)
        assertEquals(2, mem.size)
        assertEquals(2, mem.confirmedCount)
        assertEquals("اصفهان", mem.lookup(T, 0, sig(wordA()))!!.text)
        assertEquals("فولاد", mem.lookup(T, 0, sig(wordB()))!!.text)
    }

    @Test fun headerTitlesAreKeptPerColumnAndPerFormSize() {
        val mem = GlyphMemory()
        val h = GlyphMemory.Kind.HEADER
        mem.remember(h, GlyphMemory.headerSlot(4, 11), sig(wordA()), "کیلومتر", 1f, user = false)
        assertEquals("کیلومتر", mem.lookup(h, GlyphMemory.headerSlot(4, 11), sig(wordA(dx = 2)))!!.text)
        assertNull(mem.lookup(h, GlyphMemory.headerSlot(5, 11), sig(wordA())))  // another column
        assertNull(mem.lookup(h, GlyphMemory.headerSlot(4, 12), sig(wordA())))  // another form
        assertNull(mem.lookup(T, 0, sig(wordA())))                                // titles are not words
    }

    @Test fun twoRememberedCellsThatSayDifferentThingsGiveNoAnswer() {
        val q = GlyphMemory.quantise(sig(wordA()).v)
        val a = sig(wordA()).aspect
        val mem = GlyphMemory(listOf(GlyphMemory.Entry(T, 0, a, q, "اصفهان", 0.9f, false, 1), GlyphMemory.Entry(T, 0, a, q, "اصلهان", 0.9f, false, 1)))
        assertNull(mem.lookup(T, 0, sig(wordA())))
    }

    @Test fun theMemoryFileRoundTripsAndABrokenFileIsIgnored() {
        val dir = java.nio.file.Files.createTempDirectory("glyph-memory").toFile()
        try {
            val store = GlyphMemoryStore(File(dir, "vision/glyph-memory.txt"))
            assertEquals(0, store.load().size)
            val mem = GlyphMemory()
            mem.remember(T, 0, sig(wordA()), "اصفهان", 0.9f, user = false)
            mem.remember(T, 0, sig(wordB()), "فولاد\tو\nبالعکس", 1f, user = true)
            mem.remember(GlyphMemory.Kind.HEADER, GlyphMemory.headerSlot(2, 11), sig(wordB()), "مبداء", 1f, user = false)
            store.save(mem)
            val back = store.load()
            assertEquals(3, back.size)
            assertEquals(1, back.confirmedCount)
            val b = back.lookup(T, 0, sig(wordB()))!!
            assertEquals("فولاد و بالعکس", b.text) // tabs/new lines inside a word cannot break the file
            assertTrue(b.similarity > 0.99)       // one byte per pixel loses nothing that matters
            assertEquals(0.9f, back.lookup(T, 0, sig(wordA()))!!.confidence)
            assertEquals("مبداء", back.lookup(GlyphMemory.Kind.HEADER, GlyphMemory.headerSlot(2, 11), sig(wordB()))!!.text)
            File(dir, "vision/glyph-memory.txt").writeText("garbage\nT\t0\t1")
            assertEquals(0, store.load().size)
            store.clear()
            assertEquals(0, store.load().size)
        } finally { dir.deleteRecursively() }
    }

    @Test fun theMemoryStaysBoundedAndDropsTheOldestModelAnswersFirst() {
        val rng = java.util.Random(7)
        // Random signatures are nearly orthogonal: every one is a different "word".
        fun random() = TextColumnClusters.Signature(GlyphOps.normalised(IntArray(GlyphMemory.SIGNATURE_SIZE) { rng.nextInt(256) }), 3.0)
        val mem = GlyphMemory()
        val confirmed = random()
        mem.remember(T, 0, confirmed, "confirmed", 1f, user = true, now = 0)
        val first = random()
        mem.remember(T, 0, first, "oldest", 0.9f, user = false, now = 1)
        repeat(GlyphMemory.MAX_ENTRIES + 20) { k -> mem.remember(T, 0, random(), "w$k", 0.9f, user = false, now = 10L + k) }
        assertEquals(GlyphMemory.MAX_ENTRIES, mem.size)
        assertEquals("confirmed", mem.lookup(T, 0, confirmed)!!.text) // older than all, but confirmed
        assertNull(mem.lookup(T, 0, first))                            // the oldest model answer went first
    }
}
