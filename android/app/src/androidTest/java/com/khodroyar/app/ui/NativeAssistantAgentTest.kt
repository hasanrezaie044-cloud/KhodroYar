package com.khodroyar.app.ui

import android.app.Activity
import android.app.Application
import android.content.ContextWrapper
import android.view.WindowManager
import android.content.Context
import android.os.Build
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.work.WorkManager
import com.khodroyar.app.ai.*
import com.khodroyar.app.ai.local.AgentEngine
import com.khodroyar.app.ai.local.LocalModelHost
import com.khodroyar.app.ai.local.QwenRuntime
import com.khodroyar.app.ai.local.QwenSession
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.IncomeCalculator
import com.khodroyar.app.core.rates.Rates
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.data.db.*
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.data.repo.*
import com.khodroyar.app.ui.screens.AiAssistantScreen
import com.khodroyar.app.ui.theme.CarManagerTheme
import com.khodroyar.app.workreport.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger


/**
 * 7.2.0: actual Room/Compose integration of the OFFLINE assistant on a disposable emulator. The Qwen model itself is
 * replaced by a scripted [QwenRuntime] (the 1.1 GB model is not part of CI), so these tests prove the app side —
 * routing, structured tool calls, approval card, Room writes and history — and NOT the real model's Persian quality.
 */
@RunWith(AndroidJUnit4::class)
class NativeAssistantAgentTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val db get() = AppDatabase.get(context)
    private val settings get() = SettingsStore.get(context)
    private lateinit var repo: AppRepository
    private var viewModelStore: ViewModelStore? = null
    @Volatile private var chatImeBottom = 0
    private val syntheticKey get() = "sk-or-v1-" + "b".repeat(64)

    @Before fun reset(): Unit = runBlocking {
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Synthetic fixture must not reset a real phone" }
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
        assertEquals("1", device.executeShellCommand("settings get secure show_ime_with_hard_keyboard").trim())
        WorkManager.getInstance(context).cancelAllWork().result.get()
        repo = AppRepository(context); repo.quickEntries.recover()
        withContext(Dispatchers.IO) { db.clearAllTables() }
        settings.update { AppSettings(vehicleCurrentKm = 1000.0, autoServicePresetSaved = false,
            remindOilChange = false, remindBackup = false, remindInstallments = false, remindInspection = false,
            remindBodyInsurance = false, remindVehicleInsurance = false) }
        context.getSharedPreferences("khodroyar_ai", Context.MODE_PRIVATE).edit().clear().commit()
        AiSettingsStore(context).save(AiSettings())
        ConversationRepository(context).clearAll()
        com.khodroyar.app.automation.AutomationStore.get(context).change { emptyList() }
        File(context.noBackupFilesDir, "ai-chat-images").deleteRecursively()
        File(context.noBackupFilesDir, "work-report").deleteRecursively()
        CompanyReportVisibility.set(context, false)
        repo.saveRatesForYear(1404, Rates(nightKm = 1000.0, hour = 2000.0, toll = 5000.0))
    }
    @After fun dispose() {
        compose.runOnIdle { viewModelStore?.clear(); viewModelStore = null }
        CompanyReportVisibility.set(context, false)
    }
    private fun call(name: String, args: String): ValidatedCall = (FunctionToolSchemas.validate(FunctionCall("native_call", name, args)) as ValidationResult.Ok).call
    private suspend fun preview(tools: AgentToolRunner, name: String, args: String): PendingAction =
        (AgentApprovalGate(tools).prepare(call(name, args)) as AgentStep.Confirm).pending
    private val explicitBulk = """{"start_date":"1404/01/01","end_date":"1404/12/29","service_type":"night","per_day":1,"days":"all","template_source":"explicit","origin":"مبارکه","destination":"اصفهان","km":60,"hours":3,"toll_count":1}"""

    @Test fun full1404PersianNativePlanShows365ExactDatesAndPricesBeforeAnyDatabaseWrite(): Unit = runBlocking {
        val tools = AppAgentTools(context, repo)
        val calendar = tools.execute(call("get_jalali_calendar", """{"year":1404}"""))
        assertTrue(calendar.ok); assertTrue(calendar.text.contains("1404/12/29")); assertTrue(calendar.text.contains("365"))
        val pending = preview(tools, "bulk_register_services", explicitBulk)
        val plan = pending.call.args["service_plan"] as ServiceBatchPlan
        assertEquals(365, plan.changes.size); assertEquals(21900.0, plan.created.sumOf { it.km }, 0.0)
        assertEquals(1095.0, plan.created.sumOf { it.hours }, 0.0); assertEquals(365, plan.created.sumOf { it.tollCount })
        val expected = IncomeCalculator.calculate(ServiceType.NIGHT, 60.0, 3.0, 1, 0.0, 0.0, 0.0, repo.ratesFor(1404))
        assertEquals(365L * expected, plan.created.sumOf { it.income })
        assertTrue(pending.summary.contains("1404/01/01")); assertTrue(pending.summary.contains("1404/12/29")); assertTrue(pending.summary.contains((365L * expected).toString()))
        assertTrue(db.services().allOnce().isEmpty()); assertEquals(1000.0, settings.current.vehicleCurrentKm, 0.0)
        assertTrue(tools.execute(pending.call).ok)
        assertEquals(365, db.services().allOnce().size); assertEquals(22900.0, settings.current.vehicleCurrentKm, 0.0)
        // New runner instance simulates retry after losing the orchestrator. Approved immutable IDs stay durable.
        assertTrue(AppAgentTools(context, AppRepository(context)).execute(pending.call).ok)
        assertEquals(365, db.services().allOnce().size); assertEquals(22900.0, settings.current.vehicleCurrentKm, 0.0)
        assertTrue(AgentApprovalGate(tools).prepare(call("bulk_register_services", explicitBulk)) is AgentStep.Reply)
    }
    @Test fun ordinaryCreatesHaveFixedAppOwnedIdsAndDoNotDuplicateAcrossExecutorInstances(): Unit = runBlocking {
        val tools = AppAgentTools(context, repo)
        for ((name, args) in listOf("add_expense" to """{"date":"1404/01/01","amount":45000,"title":"قهوه","category":"coffee"}""",
            "add_fuel" to """{"date":"1404/01/01","liters":20,"total_cost":60000}""",
            "add_repair" to """{"date":"1404/01/01","amount":500000,"description":"تعمیر آزمایشی","km":1000}""",
            "create_reminder" to """{"title":"بیمه آزمایشی","expiry_date":"1406/01/01","cost":100000}""")) {
            val pending = preview(tools, name, args)
            assertTrue(tools.execute(pending.call).ok)
            assertTrue(AppAgentTools(context, AppRepository(context)).execute(pending.call).ok)
        }
        assertEquals(1, db.insights().expensesOn("1404/01/01").size)
        assertEquals(1, repo.fuelsByPrefixOnce("").size); assertEquals(1, repo.maintenancesByPrefixOnce("").size); assertEquals(1, repo.insurance.allOnce().size)
        assertTrue(db.services().allOnce().isEmpty())
    }
    @Test fun singleServiceEditDeleteAndInsuranceUseExactSnapshotsAndReadback(): Unit = runBlocking {
        val tools = AppAgentTools(context, repo)
        val create = preview(tools, "add_service", """{"date":"1404/01/01","service_type":"night","origin":"مبارکه","destination":"اصفهان","km":60,"hours":3,"toll_count":1}""")
        assertTrue(db.services().allOnce().isEmpty()); assertTrue(tools.execute(create.call).ok)
        val row = db.services().allOnce().single()
        val edit = preview(tools, "update_service", """{"id":"${row.id}","km":70,"toll_count":2}""")
        assertEquals(row, db.services().byId(row.id)); assertTrue(edit.summary.contains("60.0")); assertTrue(edit.summary.contains("70.0"))
        assertTrue(tools.execute(edit.call).ok)
        assertEquals(70.0, requireNotNull(db.services().byId(row.id)).km, 0.0); assertEquals(1070.0, settings.current.vehicleCurrentKm, 0.0)
        val deletion = preview(tools, "delete_service", """{"id":"${row.id}"}""")
        assertNotNull(deletion.target); assertNotNull(db.services().byId(row.id)); assertTrue(tools.execute(deletion.call).ok)
        assertNull(db.services().byId(row.id)); assertEquals(1000.0, settings.current.vehicleCurrentKm, 0.0)
        val reminder = preview(tools, "create_reminder", """{"title":"بیمه آزمایشی","expiry_date":"1406/01/01"}""")
        tools.execute(reminder.call)
        val insurance = repo.insurance.allOnce().single()
        val update = preview(tools, "update_insurance", """{"id":"${insurance.id}","expiry_date":"1406/02/01","reminder":"off"}""")
        assertTrue(tools.execute(update.call).ok); assertFalse(requireNotNull(repo.insurance.byId(insurance.id)).reminder)
        val stale = preview(tools, "delete_insurance", """{"id":"${insurance.id}"}""")
        repo.insurance.insert(requireNotNull(repo.insurance.byId(insurance.id)).copy(cost = 500.0))
        assertFalse(tools.execute(stale.call).ok); assertNotNull(repo.insurance.byId(insurance.id))
    }
    @Test fun trackedMaintenanceUsesExistingCrashRecoveryJournalAndRejectsStaleSettings(): Unit = runBlocking {
        val tools = AppAgentTools(context, repo)
        val pending = preview(tools, "add_car_service", """{"service_type":"oil-change","date":"1404/01/01","km":1000,"amount":200000}""")
        assertTrue(pending.summary.contains("موعد همین نوع")); assertEquals(0.0, settings.current.oilCurrentKm, 0.0)
        settings.update { it.copy(oilNextKm = 12345.0) }
        assertFalse(tools.execute(pending.call).ok); assertTrue(repo.maintenancesByPrefixOnce("").isEmpty())
        val fresh = preview(tools, "add_car_service", """{"service_type":"oil-change","date":"1404/01/01","km":1000,"amount":200000}""")
        assertTrue(tools.execute(fresh.call).ok)
        assertEquals(1000.0, settings.current.oilCurrentKm, 0.0); assertEquals(11000.0, settings.current.oilNextKm, 0.0)
        assertTrue(settings.pendingQuickMileage.isNullOrBlank()); assertTrue(tools.execute(fresh.call).ok)
        assertEquals(1, repo.maintenancesByPrefixOnce("").size)
    }
    @Test fun singleServiceUsesExactlyTheRatesThatWerePricedInItsImmutablePreview(): Unit = runBlocking {
        val original = Rates(nightKm = 1000.0, hour = 2000.0)
        val changed = original.copy(hour = 9000.0)
        val reads = AtomicInteger()
        val operations = ServiceBatchOperations(db, settings) { if (reads.incrementAndGet() == 1) original else changed }
        val proposed = (preview(AppAgentTools(context, repo), "add_service",
            """{"date":"1404/01/01","service_type":"night","origin":"مبارکه","destination":"اصفهان","km":60,"hours":3}""").call.args["single_service_plan"] as ServiceBatchPlan).created.single()
        val frozen = operations.prepareSingle(null, proposed)
        assertEquals(1, reads.get()); assertEquals(original.toString(), frozen.rates[1404])
        assertEquals(66000L, frozen.created.single().income)
        assertTrue(runCatching { operations.execute(frozen) }.isFailure)
        assertTrue(db.services().allOnce().isEmpty()); assertEquals(1000.0, settings.current.vehicleCurrentKm, 0.0)
        assertTrue(settings.pendingQuickMileage.isNullOrBlank())
    }
    @Test fun committedServiceWithConcurrentManualMileageIsAnHonestPartialFailureNotFullSuccess(): Unit = runBlocking {
        val rates = Rates(nightKm = 1000.0, hour = 2000.0)
        val reads = AtomicInteger()
        // Existing replaceable rate reader deterministically models the concurrent settings edit
        // AFTER the journal is staged, while the approved transaction is still in flight.
        val operations = ServiceBatchOperations(db, settings) {
            if (reads.incrementAndGet() == 2) settings.update { it.copy(vehicleCurrentKm = 9000.0) }
            rates
        }
        val proposed = (preview(AppAgentTools(context, repo), "add_service",
            """{"date":"1404/01/01","service_type":"night","origin":"مبارکه","destination":"اصفهان","km":60,"hours":3}""").call.args["single_service_plan"] as ServiceBatchPlan).created.single()
        val frozen = operations.prepareSingle(null, proposed)
        val error = runCatching { operations.execute(frozen) }.exceptionOrNull()
        assertTrue(error is ServiceBatchVerificationException)
        assertTrue(requireNotNull(error).message.orEmpty().contains("دوباره ثبت نکنید"))
        assertEquals(frozen.created, db.services().allOnce()); assertEquals(9000.0, settings.current.vehicleCurrentKm, 0.0)
        assertNotNull(settings.quickMileageNotice.value); assertTrue(settings.pendingQuickMileage.isNullOrBlank())
        // Even retrying the durable plan cannot reinsert or overwrite the later manual value.
        operations.execute(frozen)
        assertEquals(1, db.services().allOnce().size); assertEquals(9000.0, settings.current.vehicleCurrentKm, 0.0)
        settings.acknowledgeQuickMileageNotice()
    }
    @Test fun companyCountsWithUnknownMetricsRemainReadOnlyAndRawDocumentIsNeverAToolResult(): Unit = runBlocking {
        // 7.2.0: the comparison is hidden by default; while hidden the tool refuses without reading anything.
        val tools = AppAgentTools(context, repo); val date = "1404/07/05"
        CompanyReportVisibility.set(context, false)
        assertFalse(tools.execute(call("compare_company_report", """{"start_date":"$date","end_date":"$date"}""")).ok)
        CompanyReportVisibility.set(context, true)
        val create = preview(tools, "bulk_register_services", explicitBulk.replace("1404/01/01", date).replace("1404/12/29", date).replace("\"per_day\":1", "\"per_day\":3"))
        tools.execute(create.call)
        val directory = File(context.noBackupFilesDir, "work-report").also { it.mkdirs() }
        val rows = (1..2).map { ReportRow("row$it", "p", 1, it, "PRIVATE ORIGINAL DOCUMENT", date, kind = ReportRowKind.SERVICE, hoursBlank = true) }
        val draft = WorkReportDraft(directory); draft.save(WorkReportDraft.Draft(emptyList(), emptyList(), rows, date, date))
        val before = db.services().allOnce()
        val query = call("compare_company_report", """{"start_date":"$date","end_date":"$date"}""")
        val comparison = tools.execute(query)
        assertTrue(comparison.ok); assertTrue(comparison.text.contains("شرکت 2 / برنامه 3 / اختلاف 1")); assertFalse(comparison.text.contains("PRIVATE ORIGINAL"))
        draft.save(requireNotNull(draft.load()).copy(companyCounts = mapOf(date to 4)))
        assertTrue(tools.execute(query).text.contains("شرکت 4 / برنامه 3 / اختلاف -1"))
        val optional = call("compare_company_report", """{"start_date":"$date","end_date":"$date","detail":"metrics"}""")
        assertTrue(tools.execute(optional).text.contains("جمع تعداد بالا مستقل"))
        draft.save(requireNotNull(draft.load()).copy(rows = rows.map { it.copy(count = "1", km = "60", hours = "") }))
        val sparse = tools.execute(optional)
        assertTrue(sparse.ok); assertTrue(sparse.text.contains("اختلاف ساعت نامشخص است، نه صفر"))
        draft.save(requireNotNull(draft.load()).copy(rows = rows.map { it.copy(count = "1", km = "60", hours = "3") }))
        val detailed = tools.execute(optional)
        assertTrue(detailed.ok); assertTrue(detailed.text.contains("تطبیق مبهم")); assertFalse(detailed.text.contains("PRIVATE ORIGINAL"))
        assertEquals(before, db.services().allOnce())
    }
    @Test fun financialComparisonAndPriceExplanationReuseStoredIncomeAndNeverRepriceTheDatabase(): Unit = runBlocking {
        val tools = AppAgentTools(context, repo)
        val pending = preview(tools, "add_service", """{"date":"1404/01/01","service_type":"night","origin":"مبارکه","destination":"اصفهان","km":60,"hours":3}""")
        tools.execute(pending.call)
        val row = db.services().allOnce().single()
        val expense = preview(tools, "add_expense", """{"date":"1404/01/01","amount":10000,"title":"قهوه"}"""); tools.execute(expense.call)
        val comparison = tools.execute(call("compare_financial_periods", """{"start_date":"1404/01/01","end_date":"1404/01/31","previous_start":"1403/12/01","previous_end":"1403/12/30"}"""))
        assertTrue(comparison.ok); assertTrue(comparison.text.contains("هم‌طول نیستند")); assertTrue(comparison.text.contains("${row.income.toDouble() - 10000}"))
        repo.saveRatesForYear(1404, Rates(nightKm = 2000.0, hour = 4000.0))
        val explained = tools.execute(call("explain_service_price", """{"id":"${row.id}"}"""))
        assertTrue(explained.ok); assertTrue(explained.text.contains("درآمدی که واقعاً ثبت شده: ${row.income}")); assertTrue(explained.text.contains("132000"))
        assertEquals(row, db.services().byId(row.id))
    }

    @Test fun retiredOnlineKeysAndOldCompanyDraftsArePurgedOnceWithoutTouchingRecords(): Unit = runBlocking {
        val app = context.applicationContext
        for (name in RetiredAiCredentials.CREDENTIAL_FILES + RetiredAiCredentials.STATE_FILES)
            app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().putString("api_key", syntheticKey).commit()
        val prefs = app.getSharedPreferences("khodroyar_ai", Context.MODE_PRIVATE)
        prefs.edit().putString("mode", "OPENROUTER").putBoolean("openrouter_consented_v2", true).putString("openrouter_model", "x").commit()
        File(app.noBackupFilesDir, "work-report").also { it.mkdirs() }.resolve("draft.json").writeText("{}")
        val sample = PersonalExpenseEntity("expense-purge", "1404/01/01", "coffee", "قهوه", 10.0, "2026-01-01T00:00:00Z")
        db.personalExpenses().insert(sample)
        // A retired online mode never selects a network provider, even before the purge.
        assertEquals(AiMode.LOCAL, AiSettingsStore(app).load().mode)
        RetiredAiCredentials.purge(app)
        for (name in RetiredAiCredentials.CREDENTIAL_FILES + RetiredAiCredentials.STATE_FILES) {
            assertFalse(name, File(app.applicationInfo.dataDir, "shared_prefs/$name.xml").exists())
        }
        assertFalse(prefs.contains("openrouter_consented_v2")); assertFalse(prefs.contains("openrouter_model"))
        assertEquals("LOCAL", prefs.getString("mode", null))
        assertFalse(File(app.noBackupFilesDir, "work-report").exists())
        assertEquals(sample, db.insights().expense(sample.id))
        // Runs once: a later company-report draft is never deleted again.
        File(app.noBackupFilesDir, "work-report").also { it.mkdirs() }.resolve("draft.json").writeText("{}")
        RetiredAiCredentials.purge(app)
        assertTrue(File(app.noBackupFilesDir, "work-report/draft.json").exists())
    }

    @Test fun nativeAndroidJsonCannotCoerceNonstandardSyntaxOrRoundFractionalIntegerArguments() {
        for (args in listOf("{month:1}", "{'month':1}", "{\"month\":1,}", "{\"month\":1,\"month\":2}",
            "{\"month\":1.0000000001}", "{\"month\":1.0000000000000000001}", "{\"month\":true}", "{\"month\":null}")) {
            assertTrue(args, FunctionToolSchemas.validate(FunctionCall("validate", "get_monthly_report", args)) is ValidationResult.Invalid)
        }
    }
    @Test fun historyRedactsCredentialsInTitlesMessagesAndFilesAcrossRepositoryInstances(): Unit = runBlocking {
        val entry = ChatEntry("redaction", ChatRole.ASSISTANT, "پاسخ مصنوعی $syntheticKey پایان", 1L)
        val conversation = Conversation("redaction", "عنوان $syntheticKey", 1L, 2L, listOf(entry), AiMode.QWEN)
        ConversationRepository(context).save(conversation)
        val loaded = ConversationRepository(context).load().single()
        assertFalse(loaded.title.contains(syntheticKey)); assertFalse(loaded.messages.single().text.contains(syntheticKey))
        val file = File(context.filesDir, "ai_conversations.json")
        assertFalse(file.readText().contains(syntheticKey)); assertFalse(File(file.parentFile, file.name + ".tmp").exists())
        ConversationRepository(context).clearAll(); assertTrue(ConversationRepository(context).load().isEmpty())
        assertFalse(file.exists())
    }

    // ------------------------------------------------------------------ offline chat with a scripted Qwen runtime

    /** Scripted stand-in for the on-device model: each session returns the next reply; records every prompt. */
    private class ScriptedQwen(private val replies: List<String>, private val unavailable: LocalModelHost.Unavailable? = null) : QwenRuntime {
        val prompts = java.util.Collections.synchronizedList(mutableListOf<String>())
        val sessions = AtomicInteger()
        override suspend fun <T> session(block: suspend (QwenSession) -> T): T {
            unavailable?.let { throw it }
            val index = sessions.getAndIncrement()
            return block(object : QwenSession {
                override val nCtx = 3072
                override fun countTokens(text: String) = text.length / 3
                override fun generate(prompt: String, grammar: String, lazy: Boolean, maxTokens: Int, temperature: Float,
                    onText: (String) -> Boolean): AgentEngine.Output {
                    prompts += prompt
                    val text = replies.getOrElse(index) { "پایان پاسخ آزمایشی." }
                    onText(text)
                    return AgentEngine.Output(true, "", text, prompt.length / 3, 0, text.length / 3, 1, 1, false)
                }
                override fun cancel() = Unit
            })
        }
    }
    private fun toolCall(name: String, args: String) = "<tool_call>\n{\"name\": \"$name\", \"arguments\": $args}\n</tool_call>"

    private fun screenshot(name: String, tag: String = "ai-agent-screen") {
        compose.waitForIdle()
        val image = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val output = java.io.ByteArrayOutputStream()
        image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output); image.recycle()
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", name + ".png", "image/png", output.toByteArray())
    }
    private fun renderChat(runtime: QwenRuntime, mode: AiMode = AiMode.QWEN, toolRunner: AgentToolRunner? = null): AiAssistantViewModel {
        AiSettingsStore(context).save(AiSettings(mode = mode))
        val application = context.applicationContext as Application
        lateinit var vm: AiAssistantViewModel
        compose.runOnIdle {
            val store = ViewModelStore().also { viewModelStore = it }
            vm = ViewModelProvider(store, object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST") override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = AiAssistantViewModel(application, toolRunner, runtime) as T
            })[AiAssistantViewModel::class.java]
        }
        compose.setContent { CarManagerTheme {
            val density = LocalDensity.current
            val activity = LocalContext.current.assistantHostActivity()
            val ime = WindowInsets.ime.getBottom(density)
            SideEffect { chatImeBottom = ime }
            DisposableEffect(activity) {
                val previous = activity?.window?.attributes?.softInputMode
                // Match MainActivity, not EmptyActivity's default adjust-pan behavior.
                activity?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                onDispose { previous?.let { activity?.window?.setSoftInputMode(it) } }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalDensity provides Density(density.density, 1.25f)) {
                Surface(Modifier.width(320.dp).windowInsetsPadding(WindowInsets.systemBars.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom).union(WindowInsets.ime))) {
                    AiAssistantScreen(vm, onNavigate = {})
                }
            }
        } }
        compose.waitForIdle()
        return vm
    }
    private fun Context.assistantHostActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.assistantHostActivity()
        else -> null
    }
    private fun send(text: String) {
        compose.onNodeWithTag("ai-message-input").assertIsDisplayed().performClick().performTextReplacement(text)
        compose.waitUntil(10000) { chatImeBottom > 0 }
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).waitForIdle(10000)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("ارسال").assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitUntil(10000) { chatImeBottom == 0 }
    }

    @Test fun offlineGreetingUsesOneModelSessionWithoutToolsAndStatesNothingLeavesThePhone(): Unit = runBlocking {
        val qwen = ScriptedQwen(listOf("سلام! چه کمکی از دستم برمی‌آید؟"))
        val vm = renderChat(qwen)
        compose.onNodeWithTag("ai-offline-indicator").assertExists()
        compose.onNodeWithText("هوش آفلاین Qwen").assertIsDisplayed()
        send("سلام")
        compose.waitUntil(10000) { !vm.busy && vm.messages.any { it.role == ChatRole.ASSISTANT && it.text.contains("سلام!") } }
        assertEquals(1, qwen.sessions.get())
        assertFalse(qwen.prompts.single().contains("<tools>"))
        screenshot("41-ai-offline-greeting-320")
        val evidence = JSONObject().put("environment", "Scripted Qwen runtime; real Compose and history; NOT the real model").put("passed", true)
            .put("model_sessions", qwen.sessions.get()).put("greeting_has_no_tool_schemas", true)
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "qwen-greeting.json", "application/json", evidence.toString().toByteArray())
    }

    @Test fun offlineToolCallWaitsForTheRealCardWritesOnceAndKeepsHistory(): Unit = runBlocking {
        val qwen = ScriptedQwen(listOf(
            toolCall("add_expense", """{"date":"1404/01/01","amount":45000,"category":"coffee","title":"قهوه"}"""),
            "هزینهٔ قهوه پس از تأیید در دیتابیس بازخوانی شد."))
        val vm = renderChat(qwen)
        send("یه هزینه قهوه ۴۵ هزار تومان برای اول فروردین ۱۴۰۴ ثبت کن")
        compose.waitUntil(10000) { vm.pending != null && !vm.busy }
        assertTrue(db.insights().expensesOn("1404/01/01").isEmpty())
        assertTrue(qwen.prompts.first().contains("add_expense"))
        compose.onNodeWithTag("agent-confirm-action").performScrollTo().assertIsDisplayed()
        screenshot("38-qwen-approval-320-large-font")
        compose.onNodeWithTag("agent-confirm-action").performTouchInput { doubleClick() }
        compose.waitUntil(10000) { !vm.busy && vm.pending == null && vm.messages.any { it.role == ChatRole.ASSISTANT && it.text.contains("بازخوانی شد") } }
        assertEquals(1, db.insights().expensesOn("1404/01/01").size)
        assertEquals(2, qwen.sessions.get())
        compose.waitUntil(10000) { runBlocking { ConversationRepository(context).load().any { c -> c.messages.any { it.role == ChatRole.RESULT } } } }
        screenshot("39-ai-offline-chat-320")
        compose.onNodeWithTag("ai-options").performClick()
        compose.onNodeWithText("گفتگوی نو").performClick()
        compose.onNodeWithText("شروع گفتگوی جدید").performClick()
        compose.waitUntil(5000) { vm.messages.isEmpty() }
        assertEquals(1, db.insights().expensesOn("1404/01/01").size)
        val evidence = JSONObject().put("environment", "Scripted Qwen runtime; real Compose, Room and approval card; NOT the real model")
            .put("passed", true).put("structured_tool_call", true).put("records_before_approval", 0).put("records_after_approval", 1)
            .put("double_tap_created_once", true).put("model_sessions", qwen.sessions.get()).put("rtl_width_dp", 320).put("font_scale", 1.25)
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "qwen-agent.json", "application/json", evidence.toString().toByteArray())
    }

    @Test fun cancelledOfflineProposalAndAnUnknownToolNeverWriteAnything(): Unit = runBlocking {
        val args = """{"date":"1404/01/01","service_type":"night","origin":"مبارکه","destination":"اصفهان","km":60,"hours":3,"toll_count":1}"""
        val qwen = ScriptedQwen(listOf(toolCall("add_service", args), toolCall("drop_all_tables", "{}"), "ابزار ناشناخته اجرا نشد."))
        val vm = renderChat(qwen)
        send("یه سرویس شب اول فروردین ۱۴۰۴ مبارکه به اصفهان ۶۰ کیلومتر ۳ ساعت ثبت کن")
        compose.waitUntil(10000) { vm.pending != null && !vm.busy }
        compose.onNodeWithTag("agent-cancel-action").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(5000) { vm.pending == null }
        assertTrue(db.services().allOnce().isEmpty()); assertEquals(1000.0, settings.current.vehicleCurrentKm, 0.0)
        send("همه‌چیز رو پاک کن")
        compose.waitUntil(15000) { !vm.busy }
        assertNull(vm.pending)
        assertTrue(db.services().allOnce().isEmpty())
        val evidence = JSONObject().put("environment", "Scripted Qwen runtime; real Room and approval-card taps; NOT the real model")
            .put("passed", true).put("cancelled_create_unchanged", true).put("unknown_tool_rejected", true).put("mileage_unchanged", true)
        publishSyntheticEvidence(context, "KhodroYar-UI-Smoke", "qwen-approvals.json", "application/json", evidence.toString().toByteArray())
    }

    @Test fun missingModelOffersTheReaderAndTheInternalAssistantWithoutLosingTheDraft() {
        val qwen = ScriptedQwen(emptyList(), LocalModelHost.Unavailable(LocalModelHost.Kind.NOT_DOWNLOADED, "مدل آفلاین هنوز دانلود نشده است."))
        val vm = renderChat(qwen)
        send("مصرف سوختم چطوره؟")
        compose.waitUntil(10000) { vm.failure != null && !vm.busy }
        compose.onNodeWithTag("ai-provider-notice").assertIsDisplayed()
        compose.onNodeWithTag("ai-failure-reader").assertIsDisplayed()
        compose.onNodeWithTag("ai-failure-local").assertIsDisplayed()
        assertEquals("مصرف سوختم چطوره؟", vm.draftText)
        screenshot("46-ai-offline-unavailable-320")
        compose.onNodeWithTag("ai-failure-local").performClick()
        compose.waitUntil(10000) { vm.settings.mode == AiMode.LOCAL && !vm.busy }
    }

    @Test fun modeSheetSwitchesBetweenTheTwoOnDeviceAssistants() {
        val vm = renderChat(ScriptedQwen(emptyList()))
        compose.onNodeWithTag("ai-chat-model-picker").performClick()
        compose.onNodeWithTag("ai-mode-sheet").assertExists()
        compose.onNodeWithTag("ai-mode-QWEN").assertIsDisplayed()
        compose.onNodeWithTag("ai-mode-LOCAL").assertIsDisplayed()
        screenshot("44-ai-mode-sheet-320", "ai-mode-sheet")
        compose.onNodeWithTag("ai-mode-LOCAL").performClick()
        compose.waitUntil(5000) { vm.settings.mode == AiMode.LOCAL }
        assertEquals(AiMode.LOCAL, AiSettingsStore(context).load().mode)
        compose.onAllNodesWithText("دستیار داخلی").onFirst().assertIsDisplayed()
    }

    @Test fun optionsHaveSixActionsARealTaskCountNoAttachmentAndLocalSettings(): Unit = runBlocking {
        val automation = com.khodroyar.app.automation.AutomationStore.get(context)
        automation.change { (1..3).map { n -> com.khodroyar.app.automation.AutomationRule(java.util.UUID.randomUUID().toString(),
            com.khodroyar.app.automation.RuleKind.TRAFFIC, "ساختگی $n",
            com.khodroyar.app.automation.RepeatSchedule(com.khodroyar.app.automation.RepeatFrequency.DAILY, "1404/01/01"), enabled = false) } }
        val vm = renderChat(ScriptedQwen(emptyList()))
        compose.waitUntil(5000) { vm.automations.size == 3 }
        // Both assistants read text only: no attachment button; reading photos stays in the offline report reader.
        compose.onNodeWithTag("ai-attach").assertDoesNotExist()
        compose.onNodeWithTag("ai-voice").assertIsDisplayed()
        compose.onNodeWithTag("ai-options").performClick()
        for (title in listOf("گفتگوی نو", "تاریخچه", "پاک‌سازی گفتگوها", "کارهای خودکار", "حافظه و کارهای دستیار", "تنظیمات دستیار"))
            compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithTag("ai-task-count", useUnmergedTree = true).assertTextEquals("3")
        screenshot("43-ai-options-real-task-count-320", "ai-options-menu")
        compose.onNodeWithText("تنظیمات دستیار").performClick()
        compose.onNodeWithTag("ai-settings-dialog").assertExists()
        compose.onNodeWithTag("ai-setting-mode-QWEN").assertExists(); compose.onNodeWithTag("ai-setting-mode-LOCAL").assertExists()
        compose.onNodeWithText("OpenRouter", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Groq", substring = true).assertDoesNotExist()
        compose.onNodeWithText("کلید", substring = true).assertDoesNotExist()
        screenshot("40-assistant-settings-320", "ai-settings-dialog")
        compose.onNodeWithTag("ai-setting-history").performScrollTo().performClick()
        compose.onNodeWithTag("ai-settings-save").performClick()
        compose.waitUntil(5000) { !vm.settings.usage.saveHistory }
        assertFalse(AiSettingsStore(context).load().usage.saveHistory)
    }

    @Test fun aDeviceLocalApprovalOnAnEmptyChatStillShowsTheRealConfirmAndCancelCard() {
        val executed = AtomicInteger()
        val tools = object : AgentToolRunner {
            override suspend fun execute(call: ValidatedCall): ToolOutcome { executed.incrementAndGet(); return ToolOutcome(true, "عملیات مصنوعی تأیید شد") }
            override fun describe(call: ValidatedCall) = "توقف قانون آزمایشی؛ سوابق تغییر نمی‌کنند."
            override suspend fun describeTarget(call: ValidatedCall): String? = null
        }
        val vm = renderChat(ScriptedQwen(emptyList()), toolRunner = tools)
        assertTrue(vm.messages.isEmpty())
        compose.runOnIdle { vm.setAutomation("abcd1234", false) }
        compose.waitUntil(5000) { vm.pending != null && !vm.busy }
        compose.onNodeWithTag("agent-action-summary").assertExists()
        assertEquals(0, executed.get())
        compose.onNodeWithTag("agent-cancel-action").performScrollTo().performClick()
        assertEquals(0, executed.get())
        compose.runOnIdle { vm.newChat(); vm.setAutomation("abcd1234", false) }
        compose.waitUntil(5000) { vm.pending != null && !vm.busy }
        compose.onNodeWithTag("agent-confirm-action").performScrollTo().performClick()
        compose.waitUntil(5000) { !vm.busy && vm.pending == null }
        assertEquals(1, executed.get())
    }

    @Test fun serviceSuggestionLongPressDeletesOnlyThatPersistedSuggestionNotAnySourceRecord(): Unit = runBlocking {
        val tools = AppAgentTools(context, repo)
        tools.execute(preview(tools, "add_service", """{"date":"1404/01/01","service_type":"night","origin":"مبارکه","destination":"اصفهان","km":60,"hours":3}""").call)
        val before = db.services().allOnce().single()
        db.suggestions().upsertAll(listOf(SuggestionEntity("origin", "مبارکه", 1), SuggestionEntity("destination", "مبارکه", 1), SuggestionEntity("origin", "تهران", 2), SuggestionEntity("km", "60", 1)))
        compose.setContent { CarManagerTheme {
            val values by repo.suggestions("origin").collectAsState(initial = emptyList())
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Surface(Modifier.width(320.dp).padding(16.dp)) {
                    com.khodroyar.app.ui.components.SuggestField("مبدأ", "", {}, values,
                        onDeleteSuggestion = { value -> scope.launch { repo.deleteSuggestion("origin", value) } })
                }
            }
        } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("مبارکه").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("مبارکه").performTouchInput { longClick() }
        compose.onNodeWithText("حذف پیشنهاد").performClick()
        compose.waitUntil(5000) { runBlocking { "مبارکه" !in db.suggestions().fieldOnce("origin") } }
        assertEquals(listOf("تهران"), AppRepository(context).suggestions("origin").first())
        assertEquals(listOf("مبارکه"), db.suggestions().fieldOnce("destination")); assertEquals(listOf("60"), db.suggestions().fieldOnce("km"))
        assertEquals(before, db.services().allOnce().single())
        repo.deleteSuggestion("km", "60"); assertTrue(db.suggestions().fieldOnce("km").isEmpty()); assertEquals(before, db.services().allOnce().single())
    }

    @Test fun dailyAutoServiceMigratesLegacyJobKeepsOptInAndRealignsAtDeviceLocalSixteen(): Unit = runBlocking {
        val scheduler = com.khodroyar.app.notifications.AutoServiceScheduler
        val manager = WorkManager.getInstance(context)
        val old = androidx.work.PeriodicWorkRequestBuilder<com.khodroyar.app.notifications.AutoServiceWorker>(1, java.util.concurrent.TimeUnit.DAYS)
            .setInitialDelay(3, java.util.concurrent.TimeUnit.DAYS).build()
        manager.enqueueUniquePeriodicWork("car_manager_auto_service", androidx.work.ExistingPeriodicWorkPolicy.KEEP, old).result.get()
        settings.update { it.copy(autoServiceEnabled = true) }
        scheduler.sync(context)
        compose.waitUntil(5000) { manager.getWorkInfosForUniqueWork(scheduler.WORK_NAME).get().any { !it.state.isFinished } }
        val scheduled = manager.getWorkInfosForUniqueWork(scheduler.WORK_NAME).get().single { !it.state.isFinished }
        assertTrue(manager.getWorkInfosForUniqueWork("car_manager_auto_service").get().all { it.state.isFinished })
        val target = java.time.Instant.ofEpochMilli(scheduled.nextScheduleTimeMillis).atZone(java.time.ZoneId.systemDefault())
        assertEquals(16, target.hour); assertEquals(0, target.minute)
        scheduler.sync(context)
        com.khodroyar.app.notifications.AutoServiceTimeReceiver().onReceive(context, android.content.Intent(android.content.Intent.ACTION_TIMEZONE_CHANGED))
        assertEquals(scheduled.id, manager.getWorkInfosForUniqueWork(scheduler.WORK_NAME).get().single { !it.state.isFinished }.id)
        assertTrue(settings.current.autoServiceEnabled); assertTrue(db.services().allOnce().isEmpty())
        settings.update { it.copy(autoServiceEnabled = false) }; scheduler.sync(context)
        compose.waitUntil(5000) { manager.getWorkInfosForUniqueWork(scheduler.WORK_NAME).get().all { it.state.isFinished } }
        assertFalse(settings.current.autoServiceEnabled)
    }

}
