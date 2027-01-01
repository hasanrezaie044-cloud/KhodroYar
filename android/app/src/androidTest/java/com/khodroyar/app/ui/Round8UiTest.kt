package com.khodroyar.app.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.khodroyar.app.core.rates.Rates
import com.khodroyar.app.data.db.AppDatabase
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.data.repo.QuickEntries
import com.khodroyar.app.ui.components.LocalLanguage
import com.khodroyar.app.ui.components.LocalToolHeader
import com.khodroyar.app.ui.components.ToolHeaderState
import com.khodroyar.app.ui.screens.CompanyFormSheet
import com.khodroyar.app.ui.screens.ProfilePage
import com.khodroyar.app.ui.screens.ScanArchiveScreen
import com.khodroyar.app.ui.screens.VisionReportScreen
import com.khodroyar.app.ui.theme.AppPalette
import com.khodroyar.app.ui.theme.CarManagerTheme
import com.khodroyar.app.vision.CellBox
import com.khodroyar.app.vision.ReportCell
import com.khodroyar.app.vision.ReportField
import com.khodroyar.app.vision.ReportRead
import com.khodroyar.app.vision.ReportRowRead
import com.khodroyar.app.vision.VisionReportViewModel
import com.khodroyar.app.vision.archive.ReportReadCodec
import com.khodroyar.app.vision.archive.ScanArchive
import com.khodroyar.app.vision.archive.ScanFile
import com.khodroyar.app.vision.archive.ScanRecord
import com.khodroyar.app.workreport.company.CompanyColumn
import com.khodroyar.app.workreport.company.CompanyFormBuilder
import com.khodroyar.app.workreport.company.CompanyFormPdf
import com.khodroyar.app.workreport.company.CompanyFormXlsx
import com.khodroyar.app.workreport.company.CompanyReportSource
import com.khodroyar.app.workreport.company.PayrollEntry
import com.khodroyar.app.workreport.company.PayrollField
import com.khodroyar.app.workreport.company.PayrollSheet
import com.khodroyar.app.workreport.company.PayrollSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 8.0.0 on the disposable CI emulator with synthetic data: the company «صورت حساب کارکرد» (screen, real Android PDF
 * and XLSX), the scan archive (persisted originals, reopened without reading again, backup round trip) and the new
 * profile page. Screenshots and the generated files go to Download/KhodroYar-UI-Smoke.
 */
class Round8UiTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val db get() = AppDatabase.get(context)
    private lateinit var repository: AppRepository
    private val header = ToolHeaderState()
    private val viewModels = ViewModelStore()

    @Before fun seed() {
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "A disposable emulator is required." }
        WorkManager.getInstance(context).cancelAllWork().result.get()
        QuickEntries.invalidate()
        SettingsStore.get(context).acknowledgeQuickMileageNotice()
        repository = AppRepository(context)
        repository.updateSettings { AppSettings(userFirstName = "حسن", userLastName = "رضائی خولنجانی", driverCode = "245",
            companyName = "شرکت آتیه تعاون سپاهان", vehicleName = "سورن", vehiclePlate = "41 ط 153 - 13", avatarId = 3,
            remindInstallments = false, remindOilChange = false, remindBodyInsurance = false, remindVehicleInsurance = false,
            remindInspection = false, remindBackup = false, autoBackupEnabled = false) }
        context.getSharedPreferences("car_manager_onboarding", Context.MODE_PRIVATE).edit().clear().commit()
        runBlocking {
            withContext(Dispatchers.IO) { db.clearAllTables() }
            db.trafficRoutes().insertMissing(com.khodroyar.app.traffic.TrafficRoutes.defaults())
            repository.saveRatesForYear(1405, Rates(nightKm = 30_000.0, hour = 150_000.0, toll = 120_000.0))
            fun s(id: String, date: String, start: String, km: Double, h: Double, from: String, to: String, req: String = "", toll: Int = 0,
                food: Double = 0.0, mToll: Double = 0.0, type: String = "night", note: String = "", income: Long = 2_500_000) =
                ServiceEntity(id, date, type, "soren", km, h, h, start, "", from, to, "", req, toll, food, mToll, 0.0, income,
                    "2026-01-01T00:00:00Z", description = note)
            listOf(
                s("m1", "1405/05/01", "07:00", 120.0, 4.0, "پایگاه", "فرودگاه", req = "1000969132"),
                s("m2", "1405/05/01", "15:30", 65.0, 3.0, "نجف آباد", "اصفهان", toll = 2),
                s("m3", "1405/05/04", "06:10", 260.0, 9.0, "اصفهان", "کاشان", req = "1000970001", toll = 1, food = 450_000.0),
                s("m4", "1405/05/09", "08:00", 410.0, 14.0, "اصفهان", "تهران", type = "mission", mToll = 380_000.0, note = "هتل: 2500000"),
                s("m5", "1405/05/31", "20:00", 48.0, 2.5, "پالایشگاه", "پایگاه"),
                s("leave", "1405/05/15", "", 0.0, 0.0, "", "", type = "leave"),
                s("shahrivar", "1405/06/01", "07:00", 99.0, 3.0, "پایگاه", "مبارکه"),
                s("tir", "1405/04/31", "07:00", 77.0, 3.0, "پایگاه", "مبارکه"),
            ).forEach { db.services().insert(it) }
        }
        repository.payrollStore.save(PayrollSheet("1405/05")
            .with(PayrollField.SALARY, PayrollEntry(999_318_596, PayrollSource.MANUAL))
            .with(PayrollField.BONUS, PayrollEntry(12_500_000, PayrollSource.MANUAL))
            .with(PayrollField.INSURANCE, PayrollEntry(27_699_434, PayrollSource.MANUAL)))
        repository.scanArchive.clear()
    }

    @After fun clearViewModels() { InstrumentationRegistry.getInstrumentation().runOnMainSync { viewModels.clear() } }

    /** setContent may run once per test: later screens are swapped into the same composition. */
    private var screen by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var started = false

    private fun render(content: @Composable () -> Unit) {
        if (started) { compose.runOnIdle { screen = content }; compose.waitForIdle(); return }
        screen = content; started = true
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f), LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalLanguage provides "fa", LocalToolHeader provides header) {
                CarManagerTheme(darkTheme = false, palette = AppPalette.INDIGO_PAPER) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box(Modifier.fillMaxSize()) { screen?.invoke() } }
                }
            }
        }
    }

    private fun waitForTag(tag: String, ms: Long = 20_000) =
        compose.waitUntil(ms) { compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun png(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)); out.toByteArray() }

    /** [tag]: capture that node (a bottom sheet lives in its own window, so the last root is not the sheet). */
    private fun shot(name: String, tag: String? = null) {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        val node = if (tag != null) compose.onNodeWithTag(tag) else compose.onAllNodes(isRoot()).onLast()
        val bitmap = node.captureToImage().asAndroidBitmap()
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "$name.png", "image/png", png(bitmap))
        bitmap.recycle()
    }

    /** Opens the PDF with Android's own renderer: page count and a bitmap of page 1. */
    private fun renderPdf(file: File): Pair<Int, Bitmap> {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(0).use { p ->
                    val bmp = Bitmap.createBitmap(p.width * 2, p.height * 2, Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    return r.pageCount to bmp
                }
            }
        }
    }

    private fun xlsxEntries(bytes: ByteArray): Map<String, String> {
        val out = linkedMapOf<String, String>()
        ZipInputStream(bytes.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; out[e.name] = z.readBytes().toString(Charsets.UTF_8) } }
        return out
    }

    @Test fun companyStatementScreenPdfAndXlsxUseOnlyTheMonthsRegisteredServices() {
        val source = CompanyReportSource(context, repository)
        val doc = runBlocking { source.build(1405, 5) }
        // Whole Mordad, in date then time order; Tir 31 / Shahrivar 1 and the leave record are not rows.
        assertEquals("1405/05/01", doc.from); assertEquals("1405/05/31", doc.to)
        assertEquals(listOf("1405/05/01", "1405/05/01", "1405/05/04", "1405/05/09", "1405/05/31"), doc.rows.map { it.date })
        assertEquals(1, doc.excluded)
        assertEquals(903.0, doc.total(CompanyColumn.KM), 0.0)
        assertEquals(32.5, doc.total(CompanyColumn.HOURS), 0.0)
        assertEquals(240_000L, doc.rows[1].highway)   // 2 × toll rate of 1405
        assertEquals(120_000L, doc.rows[2].highway)
        assertEquals(450_000L, doc.rows[2].food)
        assertEquals(380_000L, doc.rows[3].toll)
        assertEquals(2_500_000L, doc.rows[3].hotel)
        assertEquals("1000969132", doc.rows[0].request)
        assertEquals("", doc.rows[0].serial)
        assertEquals("245", doc.profile.driverCode)
        assertEquals(1_011_818_596L, doc.payroll!!.gross)
        assertEquals(984_119_162L, doc.payroll!!.net)
        // Shahrivar has 31 days, Esfand 1405 is not a leap year.
        assertEquals("1405/06/31", runBlocking { source.build(1405, 6) }.to)
        assertEquals("1405/12/29", runBlocking { source.build(1405, 12) }.to)

        val pdf = File(context.cacheDir, "exports/80-company-form.pdf").also { it.parentFile!!.mkdirs() }
        val pages = CompanyFormPdf.write(context, doc, pdf)
        assertTrue(pdf.readBytes().copyOfRange(0, 5).toString(Charsets.US_ASCII) == "%PDF-")
        val (pdfPages, page1) = renderPdf(pdf)
        assertEquals(pages, pdfPages)
        val xlsx = CompanyFormXlsx.bytes(doc)
        val sheet = xlsxEntries(xlsx).getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("rightToLeft=\"1\""))
        assertEquals(CompanyColumn.SUMMED.size, Regex("<f>SUM\\(").findAll(sheet).count())
        assertTrue(sheet.contains("۱۰۰۰۹۶۹۱۳۲")) // printed with Persian digits, as on the paper form
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "80-company-form.pdf", "application/pdf", pdf.readBytes())
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "80-company-form.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx)
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "80-company-pdf-page.png", "image/png", png(page1))

        render { CompanyFormSheet(repository, 1405, 5, onDismiss = {}, onOpenProfile = {}) }
        waitForTag("company-form-range")
        compose.onNodeWithTag("company-form-range", useUnmergedTree = true).assertTextContains("۱۴۰۵/۰۵/۰۱ تا ۱۴۰۵/۰۵/۳۱", substring = true)
        compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("پیش‌نمایش فرم شرکت").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("company-form-range").performScrollTo()
        shot("80-company-form", "company-form-sheet")
        // Picking Shahrivar rebuilds the month (its only service, 99 km).
        compose.onNodeWithTag("company-form-month-6").performScrollTo().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithText("۱۴۰۵/۰۶/۳۱", substring = true).fetchSemanticsNodes().isNotEmpty() }

        val evidence = JSONObject().put("environment", "Synthetic services on the CI emulator; real Compose, Room, PdfDocument, PdfRenderer")
            .put("rows", doc.rows.size).put("km", doc.total(CompanyColumn.KM)).put("hours", doc.total(CompanyColumn.HOURS))
            .put("pdfPages", pdfPages).put("pdfBytes", pdf.length()).put("xlsxBytes", xlsx.size)
            .put("net", doc.payroll!!.net).put("passed", true)
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "80-company-form.json", "application/json", evidence.toString().toByteArray())
    }

    private fun syntheticPhoto(file: File, label: String) {
        val bmp = Bitmap.createBitmap(900, 1270, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(Color.rgb(246, 244, 238))
        val p = Paint().apply { color = Color.BLACK; strokeWidth = 2f; textSize = 30f; isAntiAlias = true }
        c.drawText(label, 60f, 80f, p)
        for (r in 0..12) c.drawLine(60f, 140f + r * 60f, 840f, 140f + r * 60f, p)
        for (k in 0..6) c.drawLine(60f + k * 130f, 140f, 60f + k * 130f, 860f, p)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
    }

    private fun sampleRead(): ReportRead {
        val headers = listOf("ردیف", "تاریخ", "مبداء", "مقصد", "کیلومتر", "ساعات در اختیار", "سری")
        val fields = listOf(ReportField.OTHER, ReportField.DATE, ReportField.ORIGIN, ReportField.DESTINATION, ReportField.KM, ReportField.HOURS, ReportField.OTHER)
        val rows = listOf(
            listOf("1", "1405/05/01", "پایگاه", "فرودگاه", "120", "4", "17"),
            listOf("2", "1405/05/03", "نجف آباد", "اصفهان", "65", "3", ""),
        ).mapIndexed { r, v -> ReportRowRead(r + 1, v.mapIndexed { i, s ->
            ReportCell(fields[i], headers[i], s, s, if (r == 1 && i == 4) 0.42f else 0.95f, true, CellBox(i / 7f, 0.11f + r * 0.05f, (i + 1) / 7f, 0.16f + r * 0.05f),
                needsReview = r == 1 && i == 4) }, CellBox(0f, 0.11f + r * 0.05f, 1f, 0.16f + r * 0.05f)) }
        return ReportRead(headers, fields, rows, ruled = true, elapsedMs = 38_000)
    }

    @Test fun scanArchiveKeepsOriginalsAndReopensWithoutReadingAgain() {
        val work = File(context.cacheDir, "r8").apply { deleteRecursively(); mkdirs() }
        val original = File(work, "original.jpg").also { syntheticPhoto(it, "SYNTHETIC ORIGINAL PHOTO") }
        val prepared = File(work, "prepared.jpg").also { syntheticPhoto(it, "PREPARED PAGE") }
        val originalSha = ScanArchive.sha256(original)
        val read = sampleRead()
        val rec = repository.scanArchive.create(ScanRecord("scan-r8test0001", System.currentTimeMillis(), "1405/06/17", "13:53",
            source = "اسکنر برنامه", mode = "HYBRID", modelCalls = 9, modelLoaded = true, gridRows = 13, gridColumns = 7).withRead(read),
            read, mapOf(ScanFile.Role.ORIGINAL to original, ScanFile.Role.PREPARED to prepared))
        work.deleteRecursively() // the scanner's cache copies are gone, the archive must not depend on them
        // A fresh instance on the same folder = what the app sees after a restart.
        val afterRestart = ScanArchive(File(context.filesDir, "scan-archive"))
        assertEquals(listOf(rec.id), afterRestart.list().map { it.id })
        assertEquals(originalSha, ScanArchive.sha256(afterRestart.file(rec.id, ScanFile.Role.ORIGINAL)!!))
        assertEquals(read, afterRestart.read(rec.id))

        // The generated form of the scan exports as a PDF.
        val doc = CompanyFormBuilder.fromScan(read.headers, ReportReadCodec.table(read), CompanyReportSource.profile(repository.currentSettings), rec.date, "اسکن")
        val pdf = File(context.cacheDir, "exports/80-scan-form.pdf").also { it.parentFile!!.mkdirs() }
        CompanyFormPdf.write(context, doc, pdf)
        assertEquals(1, renderPdf(pdf).first)

        // List → detail → «باز کردن در گزارش‌خوان».
        var opened: String? = null
        render { ScanArchiveScreen(repository.scanArchive, onClose = {}, onOpenInReader = { opened = it }) }
        waitForTag("scan-item-${rec.id}")
        shot("80-scan-archive")
        compose.onNodeWithTag("scan-item-${rec.id}").performClick()
        waitForTag("scan-open-reader")
        compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("فرم ساخته‌شده").fetchSemanticsNodes().isNotEmpty() }
        shot("80-scan-detail")
        compose.onNodeWithTag("scan-data-table").performScrollTo()
        shot("80-scan-data")
        compose.onNodeWithTag("scan-open-reader").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(rec.id, opened) }

        // The reader takes the archived page back: same table, prepared page, no model call.
        val vm = VisionReportViewModel(context.applicationContext as Application)
        viewModels.put("r8-reader", vm)
        var ok: Boolean? = null
        compose.runOnIdle { vm.openArchived(rec.id) { ok = it } }
        compose.waitUntil(20_000) { ok != null }
        assertEquals(true, ok)
        assertEquals(read, vm.result)
        assertNotNull(vm.pageBitmap)
        assertEquals(rec.id, vm.archiveId)
        render { VisionReportScreen(vm) }
        waitForTag("vision-summary")
        shot("80-scan-reopened")

        // Backup → wipe → restore brings the scan back byte for byte.
        val backup = runBlocking { repository.exportBackupJson() }
        assertTrue(backup.contains("\"scanArchive\"")); assertTrue(backup.contains("\"companyPayroll\""))
        repository.scanArchive.clear(); repository.payrollStore.replaceAll(emptyList())
        assertTrue(runBlocking { repository.restoreBackup(backup) }.isSuccess)
        assertEquals(originalSha, ScanArchive.sha256(repository.scanArchive.file(rec.id, ScanFile.Role.ORIGINAL)!!))
        assertEquals(984_119_162L, repository.payrollStore.load("1405/05").net)

        val evidence = JSONObject().put("environment", "Synthetic photo on the CI emulator; real archive files, Compose, backup JSON")
            .put("scans", afterRestart.list().size).put("originalSha256", originalSha).put("reopenedRows", vm.result!!.rows.size)
            .put("backupRestored", true).put("passed", true)
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "80-scan-archive.json", "application/json", evidence.toString().toByteArray())
    }

    @Test fun profilePageKeepsTheCompanyHeaderFieldsAndAvatar() {
        render { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { ProfilePage(repository, repository.settings.collectAsState(repository.currentSettings).value) } }
        waitForTag("profile-page")
        compose.onNodeWithTag("profile-company-status").assertExists()
        shot("80-profile")
        compose.onNodeWithTag("profile-avatar").performClick()
        waitForTag("profile-avatar-9")
        compose.onNodeWithTag("profile-avatar-9").performClick()
        compose.onNodeWithTag("profile-driver-code").performScrollTo().performTextReplacement("246")
        compose.onNodeWithTag("profile-save").performScrollTo().performClick()
        compose.waitUntil(10_000) { repository.currentSettings.driverCode == "246" }
        assertEquals(9, repository.currentSettings.avatarId)
        assertEquals("246", CompanyReportSource.profile(repository.currentSettings).driverCode)
        val backup = JSONObject(SettingsStore.get(context).toBackupJson())
        assertEquals("246", backup.getString("driverCode")); assertEquals(9, backup.getInt("avatarId"))
    }
}
