package com.khodroyar.app.ui

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.work.WorkManager
import com.khodroyar.app.data.db.AppDatabase
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.data.repo.QuickEntries
import com.khodroyar.app.ui.components.LocalLanguage
import com.khodroyar.app.ui.components.PersistedUiState
import com.khodroyar.app.ui.screens.CarManagerRoot
import com.khodroyar.app.ui.screens.entry.LiveServices
import com.khodroyar.app.ui.theme.AppPalette
import com.khodroyar.app.ui.theme.CarManagerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * 6.8.0 round 16 (synthetic data in a disposable emulator only): the Home km chip opens the odometer page,
 * «back» returns to the exact previous screen, and the history view can be pinned with a 5-second hold.
 */
class Round16UiTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val db get() = AppDatabase.get(context)
    private lateinit var repository: AppRepository

    @Before fun fixture() {
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) {
            "A disposable emulator is required: these UI fixtures replace the test app's data."
        }
        WorkManager.getInstance(context).cancelAllWork().result.get()
        QuickEntries.invalidate()
        SettingsStore.get(context).acknowledgeQuickMileageNotice()
        repository = AppRepository(context)
        repository.updateSettings { AppSettings(userFirstName = "آرمان", userLastName = "آزمایشی", remindInstallments = false,
            remindOilChange = false, remindBodyInsurance = false, remindVehicleInsurance = false, remindInspection = false,
            remindBackup = false, autoBackupEnabled = false) }
        context.getSharedPreferences("car_manager_onboarding", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(PersistedUiState.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        LiveServices.clear(context)
        runBlocking { withContext(Dispatchers.IO) { db.clearAllTables() } }
    }

    private fun render(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalLanguage provides "fa") {
                CarManagerTheme(darkTheme = false, palette = AppPalette.ORBIT) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box(Modifier.fillMaxSize()) { content() } }
                }
            }
        }
    }

    private fun waitForTag(tag: String) =
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun click(tag: String) {
        waitForTag(tag)
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        compose.onNodeWithTag(tag).performClick()
    }

    private fun back() { UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack(); compose.waitForIdle() }

    @Test fun kmChipOpensTheOdometerPageAndSavesTheCurrentKm() {
        render { CarManagerRoot(repository) }
        click("home-odometer-chip")
        waitForTag("odometer-screen")
        val field = (hasTestTag("odometer-input") or hasAnyAncestor(hasTestTag("odometer-input"))) and hasSetTextAction()
        compose.onNode(field).performTextInput("123456")
        compose.onNodeWithTag("odometer-save").performClick()
        compose.waitUntil(10_000) { repository.settingsNow.vehicleCurrentKm == 123_456.0 }
        // Saving closes the page and lands back on Home.
        waitForTag("home-odometer-chip")
        assertEquals(0, compose.onAllNodesWithTag("odometer-screen").fetchSemanticsNodes().size)
    }

    @Test fun backReturnsToTheExactPreviousScreen() {
        render { CarManagerRoot(repository) }
        click("home-odometer-chip")
        waitForTag("odometer-screen")
        click("odometer-open-maintenance")
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("odometer-screen").fetchSemanticsNodes().isEmpty() }
        // Maintenance → back → the odometer page it was opened from (not Home), then Home.
        back()
        waitForTag("odometer-screen")
        back()
        waitForTag("home-odometer-chip")
        assertEquals(0, compose.onAllNodesWithTag("odometer-screen").fetchSemanticsNodes().size)
    }

    @Test fun holdingTheCalendarViewForFiveSecondsPinsIt() {
        render { CarManagerRoot(repository) }
        compose.onNodeWithTag("nav-CALENDAR").performClick()
        waitForTag("history-view-calendar")
        compose.onNodeWithTag("history-view-calendar").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(5_500)
        compose.waitUntil(10_000) { repository.settingsNow.historyDefaultCalendar }
        waitForTag("history-view-calendar-pinned")
        compose.onNodeWithTag("history-view-calendar-pinned").performTouchInput { up() }
        assertTrue(repository.settingsNow.historyDefaultCalendar)
    }
}
