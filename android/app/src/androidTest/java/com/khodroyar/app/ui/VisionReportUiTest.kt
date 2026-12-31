package com.khodroyar.app.ui

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.platform.app.InstrumentationRegistry
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.ui.components.LocalLanguage
import com.khodroyar.app.ui.screens.FormReview
import com.khodroyar.app.ui.screens.VisionReportScreen
import com.khodroyar.app.ui.theme.AppPalette
import com.khodroyar.app.ui.theme.CarManagerTheme
import com.khodroyar.app.vision.ReportCell
import com.khodroyar.app.vision.ReportField
import com.khodroyar.app.vision.ReportRead
import com.khodroyar.app.vision.ReportRowRead
import com.khodroyar.app.vision.VisionModelStore
import com.khodroyar.app.vision.VisionNative
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Big round PART B on the CI emulator (x86_64): the offline report reader opens without the model, explains
 * that this device cannot run it, never downloads or loads anything by itself, and leaves the app usable.
 * This is NOT a model/accuracy test — the runtime only exists for arm64 phones.
 */
class VisionReportUiTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun readerOpensSafelyWithoutModelOrSupportedCpu() {
        val store = VisionModelStore(context)
        val before = store.sizeOnDisk()
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalLanguage provides "fa") {
                CarManagerTheme(darkTheme = false, palette = AppPalette.ORBIT) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box(Modifier.fillMaxSize()) { VisionReportScreen() } }
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("vision-model-card").fetchSemanticsNodes().isNotEmpty() }
        val abi = Build.SUPPORTED_ABIS.firstOrNull()
        if (abi != "arm64-v8a") {
            assertTrue(VisionNative.support() is VisionNative.Support.Unsupported)
            compose.onNodeWithTag("vision-model-unsupported", useUnmergedTree = true).assertExists()
            compose.onAllNodesWithTag("vision-model-download").assertCountEquals(0)
        }
        // 7.3.0 (board 02): «خواندن» sits in a fixed bar under the list and says why it is off.
        compose.onNodeWithTag("vision-read").assertIsNotEnabled()
        compose.onNodeWithTag("vision-read-why", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("vision-steps").assertExists()
        compose.onNodeWithTag("vision-report-screen").performScrollToNode(hasTestTag("vision-pick-gallery"))
        compose.onNodeWithTag("vision-pick-gallery").assertIsEnabled()
        compose.onNodeWithTag("vision-pick-camera").assertIsEnabled()
        // 7.0.4: the hybrid read is the default; the 7.0.3 column and 7.0.2 band reads stay selectable for comparison.
        compose.onNodeWithTag("vision-report-screen").performScrollToNode(hasTestTag("vision-mode-hybrid"))
        compose.onNodeWithTag("vision-mode-hybrid").assertIsSelected()
        compose.onNodeWithTag("vision-mode-columns").assertIsNotSelected()
        compose.onNodeWithTag("vision-mode-bands").assertIsNotSelected()
        // No diagnostic panel before any read (nothing recorded just by opening the page).
        compose.onAllNodesWithTag("vision-diagnostics").assertCountEquals(0)
        compose.onNodeWithTag("vision-report-screen").performScrollToNode(hasTestTag("vision-privacy"))
        compose.onNodeWithTag("vision-privacy").assertExists()
        // Nothing was downloaded, written or loaded just by opening the page.
        assertEquals(before, store.sizeOnDisk())
        assertFalse(store.allReady())
        assertEquals("vision_model", NetService.VISION_MODEL.id)
    }

    /**
     * 7.3.0 board 06: the review is the paper form itself — same columns, the read values in their cells, an unread
     * cell shows «؟» (a blank is never 0), and tapping any cell opens its edit sheet; «ذخیره» hands the new text back.
     */
    @Test fun formReviewIsTheSheetAndEveryCellIsEditable() {
        fun row(i: Int, km: String, readable: Boolean) = ReportRowRead(i, listOf(
            ReportCell(ReportField.ROW, "ردیف", "$i", "$i", 0.99f, true, null, false),
            ReportCell(ReportField.DATE, "تاریخ", "1405/02/0$i", "1405/02/0$i", 0.99f, true, null, false),
            ReportCell(ReportField.ORIGIN, "مبداء", "فرودگاه", "فرودگاه", 0.95f, true, null, false),
            ReportCell(ReportField.KM, "کیلومتر", km, km, if (readable) 0.99f else 0.2f, readable, null, !readable),
        ), null)
        val read = ReportRead(listOf("ردیف", "تاریخ", "مبداء", "کیلومتر"),
            listOf(ReportField.ROW, ReportField.DATE, ReportField.ORIGIN, ReportField.KM), listOf(row(1, "120", true), row(2, "", false)), ruled = true)
        val edits = mutableListOf<Triple<Int, Int, String>>()
        val accepted = mutableListOf<Pair<Int, Int>>()
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalLanguage provides "fa") {
                CarManagerTheme(darkTheme = false, palette = AppPalette.ORBIT) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        FormReview(read, null, problemsOnly = false, start = false,
                            onEdit = { r, c, t -> edits += Triple(r, c, t) }, onAccept = { r, c -> accepted += r to c },
                            onConfirmRow = {}, onInsertBelow = {}, onDeleteRow = {}, onUndo = {}, onConfirmPage = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("vision-form-review").assertExists()
        compose.onNodeWithTag("vision-form-headers").assertExists()
        compose.onNodeWithTag("vision-cell-1-3").assert(hasText("120"))
        compose.onNodeWithTag("vision-cell-2-3").assert(hasText("؟"))
        // A correct cell opens too; «ذخیره» without a change accepts it as read.
        compose.onNodeWithTag("vision-cell-1-2").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("vision-cell-sheet").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("vision-cell-save").performClick()
        compose.runOnIdle { assertEquals(listOf(1 to 2), accepted) }
        // «ذخیره و خانهٔ بعدی» moved straight on to the cell that needs attention: the unread kilometre. Type it and save.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("vision-cell-edit").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("کیلومتر · ردیف 2").assertExists()
        compose.onNodeWithTag("vision-cell-edit").performTextReplacement("130")
        compose.onNodeWithTag("vision-cell-save").performClick()
        compose.runOnIdle { assertEquals(listOf(Triple(2, 3, "130")), edits) }
    }
}
