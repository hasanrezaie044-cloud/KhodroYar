package com.khodroyar.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.khodroyar.app.ui.screens.WorkReportScreen
import com.khodroyar.app.ui.theme.CarManagerTheme
import com.khodroyar.app.workreport.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Synthetic photo + no network. Proves the optional scanner's Android wiring (decode → crop
 * dialog → warp → review → accept → upload bytes → revert), NOT OCR accuracy.
 */
@RunWith(AndroidJUnit4::class)
class DocumentScannerIntegrationTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val viewModels = ViewModelStore()

    @Before fun resetDisposableEmulatorOnly() {
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        ReportDocuments(context).directory.deleteRecursively()
        context.getSharedPreferences("khodroyar_work_report", 0).edit().remove("document_scanner_enabled").commit()
    }
    @After fun clear() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { viewModels.clear() }
        context.getSharedPreferences("khodroyar_work_report", 0).edit().remove("document_scanner_enabled").commit()
    }

    /** A ruled white sheet, slightly tilted, on a dark desk. */
    private fun photo(): File {
        val bmp = Bitmap.createBitmap(1500, 2000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(40, 38, 36))
        val sheet = Path().apply { moveTo(260f, 200f); lineTo(1260f, 240f); lineTo(1300f, 1660f); lineTo(210f, 1620f); close() }
        canvas.drawPath(sheet, Paint().apply { color = Color.rgb(222, 220, 214); isAntiAlias = true })
        val ink = Paint().apply { color = Color.rgb(50, 50, 60); strokeWidth = 3f; textSize = 40f }
        for (i in 0 until 30) canvas.drawLine(320f, 330f + i * 42f, 1200f, 360f + i * 42f, ink)
        canvas.drawText("1405/07/01  439  80", 360f, 310f, ink)
        val file = File(context.cacheDir, "exports/scanner-synthetic.jpg").also { it.parentFile!!.mkdirs() }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
        return file
    }

    private fun screen(vm: WorkReportViewModel) = compose.setContent {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            CarManagerTheme { Surface(Modifier.fillMaxSize()) { WorkReportScreen(vm) } }
        }
    }

    @Test fun scannerIsOffByDefaultAndImportStaysThe681Flow() {
        val vm = WorkReportViewModel(context.applicationContext as Application)
        viewModels.put("off", vm)
        screen(vm)
        compose.waitUntil(30000) { !vm.busy }
        assertFalse(vm.scannerEnabled)
        compose.onNodeWithTag("report-scanner-toggle").assertIsOff()
        compose.onNodeWithTag("report-camera").assertDoesNotExist()
        val file = photo()
        compose.runOnIdle { vm.importDocuments(listOf(FileProvider.getUriForFile(context, "com.khodroyar.app.fileprovider", file))) }
        compose.waitUntil(30000) { !vm.busy && vm.pages.size == 1 }
        compose.waitForIdle()
        assertNull("No scanner without opt-in", vm.scan)
        compose.onNodeWithTag("report-scanner").assertDoesNotExist()
        // The imported page is kept byte for byte (7.2.0: nothing is uploaded any more).
        assertArrayEquals("the original photo bytes are kept", file.readBytes(), File(vm.documents.directory, vm.pages.single().file).readBytes())
    }

    @Test fun optInCropConfirmAcceptSavesTheScanAndTheOriginalCanBeRestored() {
        val vm = WorkReportViewModel(context.applicationContext as Application)
        viewModels.put("on", vm)
        screen(vm)
        compose.waitUntil(30000) { !vm.busy }
        compose.onNodeWithTag("report-scanner-toggle").performClick()
        compose.waitUntil(5000) { vm.scannerEnabled }
        compose.onNodeWithTag("report-camera").assertExists()
        val file = photo()
        compose.runOnIdle { vm.importDocuments(listOf(FileProvider.getUriForFile(context, "com.khodroyar.app.fileprovider", file))) }
        compose.waitUntil(60000) { vm.scan?.stage == ReportScanState.Stage.CROP }
        val original = vm.pages.single()
        val state = vm.scan!!
        assertTrue("sheet found: ${state.message}", state.detection!!.found)
        assertNotNull(state.preview)
        compose.onNodeWithTag("report-scan-crop").assertExists()
        compose.onNodeWithTag("report-scan-crop-confirm").performClick()
        compose.waitUntil(60000) { vm.scan?.stage == ReportScanState.Stage.REVIEW }
        val review = vm.scan!!
        assertTrue("portrait page ${review.outputWidth}x${review.outputHeight}", review.outputHeight > review.outputWidth)
        assertTrue("full resolution kept", review.outputHeight >= 1300)
        compose.onNodeWithTag("report-scan-output-gentle").performClick()
        compose.waitUntil(60000) { vm.scan?.stage == ReportScanState.Stage.REVIEW }
        compose.onNodeWithTag("report-scan-accept").performClick()
        compose.waitUntil(60000) { vm.scan == null && vm.pages.singleOrNull()?.id != original.id }
        val scanned = vm.pages.single()
        assertTrue(scanned.name.startsWith("اسکن"))
        assertTrue(vm.isScanned(scanned))
        assertTrue("original file is kept", File(vm.documents.directory, original.file).isFile)
        // The saved scan is a full-resolution JPEG page.
        val scanBytes = File(vm.documents.directory, scanned.file).readBytes()
        assertTrue("JPEG bytes", scanBytes.size > 3 && scanBytes[0] == 0xFF.toByte() && scanBytes[1] == 0xD8.toByte())
        val decoded = BitmapFactory.decodeByteArray(scanBytes, 0, scanBytes.size)
        assertEquals(review.outputWidth, decoded.width)
        assertEquals(review.outputHeight, decoded.height)
        decoded.recycle()
        compose.runOnIdle { vm.revertScan(scanned.id) }
        compose.waitUntil(10000) { vm.pages.singleOrNull()?.file == original.file }
        assertFalse(vm.isScanned(vm.pages.single()))
        assertArrayEquals(file.readBytes(), File(vm.documents.directory, vm.pages.single().file).readBytes())
    }

    @Test fun skippingKeepsThePageExactlyAsImported() {
        val vm = WorkReportViewModel(context.applicationContext as Application)
        viewModels.put("skip", vm)
        screen(vm)
        compose.waitUntil(30000) { !vm.busy }
        compose.runOnIdle { vm.updateScannerEnabled(true) }
        val file = photo()
        compose.runOnIdle { vm.importDocuments(listOf(FileProvider.getUriForFile(context, "com.khodroyar.app.fileprovider", file))) }
        compose.waitUntil(60000) { vm.scan?.stage == ReportScanState.Stage.CROP }
        val original = vm.pages.single()
        compose.onNodeWithTag("report-scan-skip").performClick()
        compose.waitUntil(10000) { vm.scan == null }
        assertEquals(original, vm.pages.single())
        assertFalse(vm.isScanned(original))
    }
    /** 7.2.0 (FastOCR removed): a one-off scan of exactly one page, then offline text for that scanned page. */
    @Test fun oneOffPageScanKeepsAutomaticScanningOffAndTheScannedPageAcceptsOfflineText() {
        val vm = WorkReportViewModel(context.applicationContext as Application)
        viewModels.put("one-off-scan", vm)
        screen(vm)
        compose.waitUntil(30000) { !vm.busy }
        assertFalse("automatic scanning stays off", vm.scannerEnabled)
        val file = photo()
        compose.runOnIdle { vm.importDocuments(listOf(FileProvider.getUriForFile(context, "com.khodroyar.app.fileprovider", file))) }
        compose.waitUntil(30000) { !vm.busy && vm.pages.size == 1 }
        val original = vm.pages.single()
        assertNull("import alone never opens the scanner", vm.scan)
        compose.runOnIdle { vm.scanPage(original.id) }
        compose.waitUntil(60000) { vm.scan?.stage == ReportScanState.Stage.CROP }
        assertEquals(original.id, vm.scan!!.pageId)
        assertFalse("the one-off scan does not turn automatic scanning on", vm.scannerEnabled)
        compose.onNodeWithTag("report-scan-crop-confirm").performClick()
        compose.waitUntil(60000) { vm.scan?.stage == ReportScanState.Stage.REVIEW }
        compose.onNodeWithTag("report-scan-accept").performClick()
        compose.waitUntil(60000) { vm.scan == null && vm.pages.singleOrNull()?.id != original.id }
        val scanned = vm.pages.single()
        assertTrue(vm.isScanned(scanned))
        compose.runOnIdle { vm.importText(scanned.id, "7 1405/07/05 شهر الف شهر ب . .") }
        compose.waitUntil(30000) { !vm.busy && vm.rows.size == 1 }
        assertEquals(ReportTextSource.USER_TEXT, vm.recognized.single().source)
        assertTrue(ReportReadCoverage.complete(vm.pages, vm.recognized))
    }
}
