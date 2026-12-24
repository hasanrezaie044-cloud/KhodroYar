package com.khodroyar.app.workreport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ReportScansTest {
    private val dir = Files.createTempDirectory("scans").toFile()
    private val original = ReportPage("p1", "11111111-aaaa.img", "photo.heic", -1, 1)

    @Test
    fun `a scan remembers the untouched original`() {
        val s = ReportScans(dir)
        s.record("22222222-bbbb.img", original)
        val scanned = ReportPage("p2", "22222222-bbbb.img", "اسکن · photo.heic")
        assertEquals(original, s.originalOf(scanned))
        assertTrue(s.isScan(scanned))
        assertFalse(s.isScan(original))
        // Persisted, not just in memory.
        assertEquals(original, ReportScans(dir).originalOf(scanned))
    }

    @Test
    fun `re-scanning a scan still points at the first original`() {
        val s = ReportScans(dir)
        s.record("22222222-bbbb.img", original)
        val first = ReportPage("p2", "22222222-bbbb.img", "اسکن · photo.heic")
        s.record("33333333-cccc.img", first)
        assertEquals(original, s.originalOf(ReportPage("p3", "33333333-cccc.img", "x")))
    }

    @Test
    fun `a pdf page original keeps its page index and rotation`() {
        val s = ReportScans(dir)
        val pdf = ReportPage("p9", "44444444-dddd.pdf", "report.pdf", 3, 2)
        s.record("55555555-eeee.img", pdf)
        assertEquals(pdf, s.originalOf(ReportPage("x", "55555555-eeee.img", "x")))
    }

    @Test
    fun `clear forgets every scan and corrupt data is ignored`() {
        val s = ReportScans(dir)
        s.record("22222222-bbbb.img", original)
        s.clear()
        assertNull(s.originalOf(ReportPage("p2", "22222222-bbbb.img", "x")))
        dir.resolve("scans.json").writeText("{not json")
        assertNull(ReportScans(dir).originalOf(ReportPage("p2", "22222222-bbbb.img", "x")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `path traversal names are rejected`() {
        ReportScans(dir).record("../evil.img", original)
    }
}
