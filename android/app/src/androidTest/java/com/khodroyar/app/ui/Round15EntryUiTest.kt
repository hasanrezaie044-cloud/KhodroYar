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
import androidx.work.WorkManager
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.db.AppDatabase
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.data.repo.QuickEntries
import com.khodroyar.app.ui.components.LocalLanguage
import com.khodroyar.app.ui.components.PersistedUiState
import com.khodroyar.app.ui.screens.ServiceEntryScreen
import com.khodroyar.app.ui.screens.ServicesScreen
import com.khodroyar.app.ui.screens.entry.LiveServices
import com.khodroyar.app.ui.theme.AppPalette
import com.khodroyar.app.ui.theme.CarManagerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * 6.7.0 round 15 (synthetic data in a disposable emulator only): «روش ثبت» on the service page — the wizard stays the
 * default, the choice is remembered, editing keeps the wizard, and the new methods save real services.
 */
class Round15EntryUiTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val db get() = AppDatabase.get(context)
    private lateinit var repository: AppRepository
    private val today = Jalali.todayString()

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

    private fun services(): List<ServiceEntity> = runBlocking { withContext(Dispatchers.IO) { db.services().allOnce() } }

    private fun waitForServices(n: Int): List<ServiceEntity> {
        compose.waitUntil(15_000) { services().size == n }
        return services()
    }

    private fun mode(wire: String) = repository.updateSettings { it.copy(serviceEntryMode = wire) }

    private fun click(tag: String) {
        waitForTag(tag)
        // The save bar and the method chip sit outside the scrolling column.
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        compose.onNodeWithTag(tag).performClick()
    }

    private fun type(tag: String, text: String) {
        waitForTag(tag)
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        compose.onNodeWithTag(tag).performTextInput(text)
    }

    @Test fun wizardIsTheDefaultAndTheChosenMethodIsRemembered() {
        render { ServicesScreen(repository) }
        waitForTag("wizard-title")
        click("entry-mode")
        waitForTag("entry-mode-sheet")
        // All nine methods are offered: the two existing ones and the seven new ones.
        listOf("wizard", "onepage", "compact", "templates", "live", "keypad", "sentence", "multiday", "text").forEach { waitForTag("entry-mode-$it") }
        click("entry-mode-compact")
        waitForTag("entry-hours")
        compose.waitUntil(5_000) { repository.settingsNow.serviceEntryMode == "compact" }
        compose.onAllNodesWithTag("wizard-title").assertCountEquals(0)
    }

    @Test fun editingAlwaysUsesTheWizard() {
        mode("compact")
        val svc = ServiceEntity("edit-1", today, "night", "soren", 50.0, 2.0, 2.0, "", "", "مبارکه", "اصفهان", "", "", 0,
            0.0, 0.0, 0.0, 1_000L, "2026-01-01T00:00:00Z")
        runBlocking { db.services().insert(svc) }
        render { ServiceEntryScreen(repository, today, editing = svc, onDone = {}, onClose = {}) }
        waitForTag("wizard-title")
        compose.onAllNodesWithTag("entry-mode").assertCountEquals(0)
    }

    @Test fun compactFormSavesAndResetsWithManualDuration() {
        mode("compact")
        render { ServicesScreen(repository) }
        type("entry-hours", "3")
        type("entry-km", "40")
        click("entry-save")
        val saved = waitForServices(1).single()
        assertEquals(today, saved.date)
        assertEquals(3.0, saved.hours, 0.0)
        assertEquals(40.0, saved.km, 0.0)
        assertTrue(saved.income > 0)
    }

    @Test fun keypadStepsSaveAService() {
        mode("keypad")
        render { ServicesScreen(repository) }
        click("entry-keypad-next")                 // date and type
        listOf("7", "3", "0").forEach { click("key-$it") }
        click("entry-keypad-next")                 // start 07:30
        click("entry-keypad-next")                 // end skipped
        click("key-8"); click("entry-keypad-next") // 8 hours
        click("key-9"); click("key-0"); click("entry-keypad-next") // 90 km
        click("entry-save")
        val saved = waitForServices(1).single()
        assertEquals("07:30", saved.startTime)
        assertEquals("", saved.endTime)
        assertEquals(8.0, saved.hours, 0.0)
        assertEquals(90.0, saved.km, 0.0)
    }

    @Test fun pastedTextIsReviewedThenSaved() {
        mode("text")
        render { ServicesScreen(repository) }
        type("entry-text-input", "درخواست 4587 از 07:30 تا 16:15 مبدأ: مبارکه\nمقصد: اصفهان\n85 کیلومتر کارکرد 8")
        click("entry-text-parse")
        waitForTag("entry-hours")
        click("entry-save")
        val saved = waitForServices(1).single()
        assertEquals("مبارکه", saved.origin)
        assertEquals("اصفهان", saved.destination)
        assertEquals(85.0, saved.km, 0.0)
        assertEquals(8.0, saved.hours, 0.0)
        assertEquals("4587", saved.requestNumber)
        assertEquals("07:30", saved.startTime)
    }

    @Test fun severalCalendarDaysSaveOneServiceEach() {
        mode("multiday")
        val t = Jalali.parse(today)!!
        val other = Jalali.format(t.year, t.month, if (t.day > 1) t.day - 1 else t.day + 1)
        render { ServicesScreen(repository) }
        waitForTag("entry-multiday-grid")
        compose.onNodeWithContentDescription("$other،", substring = true).performClick()
        type("entry-hours", "2")
        click("entry-save")
        val saved = waitForServices(2)
        assertEquals(setOf(today, other), saved.map { it.date }.toSet())
        assertTrue(saved.all { it.hours == 2.0 })
    }

    @Test fun templateFromTheLastServiceSavesANewOne() {
        mode("templates")
        runBlocking { db.services().insert(ServiceEntity("last-1", Jalali.addDays(today, -1), "night", "soren", 70.0, 4.0, 4.0, "",
            "", "مبارکه", "اصفهان", "", "", 0, 0.0, 0.0, 0.0, 1_000L, "2026-01-01T00:00:00Z")) }
        render { ServicesScreen(repository) }
        click("entry-template-last")
        click("entry-save")
        val fresh = waitForServices(2).single { it.id != "last-1" }
        assertEquals(today, fresh.date)
        assertEquals("مبارکه", fresh.origin)
        assertEquals(70.0, fresh.km, 0.0)
    }

    @Test fun liveStartAndEndKeepsDurationManual() {
        mode("live")
        render { ServicesScreen(repository) }
        click("entry-live-start")
        waitForTag("entry-live-end")
        assertTrue(LiveServices.get(context) != null)
        click("entry-live-end")
        waitForTag("entry-hours")
        type("entry-hours", "5")
        click("entry-save")
        val saved = waitForServices(1).single()
        assertTrue(saved.startTime.isNotBlank() && saved.endTime.isNotBlank())
        assertEquals(5.0, saved.hours, 0.0)
        compose.waitUntil(5_000) { LiveServices.get(context) == null }
        assertNull(LiveServices.get(context))
    }
}
