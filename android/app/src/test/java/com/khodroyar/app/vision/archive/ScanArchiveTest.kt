package com.khodroyar.app.vision.archive

import com.khodroyar.app.vision.CellBox
import com.khodroyar.app.vision.ReportCell
import com.khodroyar.app.vision.ReportField
import com.khodroyar.app.vision.ReportRead
import com.khodroyar.app.vision.ReportRowRead
import com.khodroyar.app.vision.ReportTotals
import com.khodroyar.app.workreport.company.CompanyColumn
import com.khodroyar.app.workreport.company.CompanyFormBuilder
import com.khodroyar.app.workreport.company.CompanyProfile
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

/** 8.0.0 scan archive: originals kept byte-for-byte, data reopened exactly, links, backup round trip, restarts. */
class ScanArchiveTest {
    private val headers = listOf("ردیف", "تاریخ", "مبداء", "مقصد", "کیلومتر", "ساعات در اختیار", "عوارض بزرگراه", "هتل", "غذا", "عوارض", "سری")
    private val fields = listOf(ReportField.OTHER, ReportField.DATE, ReportField.ORIGIN, ReportField.DESTINATION, ReportField.KM, ReportField.HOURS,
        ReportField.OTHER, ReportField.OTHER, ReportField.OTHER, ReportField.OTHER, ReportField.OTHER)

    private fun cell(i: Int, value: String, conf: Float = 0.93f, review: Boolean = false, edited: Boolean = false, readable: Boolean = true) =
        ReportCell(fields[i], headers[i], if (edited) value else "$value ", value, conf, readable, CellBox(i / 11f, 0.2f, (i + 1) / 11f, 0.25f),
            review, issue = if (review) "نامطمئن" else "", edited = edited, checked = !review && !edited)

    private fun sample(): ReportRead {
        val rows = listOf(
            listOf("1", "1405/05/01", "پایگاه", "فرودگاه", "120", "4", "0", "0", "0", "0", "17"),
            listOf("2", "1405/05/03", "نجف آباد", "اصفهان", "65", "3", "0", "0", "0", "0", ""),
            listOf("3", "1405/05/09", "اصفهان", "کاشان", "260", "9", "0", "0", "0", "0", ""),
        ).mapIndexed { r, values ->
            ReportRowRead(r + 1, values.mapIndexed { i, v ->
                when {
                    r == 1 && i == 4 -> cell(i, v, 0.41f, review = true)
                    r == 2 && i == 2 -> cell(i, v, 1f, edited = true)
                    r == 2 && i == 10 -> cell(i, "", 0.1f, review = true, readable = false)
                    else -> cell(i, v)
                }
            }, CellBox(0f, 0.2f + r * 0.05f, 1f, 0.25f + r * 0.05f), issue = if (r == 1) "جمع ردیف" else "", confirmed = r == 0)
        }
        return ReportRead(headers, fields, rows, ruled = true, templateNote = "قالب ۱۱ ستونی", modelVersion = "m-1", runtimeVersion = "r-2",
            elapsedMs = 41_000, totals = listOf(ReportTotals.Column(4, "445")))
    }

    private fun tempDir(): File = Files.createTempDirectory("scan-archive").toFile()

    private fun jpeg(size: Int, seed: Int): File = File.createTempFile("photo", ".bin").apply {
        writeBytes(ByteArray(size) { i -> if (i == 0) 0xFF.toByte() else if (i == 1) 0xD8.toByte() else ((i * 31 + seed) % 251).toByte() })
    }

    private fun record(id: String, at: Long) = ScanRecord(id = id, createdAt = at, date = "1405/06/17", time = "13:53", source = "اسکنر برنامه",
        mode = "HYBRID", quarterTurns = 1, modelCalls = 12, modelLoaded = true, gridRows = 35, gridColumns = 11, notes = listOf("صفحه صاف شد"))

    @Test fun codecKeepsEveryCellFlagAndBox() {
        val read = sample()
        val back = ReportReadCodec.fromJson(JSONObject(ReportReadCodec.toJson(read).toString()))
        assertEquals(read, back)
        assertEquals(0.41f, back.rows[1].cells[4].confidence, 1e-6f)
        assertTrue(back.rows[2].cells[2].edited)
        assertFalse(back.rows[2].cells[10].readable)
        assertEquals("445", back.totals.single().printed)
        assertEquals(listOf("1", "1405/05/01", "پایگاه", "فرودگاه", "120", "4", "0", "0", "0", "0", "17"), ReportReadCodec.table(back)[0])
        assertEquals("", ReportReadCodec.table(back)[2][10]) // unread stays blank, never 0
    }

    @Test fun createKeepsOriginalBytesAndSurvivesNewInstance() {
        val root = tempDir()
        val original = jpeg(300_000, 7); val page = jpeg(120_000, 3); val prepared = jpeg(50_000, 9)
        val read = sample()
        val rec = ScanArchive(root).create(record("scan-aaaa1111", 1000).withRead(read), read,
            mapOf(ScanFile.Role.ORIGINAL to original, ScanFile.Role.PAGE to page, ScanFile.Role.PREPARED to prepared))
        original.delete(); page.delete() // the caller's cache copies disappear (as the scanner cache does)
        // "app restart": a fresh instance on the same folder
        val again = ScanArchive(root)
        val listed = again.list().single()
        assertEquals(rec, listed)
        assertEquals(3, listed.rows); assertEquals(11, listed.columns); assertEquals("1405/05/01", listed.firstDate); assertEquals("1405/05/09", listed.lastDate)
        assertEquals("1405/05", listed.month)
        assertEquals(1, listed.edited)
        val f = again.file("scan-aaaa1111", ScanFile.Role.ORIGINAL)!!
        assertEquals("original.jpg", f.name)
        assertEquals(300_000L, f.length())
        assertEquals(listed.files.first { it.role == ScanFile.Role.ORIGINAL }.sha256, ScanArchive.sha256(f))
        assertArrayEquals(jpeg(300_000, 7).readBytes(), f.readBytes())
        assertEquals(read, again.read("scan-aaaa1111"))
    }

    @Test fun correctionsConfirmationAndLinksPersist() {
        val root = tempDir()
        val read = sample()
        val archive = ScanArchive(root)
        archive.create(record("scan-bbbb2222", 2000).withRead(read), read, mapOf(ScanFile.Role.ORIGINAL to jpeg(1000, 1)))
        val fixed = read.copy(rows = read.rows.map { r -> if (r.index != 2) r else r.copy(cells = r.cells.mapIndexed { i, c ->
            if (i == 4) c.copy(value = "85", raw = "85", edited = true, needsReview = false, confidence = 1f) else c }, issue = "") })
        archive.updateRead("scan-bbbb2222", fixed, ScanRecord.Status.READ)
        assertEquals("85", ScanArchive(root).read("scan-bbbb2222")!!.rows[1].cells[4].value)
        val confirmed = archive.updateRead("scan-bbbb2222", fixed, ScanRecord.Status.CONFIRMED)!!
        assertEquals(ScanRecord.Status.CONFIRMED, confirmed.status)
        assertTrue(confirmed.confirmedAt > 0)
        // a later edit never downgrades a confirmed scan
        assertEquals(ScanRecord.Status.CONFIRMED, archive.updateRead("scan-bbbb2222", fixed, ScanRecord.Status.READ)!!.status)
        archive.linkServices("scan-bbbb2222", listOf(ScanRecord.ServiceLink("svc-1", 1, "1405/05/01"), ScanRecord.ServiceLink("svc-2", 2, "1405/05/03")))
        archive.linkServices("scan-bbbb2222", listOf(ScanRecord.ServiceLink("svc-2", 2, "1405/05/03")))
        assertEquals(listOf("svc-1", "svc-2"), ScanArchive(root).get("scan-bbbb2222")!!.services.map { it.serviceId })
        archive.unlinkServices("scan-bbbb2222", listOf("svc-2"))
        assertEquals(listOf("svc-1"), ScanArchive(root).get("scan-bbbb2222")!!.services.map { it.serviceId })
    }

    @Test fun listIsNewestFirstAndDeleteRemovesOnlyThatScan() {
        val archive = ScanArchive(tempDir())
        val read = sample()
        archive.create(record("scan-old00001", 1000).withRead(read), read, emptyMap())
        archive.create(record("scan-new00002", 5000).withRead(read), read, emptyMap())
        assertEquals(listOf("scan-new00002", "scan-old00001"), archive.list().map { it.id })
        assertTrue(archive.delete("scan-new00002"))
        assertEquals(listOf("scan-old00001"), archive.list().map { it.id })
        assertNull(archive.get("scan-new00002"))
    }

    @Test fun rejectsPathTraversalIds() {
        val archive = ScanArchive(tempDir())
        val r = runCatching { archive.get("../../etc") }
        assertTrue(r.isFailure || r.getOrNull() == null)
        assertTrue(runCatching { archive.create(record("../x", 1), sample(), emptyMap()) }.isFailure)
    }

    @Test fun backupRoundTripRestoresFilesAndData() {
        val src = ScanArchive(tempDir())
        val read = sample()
        src.create(record("scan-cccc3333", 3000).withRead(read), read, mapOf(ScanFile.Role.ORIGINAL to jpeg(40_000, 5), ScanFile.Role.PREPARED to jpeg(9_000, 6)))
        src.linkServices("scan-cccc3333", listOf(ScanRecord.ServiceLink("svc-9", 3, "1405/05/09")))
        val json = ScanArchiveBackup.export(src) { Base64.getEncoder().encodeToString(it) }
        val text = JSONObject().put(ScanArchiveBackup.KEY, json).toString()
        val parsed = ScanArchiveBackup.parse(JSONObject(text).getJSONObject(ScanArchiveBackup.KEY)) { Base64.getDecoder().decode(it) }
        val dst = ScanArchive(tempDir())
        dst.create(record("scan-dddd4444", 1).withRead(read), read, emptyMap()) // replaced by the restore
        assertEquals(1, ScanArchiveBackup.apply(dst, parsed))
        val rec = dst.list().single()
        assertEquals("scan-cccc3333", rec.id)
        assertEquals(listOf("svc-9"), rec.services.map { it.serviceId })
        assertArrayEquals(src.file(rec.id, ScanFile.Role.ORIGINAL)!!.readBytes(), dst.file(rec.id, ScanFile.Role.ORIGINAL)!!.readBytes())
        assertEquals(read, dst.read(rec.id))
    }

    @Test fun backupWithTamperedImageIsRejectedBeforeRestore() {
        val src = ScanArchive(tempDir())
        val read = sample()
        src.create(record("scan-eeee5555", 3000).withRead(read), read, mapOf(ScanFile.Role.ORIGINAL to jpeg(4_000, 5)))
        val json = ScanArchiveBackup.export(src) { Base64.getEncoder().encodeToString(it) }
        val file = json.getJSONArray("scans").getJSONObject(0).getJSONArray("files").getJSONObject(0)
        val bytes = Base64.getDecoder().decode(file.getString("data")); bytes[100] = (bytes[100] + 1).toByte()
        file.put("data", Base64.getEncoder().encodeToString(bytes))
        assertTrue(runCatching { ScanArchiveBackup.parse(json) { Base64.getDecoder().decode(it) } }.isFailure)
    }

    @Test fun generatedFormOfAScanUsesTheReadTableOnly() {
        val read = sample()
        val doc = CompanyFormBuilder.fromScan(read.headers, ReportReadCodec.table(read), CompanyProfile(driverCode = "245"), "1405/06/17", "اسکن")
        assertEquals(1405, doc.year); assertEquals(5, doc.month)
        assertEquals("1405/05/01", doc.from); assertEquals("1405/05/31", doc.to)
        assertEquals(3, doc.rows.size)
        assertEquals(445.0, doc.total(CompanyColumn.KM), 0.0)
        assertEquals("17", doc.rows[0].serial)
        assertEquals("", doc.rows[2].serial)
        assertNotNull(doc.rows[1].km)
    }
}
