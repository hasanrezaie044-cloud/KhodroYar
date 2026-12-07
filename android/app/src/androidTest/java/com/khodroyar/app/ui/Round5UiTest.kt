package com.khodroyar.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.db.*
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.data.repo.QuickEntries
import com.khodroyar.app.ui.components.LocalLanguage
import com.khodroyar.app.ui.components.LocalToolHeader
import com.khodroyar.app.ui.components.PersistedUiState
import com.khodroyar.app.ui.components.ToolHeaderState
import com.khodroyar.app.ui.screens.*
import com.khodroyar.app.ui.theme.AppPalette
import com.khodroyar.app.ui.theme.CarManagerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * 6.0.0 round 5 (boards B-05 … B-11): each redesigned tool screen renders with synthetic data in the
 * light «نیلی کاغذی» and dark «شب نفتی» themes, its key round-5 parts exist, and a screenshot is published
 * for visual review. Disposable emulator only.
 */
class Round5UiTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val db get() = AppDatabase.get(context)
    private lateinit var repository: AppRepository
    private val today = Jalali.todayString()
    private val header = ToolHeaderState()
    private var darkMode by mutableStateOf(false)

    @Before fun seed() {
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
        val lastMonth = Jalali.addMonths(today, -1)
        val twoMonths = Jalali.addMonths(today, -2)
        runBlocking {
            withContext(Dispatchers.IO) { db.clearAllTables() }
            // clearAllTables also empties traffic_routes (DB v10); a fresh install has the six built-in routes.
            db.trafficRoutes().insertMissing(com.khodroyar.app.traffic.TrafficRoutes.defaults())
            listOf(today to 120.0, Jalali.addDays(today, -1) to 95.0, lastMonth to 140.0, twoMonths to 110.0).forEachIndexed { i, (date, km) ->
                db.services().insert(ServiceEntity("r5-s$i", date, "night", "soren", km, 2.0, 2.0, "08:00", "10:00", "مبارکه", "اصفهان",
                    "", "", 1, 0.0, 0.0, 0.0, 2_400_000L + i * 300_000L, "2026-01-01T00:00:00Z"))
            }
            db.fuels().insert(FuelEntity("r5-f1", today, "gov", 38.0, 570_000.0, "soren", "t3", 0.0, "جایگاه سپاهان"))
            db.fuels().insert(FuelEntity("r5-f2", Jalali.addDays(today, -1), "semi", 30.0, 450_000.0, "soren", "t2"))
            db.fuels().insert(FuelEntity("r5-f3", lastMonth, "gov", 40.0, 600_000.0, "soren", "t1"))
            db.fuels().insert(FuelEntity("r5-f4", twoMonths, "gov", 36.0, 540_000.0, "soren", "t0"))
            db.loans().insert(LoanEntity("r5-loan-a", "وام ازدواج", 300_000_000.0, 4.0, Jalali.addMonths(today, -3), 36, "[]", "2026-01-01T00:00:00Z"))
            db.loans().insert(LoanEntity("r5-loan-b", "مهربانی", 30_000_000.0, 18.0, Jalali.addMonths(today, -1), 12, "[]", "2026-01-01T00:00:00Z"))
            listOf(
                Triple("home", "یخچال‌فریزر", 28_500_000.0), Triple("food", "خرید هفتگی", 1_240_000.0),
                Triple("clothing", "کاپشن زمستانی", 1_000_000.0), Triple("health", "دارو", 420_000.0),
            ).forEachIndexed { i, (cat, title, amount) ->
                db.personalExpenses().insert(PersonalExpenseEntity("r5-p$i", Jalali.addDays(today, -i), cat, title, amount, "2026-01-0${i + 1}T00:00:00Z"))
            }
            db.personalExpenses().insert(PersonalExpenseEntity("r5-p-old", lastMonth, "food", "خرید ماه قبل", 900_000.0, "2026-01-01T00:00:00Z"))
            db.insurance().insert(InsuranceEntity(id = "r5-ins-body", type = "بیمهٔ بدنه", expiryDate = Jalali.addDays(today, 21),
                cost = 18_000_000.0, company = "بیمه آزمایشی", policyNumber = "BD-1405", reminder = true, timestamp = "t"))
            db.insurance().insert(InsuranceEntity(id = "r5-ins-third", type = "بیمهٔ شخص ثالث", expiryDate = Jalali.addDays(today, 220),
                cost = 9_500_000.0, company = "پاسارگاد", policyNumber = "TP-1405", reminder = true, timestamp = "t"))
        }
    }

    private fun render(content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f),
                LocalLayoutDirection provides LayoutDirection.Rtl, LocalLanguage provides "fa", LocalToolHeader provides header) {
                CarManagerTheme(darkTheme = darkMode, palette = AppPalette.INDIGO_PAPER) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxSize()) {
                            // Stand-in for the shell's sub-page header: the screen's own subtitle and actions.
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(header.subtitle, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
                                header.actions?.invoke(this)
                            }
                            Box(Modifier.weight(1f)) { content() }
                        }
                    }
                }
            }
        }
    }

    private fun waitForTag(tag: String) =
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val bitmap = compose.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap()
        val bytes = ByteArrayOutputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)); out.toByteArray() }
        bitmap.recycle()
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "$name.png", "image/png", bytes)
    }

    private fun both(name: String, content: @Composable () -> Unit, check: () -> Unit) {
        darkMode = false
        render(content)
        check()
        shot("r5-$name-light")
        compose.runOnIdle { darkMode = true }
        compose.waitForIdle()
        check()
        shot("r5-$name-dark")
    }

    @Test fun fuelB05() = both("fuel", { FuelScreen(repository) }) {
        waitForTag("fuel-consumption")
        waitForTag("fuel-trend")
        waitForTag("fuel-add")
        compose.waitUntil(15_000) { header.subtitle.contains("سوخت‌گیری") }
        waitForTag("fuel-recent-r5-f1")
    }

    @Test fun financeOverviewB06() = both("finance", { FinanceScreen(repository) }) {
        waitForTag("finance-balance")
        waitForTag("finance-expense-split")
        compose.onNodeWithText("تراز این ماه").assertIsDisplayed()
    }

    @Test fun loansB07() = both("loans", { FinanceScreen(repository) }) {
        compose.onNode(hasContentDescription("وام و اقساط") and isSelectable()).performClick()
        waitForTag("loans-hero")
        waitForTag("loan-row-r5-loan-a")
        waitForTag("loan-add")
    }

    @Test fun purchasesB08() = both("purchases", { FinanceScreen(repository) }) {
        compose.onNode(hasContentDescription("خرید شخصی") and isSelectable()).performClick()
        waitForTag("purchases-donut")
        waitForTag("purchase-latest-r5-p0")
        waitForTag("purchase-add")
    }

    @Test fun insuranceB09() = both("insurance", { InsuranceScreen(repository) }) {
        waitForTag("insurance-booklet-r5-ins-body")
        waitForTag("insurance-booklet-r5-ins-third")
        waitForTag("insurance-renew-r5-ins-body")
        compose.onNodeWithTag("insurance-booklets").performScrollToNode(hasTestTag("insurance-timeline"))
        compose.onNodeWithTag("insurance-booklets").performScrollToIndex(0)
    }

    @Test fun ratesB10() = both("rates", { RatesScreen(repository) }) {
        waitForTag("rates-year-${Jalali.currentYear()}")
        waitForTag("rates-history")
        compose.onNodeWithTag("rates-list").performScrollToNode(hasTestTag("rates-preview"))
        compose.onNodeWithTag("rates-list").performScrollToIndex(0)
    }

    @Test fun trafficB11() = both("traffic", { TrafficAssistantScreen(repository) }) {
        waitForTag("traffic-connection")
        waitForTag("traffic-route-shiraz")
        waitForTag("traffic-new-route")
        compose.onAllNodesWithTag("traffic-last-updated").assertCountEquals(0)
    }

    /** 6.4.0: «مسیر جدید» really adds a route (it was a «به‌زودی» toast). */
    @Test fun trafficNewRouteIsSavedAndListed() {
        darkMode = false
        render { TrafficAssistantScreen(repository) }
        waitForTag("traffic-route-shiraz")
        compose.onNodeWithTag("traffic-new-route").performClick()
        waitForTag("traffic-new-route-dialog")
        compose.onNodeWithTag("traffic-new-save").assertIsNotEnabled()
        compose.onNodeWithTag("traffic-new-name").performTextInput("مسیر آزمایشی")
        compose.onNodeWithTag("traffic-new-origin").performTextInput("۳۲٫۶۵۳۹، ۵۱٫۶۶۶")
        compose.onNodeWithTag("traffic-new-destination").performTextInput("https://www.openstreetmap.org/#map=16/32.6150/51.5750")
        compose.onNodeWithTag("traffic-new-save").assertIsEnabled().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("traffic-new-route-dialog").fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("مسیر آزمایشی").fetchSemanticsNodes().isNotEmpty() }
        shot("r6-traffic-new-route")
        val added = runBlocking { repository.trafficRoutesOnce() }.single { it.title == "مسیر آزمایشی" }
        assertEquals(32.6539, added.originLat, 1e-9)
        assertEquals(51.575, added.destLng, 1e-9)
        assertTrue(runBlocking { repository.deleteTrafficRoute(added.id) })
    }
}
