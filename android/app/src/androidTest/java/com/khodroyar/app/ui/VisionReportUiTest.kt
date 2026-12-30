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
import com.khodroyar.app.ui.screens.VisionReportScreen
import com.khodroyar.app.ui.theme.AppPalette
import com.khodroyar.app.ui.theme.CarManagerTheme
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
        compose.onNodeWithTag("vision-read").assertIsNotEnabled()
        compose.onNodeWithTag("vision-pick-gallery").assertIsEnabled()
        // 7.0.4: the hybrid read is the default; the 7.0.3 column and 7.0.2 band reads stay selectable for comparison.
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
}
