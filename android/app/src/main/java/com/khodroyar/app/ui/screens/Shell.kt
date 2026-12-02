package com.khodroyar.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.db.PersonnelEntity
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.data.repo.EntryReceipt
import com.khodroyar.app.data.repo.QuickKind
import com.khodroyar.app.data.repo.attentionFeed
import com.khodroyar.app.ai.AgentSection
import com.khodroyar.app.automation.AutomationStore
import com.khodroyar.app.notifications.AgentAutomationScheduler
import com.khodroyar.app.notifications.TrafficCheckScheduler
import com.khodroyar.app.notifications.AutoBackupScheduler
import com.khodroyar.app.notifications.AutoServiceScheduler
import com.khodroyar.app.notifications.Notifications
import com.khodroyar.app.notifications.ReminderScheduler
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.nav.AppDestination
import com.khodroyar.app.ui.nav.ToolDestination
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.LocalDarkTheme
import kotlinx.coroutines.launch

/** RTL/LTR shell, theme-aware chrome, anchored navigation, toolkit, overlays and agent return routing. */
@Composable
fun CarManagerRoot(
    repository: AppRepository,
    /** Set by MainActivity when a notification was tapped: which section to open. */
    launchTarget: String? = null,
    onLaunchHandled: () -> Unit = {},
    onToggleTheme: () -> Unit = {},
) {
    val context = LocalContext.current
    SystemChrome(dark = LocalDarkTheme.current)
    com.khodroyar.app.update.BazaarUpdatePrompt()
    val scope = rememberCoroutineScope()
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)

    val agentRules by remember { AutomationStore.get(context) }.rules.collectAsState()
    LaunchedEffect(agentRules.any { it.enabled }) { AgentAutomationScheduler.sync(context) }
    LaunchedEffect(Unit) { AgentAutomationScheduler.checkNow(context); TrafficCheckScheduler.sync(context) }
    var agentReturn by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf(AppDestination.HOME) }
    var companyReportOpen by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf<ToolDestination?>(null) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    val recentEntry by repository.quickEntries.receipt.collectAsState()
    var pendingUndo by remember { mutableStateOf<EntryReceipt?>(null) }
    var undoBusy by remember { mutableStateOf(false) }
    // Calendar quick links (fuel / repairs / expense for a given day): the tool opens
    // straight on its entry form with that date, and returns to the calendar afterwards.
    var quick by remember { mutableStateOf<QuickEntry?>(null) }
    // 6.0.0: the History tab has two views; the calendar view is what the old Calendar tab showed.
    var historyCalendar by remember { mutableStateOf(false) }
    LaunchedEffect(tool) { if (tool == null) quick = null }
    // Tapping a notification lands on the part of the app it is about.
    LaunchedEffect(launchTarget) {
        val target = launchTarget ?: return@LaunchedEffect
        overlay = null
        quick = null
        companyReportOpen = false
        val maintenanceType = Notifications.maintenanceTypeFromTarget(target)
        if (maintenanceType != null) {
            tool = ToolDestination.MAINTENANCE
            overlay = Overlay.FastEntry(QuickKind.MAINTENANCE, maintenanceType.wire)
        } else when (target) {
            Notifications.TARGET_AGENT -> tool = ToolDestination.AI_ASSISTANT
            Notifications.TARGET_MAINTENANCE -> tool = ToolDestination.MAINTENANCE
            Notifications.TARGET_FINANCE -> tool = ToolDestination.FINANCE
            Notifications.TARGET_INSURANCE -> tool = ToolDestination.INSURANCE
            Notifications.TARGET_SETTINGS -> { tool = null; destination = AppDestination.SETTINGS }
            Notifications.TARGET_TRAFFIC -> tool = ToolDestination.TRAFFIC
            Notifications.TARGET_SERVICES -> { tool = null; destination = AppDestination.SERVICES }
            Notifications.TARGET_BACKUP -> { tool = null; destination = AppDestination.SETTINGS }
            Notifications.TARGET_CALENDAR -> { tool = null; historyCalendar = true; destination = AppDestination.CALENDAR }
            else -> { tool = null; destination = AppDestination.HOME }
        }
        onLaunchHandled()
    }
    var showExitDialog by remember { mutableStateOf(false) }
    val attention by remember(repository) { repository.attentionFeed() }
        .collectAsState(initial = emptyList<com.khodroyar.app.core.analytics.AttentionItem>())
    val openTarget: (String) -> Unit = { target ->
        overlay = null; quick = null; companyReportOpen = false; agentReturn = false
        when (target) {
            Notifications.TARGET_MAINTENANCE -> tool = ToolDestination.MAINTENANCE
            Notifications.TARGET_FINANCE -> tool = ToolDestination.FINANCE
            Notifications.TARGET_INSURANCE -> tool = ToolDestination.INSURANCE
            Notifications.TARGET_BACKUP, Notifications.TARGET_SETTINGS -> { tool = null; destination = AppDestination.SETTINGS }
            else -> { tool = null; destination = AppDestination.HOME }
        }
    }
    val snackbarHost = remember { SnackbarHostState() }
    val toast = rememberToastController(snackbarHost)

    // Complete an interrupted Room/preferences handoff before the next quick/manual writer.
    LaunchedEffect(repository) {
        try { repository.quickEntries.recover() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { toast.show("ثبت سریع قبلی کامل بررسی نشد؛ رکورد و کیلومتر خودرو را بررسی کن.") }
    }
    val mileageNotice by repository.quickEntries.recoveryNotice.collectAsState()
    LaunchedEffect(mileageNotice) {
        mileageNotice?.let { toast.show(it); repository.quickEntries.acknowledgeRecoveryNotice() }
    }

    // Reminder schedule follows the switches, and is re-synced on every cold start.
    LaunchedEffect(settings.anyReminderEnabled) { ReminderScheduler.sync(context) }
    // "ثبت خودکار" — its own independent daily schedule, unrelated to the reminders.
    LaunchedEffect(settings.autoServiceEnabled) { AutoServiceScheduler.sync(context) }
    // Nightly automatic backup: its own switch, its own schedule.
    LaunchedEffect(settings.autoBackupEnabled) { AutoBackupScheduler.sync(context) }

    /*
     * ROOT CAUSE OF "no notifications": POST_NOTIFICATIONS was only ever requested from
     * a row buried in Settings. On Android 13+ it starts denied, so every reminder was
     * silently dropped. It is now requested once, on the first launch that needs it.
     */
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) ReminderScheduler.runNow(context) }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !Notifications.permissionGranted(context) &&
            settings.anyReminderEnabled
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val assistantOpen = overlay == null && tool == ToolDestination.AI_ASSISTANT

    val title = when {
        overlay != null -> overlay!!.title
        tool != null -> if (settings.language == AppSettings.LANGUAGE_EN) tool!!.englishTitle else tool!!.title
        companyReportOpen && destination == AppDestination.REPORTS -> if (settings.language == AppSettings.LANGUAGE_EN) "Company service counts" else "مقایسهٔ کارکرد شرکت"
        else -> if (settings.language == AppSettings.LANGUAGE_EN) destination.englishTitle else destination.title
    }
    val subtitle = when {
        overlay == null && tool == null && destination == AppDestination.HOME -> todayLabel()
        else -> ""
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides(if (settings.language == AppSettings.LANGUAGE_EN) LayoutDirection.Ltr else LayoutDirection.Rtl),
        LocalLanguage provides settings.language,
        LocalToast provides toast,
        LocalPrivacyMode provides settings.privacyMode,
    ) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHost,
                        modifier = Modifier
                            .fillMaxWidth(),
                    ) { data ->
                        Snackbar(
                            modifier = Modifier.padding(horizontal = 12.dp).testTag("app-snackbar"),
                            dismissAction = {
                                IconButton(onClick = { data.dismiss() }, modifier = Modifier.testTag("dismiss-snackbar")) {
                                    Icon(Icons.Outlined.Close, tr("بستن پیام", "Dismiss message"))
                                }
                            },
                        ) { Text(data.visuals.message) }
                    }
                },
                bottomBar = {
                    if (!keyboardVisible && overlay == null && !assistantOpen) AppBottomBar(
                        // Tools and Settings live under the tools hub, so the hub tab stays lit while they are open.
                        selected = if (tool != null || destination == AppDestination.SETTINGS) AppDestination.TOOLS else destination,
                        onSelect = { picked ->
                            agentReturn = false
                            if (picked == AppDestination.CALENDAR && destination != AppDestination.CALENDAR) historyCalendar = false
                            destination = picked
                            companyReportOpen = false
                            tool = null
                            overlay = null
                        },
                    )
                },
            ) { padding ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding)
                        // Consume Scaffold's bar once; overlays have no bottom bar and
                        // still need gesture/three-button navigation protection. union
                        // takes max(IME, navigation), never adds both heights.
                        .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom).union(WindowInsets.ime)),
                ) {
                    if (!assistantOpen) AppTopBar(
                        title = title,
                        subtitle = subtitle,
                        privacyMode = settings.privacyMode,
                        showBack = overlay != null || tool != null || companyReportOpen || agentReturn,
                        onBack = {
                            when {
                                keyboardVisible -> { focus.clearFocus(force = true); keyboard?.hide() }
                                overlay is Overlay.FastEntry -> (context as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
                                agentReturn -> { overlay = null; tool = ToolDestination.AI_ASSISTANT; agentReturn = false }
                                overlay != null -> overlay = null
                                tool != null -> tool = null
                                else -> companyReportOpen = false
                            }
                        },
                        onSearch = { overlay = Overlay.Search },
                        attentionCount = attention.size,
                        urgent = attention.any { it.level == com.khodroyar.app.core.analytics.AttentionLevel.URGENT },
                        onNotifications = { overlay = Overlay.NotificationCenter },
                        onSettings = { agentReturn = false; overlay = null; tool = null; companyReportOpen = false; destination = AppDestination.SETTINGS },
                    )
                    AnimatedContent(
                        targetState = (overlay ?: tool ?: if (companyReportOpen && destination == AppDestination.REPORTS) CompanyReportRoute else destination) as Any,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                        label = "screen",
                        modifier = Modifier.fillMaxSize(),
                    ) { target ->
                        when (target) {
                            /* ------------------------------------------- overlays */
                            is Overlay.FastEntry -> key(target.kind, target.maintenanceType, target.editing?.revision) {
                                QuickEntryScreen(repository, initialKind = target.kind,
                                    initialMaintenanceType = target.maintenanceType, editing = target.editing,
                                    onFullService = { date -> overlay = Overlay.NewServiceOn(date) },
                                    onDone = { overlay = null })
                            }
                            is Overlay.EditService -> ServiceFormScreen(
                                repository = repository,
                                initialDate = target.service.date,
                                editing = target.service,
                                onDone = { overlay = null },
                            )
                            is Overlay.NewServiceOn -> ServiceFormScreen(
                                repository = repository,
                                initialDate = target.date,
                                editing = null,
                                onDone = { overlay = null },
                            )
                            is Overlay.PersonnelDetail -> PersonnelDetailScreen(
                                repository = repository,
                                personnelId = target.person.id,
                                startEditing = target.edit,
                            )
                            is Overlay.NotificationCenter -> NotificationCenterScreen(
                                items = attention,
                                onOpen = { item -> openTarget(item.target) },
                            )
                            is Overlay.Search -> SearchScreen(
                                repository = repository,
                                onOpenService = { overlay = Overlay.EditService(it) },
                                onClose = { overlay = null },
                            )

                            /* ---------------------------------------------- tools */
                            CompanyReportRoute -> WorkReportScreen()
                            ToolDestination.FUEL -> FuelScreen(
                                repository,
                                quickDate = quick?.takeIf { it.tool == ToolDestination.FUEL }?.date,
                                onQuickDone = { quick = null; tool = null },
                            )
                            ToolDestination.FINANCE -> FinanceScreen(
                                repository,
                                quickDate = quick?.takeIf { it.tool == ToolDestination.FINANCE }?.date,
                                onQuickDone = { quick = null; tool = null },
                            )
                            ToolDestination.MAINTENANCE -> MaintenanceScreen(
                                repository,
                                quickDate = quick?.takeIf { it.tool == ToolDestination.MAINTENANCE }?.date,
                                onQuickDone = { quick = null; tool = null },
                            )
                            ToolDestination.RATES -> RatesScreen(repository)
                            ToolDestination.INSURANCE -> InsuranceScreen(repository)
                            ToolDestination.TRAFFIC -> TrafficAssistantScreen(repository)
                            ToolDestination.AI_ASSISTANT -> AiAssistantScreen(onBack = { agentReturn = false; tool = null }, onNavigate = { section ->
                                overlay = null
                                quick = null
                                agentReturn = true
                                companyReportOpen = false
                                when (section) {
                                    AgentSection.HOME -> { tool = null; destination = AppDestination.HOME }
                                    AgentSection.SERVICES -> { tool = null; destination = AppDestination.SERVICES }
                                    AgentSection.CALENDAR -> { tool = null; historyCalendar = true; destination = AppDestination.CALENDAR }
                                    AgentSection.REPORTS -> { tool = null; destination = AppDestination.REPORTS }
                                    AgentSection.SETTINGS -> { tool = null; destination = AppDestination.SETTINGS }
                                    AgentSection.FINANCE -> tool = ToolDestination.FINANCE
                                    AgentSection.FUEL -> tool = ToolDestination.FUEL
                                    AgentSection.MAINTENANCE -> tool = ToolDestination.MAINTENANCE
                                    AgentSection.INSURANCE -> tool = ToolDestination.INSURANCE
                                    AgentSection.RATES -> tool = ToolDestination.RATES
                                    AgentSection.TRAFFIC -> tool = ToolDestination.TRAFFIC
                                    AgentSection.SEARCH -> overlay = Overlay.Search
                                    AgentSection.WORK_REPORT -> { tool = null; destination = AppDestination.REPORTS; companyReportOpen = true }
                                }
                            })

                            /* ----------------------------------------------- tabs */
                            AppDestination.HOME -> DashboardScreen(
                                repository = repository,
                                settings = settings,
                                onOpenReports = { destination = AppDestination.REPORTS; tool = null },
                                onOpenCalendar = { historyCalendar = true; destination = AppDestination.CALENDAR; tool = null },
                                onOpenPersonnel = { person -> overlay = Overlay.PersonnelDetail(person) },
                                onEditPersonnel = { person -> overlay = Overlay.PersonnelDetail(person, edit = true) },
                                onTogglePrivacy = {
                                    repository.updateSettings { it.copy(privacyMode = !it.privacyMode) }
                                },
                                onOpenTraffic = { tool = ToolDestination.TRAFFIC },
                                onAddService = { overlay = Overlay.FastEntry() },
                                recentEntry = recentEntry,
                                onEditQuick = { recentEntry?.let { overlay = Overlay.FastEntry(it.draft.kind, editing = it) } },
                                onUndoQuick = { pendingUndo = recentEntry },
                                onRecordMaintenance = { type -> overlay = Overlay.FastEntry(QuickKind.MAINTENANCE, type.wire) },
                                onOpenMaintenance = { tool = ToolDestination.MAINTENANCE },
                                onOpenAssistant = { agentReturn = false; tool = ToolDestination.AI_ASSISTANT },
                                onOpenFuel = { tool = ToolDestination.FUEL },
                                attention = attention,
                                onOpenAttention = { item -> openTarget(item.target) },
                                onOpenNotifications = { overlay = Overlay.NotificationCenter },
                            )
                            AppDestination.SERVICES -> ServicesScreen(repository)
                            AppDestination.TOOLS -> ToolsHubScreen(
                                activeTool = tool,
                                attentionCount = attention.size,
                                onPick = { picked -> agentReturn = false; quick = null; overlay = null; tool = picked },
                                onQuickAdd = { overlay = Overlay.FastEntry() },
                                onCalendar = { historyCalendar = true; destination = AppDestination.CALENDAR },
                                onNotifications = { overlay = Overlay.NotificationCenter },
                                onSearch = { overlay = Overlay.Search },
                                onSettings = { destination = AppDestination.SETTINGS },
                            )
                            AppDestination.CALENDAR -> HistoryScreen(
                                repository = repository,
                                calendarView = historyCalendar,
                                onCalendarView = { historyCalendar = it },
                                onEditService = { overlay = Overlay.EditService(it) },
                                onOpenTool = { picked -> tool = picked },
                                onQuickService = { date -> overlay = Overlay.NewServiceOn(date) },
                                onQuickFuel = { date -> quick = QuickEntry(ToolDestination.FUEL, date); tool = ToolDestination.FUEL },
                                onQuickMaintenance = { date -> quick = QuickEntry(ToolDestination.MAINTENANCE, date); tool = ToolDestination.MAINTENANCE },
                                onQuickExpense = { date -> quick = QuickEntry(ToolDestination.FINANCE, date); tool = ToolDestination.FINANCE },
                            )
                            AppDestination.REPORTS -> ReportsScreen(repository, onOpenService = { overlay = Overlay.EditService(it) }, onWorkReport = { companyReportOpen = true })
                            AppDestination.SETTINGS -> SettingsScreen(repository, settings, onToggleTheme)
                            else -> DashboardScreen(
                                repository = repository,
                                settings = settings,
                                onOpenReports = { destination = AppDestination.REPORTS },
                                onOpenCalendar = { historyCalendar = true; destination = AppDestination.CALENDAR },
                                onOpenPersonnel = { person -> overlay = Overlay.PersonnelDetail(person) },
                                onEditPersonnel = { person -> overlay = Overlay.PersonnelDetail(person, edit = true) },
                                onTogglePrivacy = {
                                    repository.updateSettings { it.copy(privacyMode = !it.privacyMode) }
                                },
                                onOpenTraffic = { tool = ToolDestination.TRAFFIC },
                                onAddService = { overlay = Overlay.FastEntry() },
                                recentEntry = recentEntry,
                                onEditQuick = { recentEntry?.let { overlay = Overlay.FastEntry(it.draft.kind, editing = it) } },
                                onUndoQuick = { pendingUndo = recentEntry },
                                onRecordMaintenance = { type -> overlay = Overlay.FastEntry(QuickKind.MAINTENANCE, type.wire) },
                                onOpenMaintenance = { tool = ToolDestination.MAINTENANCE },
                                onOpenAssistant = { agentReturn = false; tool = ToolDestination.AI_ASSISTANT },
                                onOpenFuel = { tool = ToolDestination.FUEL },
                                attention = attention,
                                onOpenAttention = { item -> openTarget(item.target) },
                                onOpenNotifications = { overlay = Overlay.NotificationCenter },
                            )
                        }
                    }
                }
            }

        /*
         * ONE back handler for the whole app, so the exit confirmation can never fire
         * while the user is merely navigating: it is the last branch, reached only when
         * nothing is open and we are already on the home tab.
         */
        BackHandler(enabled = overlay !is Overlay.FastEntry) {
            when {
                keyboardVisible -> { focus.clearFocus(force = true); keyboard?.hide() }
                agentReturn -> { overlay = null; tool = ToolDestination.AI_ASSISTANT; agentReturn = false }
                overlay != null -> overlay = null
                tool != null -> tool = null
                companyReportOpen -> companyReportOpen = false
                destination == AppDestination.SETTINGS -> destination = AppDestination.TOOLS
                destination != AppDestination.HOME -> destination = AppDestination.HOME
                else -> showExitDialog = true
            }
        }

        pendingUndo?.let { receipt ->
            val undoError = tr("ثبت یا کیلومتر بعداً تغییر کرده؛ برای ایمنی چیزی برگردانده نشد. از فهرست اصلی ویرایش کن.", "Entry or mileage changed; nothing was undone. Edit it from the ledger.")
            val undoSuccess = tr("ثبت سریع برگردانده شد", "Quick entry undone")
            AlertDialog(onDismissRequest = { if (!undoBusy) pendingUndo = null },
                icon = { Icon(Icons.Outlined.Close, null) },
                title = { Text(tr("برگرداندن ثبت سریع؟", "Undo quick entry?")) },
                text = { Text("${receipt.draft.title.ifBlank { receipt.draft.kind.label }} · ${receipt.draft.date}\n" +
                    tr("فقط همین ثبت حذف می‌شود؛ تغییر مرتبط کیلومتر هم برمی‌گردد. قانون‌های خودکار تغییر نمی‌کنند.", "Only this entry and its associated mileage change are removed. Automation rules are unchanged.")) },
                confirmButton = { TextButton(enabled = !undoBusy, onClick = {
                    undoBusy = true
                    scope.launch {
                        try { toast.show(if (repository.quickEntries.undo(receipt)) undoSuccess else undoError); pendingUndo = null }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { toast.show(undoError); pendingUndo = null }
                        finally { undoBusy = false }
                    }
                }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), modifier = Modifier.testTag("confirm-quick-undo")) { Text(tr("تأیید برگرداندن", "Confirm undo")) } },
                dismissButton = { TextButton(enabled = !undoBusy, onClick = { pendingUndo = null }) { Text(tr("انصراف", "Cancel")) } })
        }

        if (showExitDialog) {
            ConfirmDialog(
                title = "خروج از برنامه",
                message = "آیا مطمئن هستید که می‌خواهید از برنامه خارج شوید؟",
                confirmLabel = "خروج",
                dismissLabel = "انصراف",
                destructive = true,
                onConfirm = {
                    showExitDialog = false
                    (context as? Activity)?.finish()
                },
                onDismiss = { showExitDialog = false },
            )
        }
    }
}

/** Full-screen panels that sit above the tab content. */
sealed interface Overlay {
    val title: String

    data class FastEntry(val kind: QuickKind = QuickKind.EXPENSE, val maintenanceType: String? = null, val editing: EntryReceipt? = null) : Overlay {
        override val title: String get() = "ثبت سریع"
    }

    data class EditService(val service: ServiceEntity) : Overlay {
        override val title: String get() = "ویرایش سرویس"
    }

    data class NewServiceOn(val date: String) : Overlay {
        override val title: String get() = "ثبت سرویس $date"
    }

    data class PersonnelDetail(val person: PersonnelEntity, val edit: Boolean = false) : Overlay {
        override val title: String get() = "اطلاعات پرسنلی"
    }

    data object Search : Overlay {
        override val title: String get() = "جستجو"
    }

    data object NotificationCenter : Overlay {
        override val title: String get() = "مرکز اعلان‌ها"
    }
}

@Composable
private fun todayLabel(): String {
    val today = remember { Jalali.todayString() }
    val weekday = remember(today) {
        Jalali.parse(today)?.let { Jalali.weekdayName(it.year, it.month, it.day) } ?: ""
    }
    return "$today  •  $weekday"
}

/* ------------------------------------------------------------------- top bar */

/**
 * 6.0.0 top bar: title, then search, the notification centre (with a count) and settings.
 * The side drawer is gone — tools have their own tab — so there is no menu button any more.
 */
@Composable
private fun AppTopBar(
    title: String, subtitle: String, privacyMode: Boolean, showBack: Boolean,
    onBack: () -> Unit, onSearch: (() -> Unit)? = null,
    attentionCount: Int = 0, urgent: Boolean = false,
    onNotifications: () -> Unit = {}, onSettings: () -> Unit = {},
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (showBack) IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("بازگشت", "Back"), modifier = Modifier.size(22.dp))
            } else Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (privacyMode) Icon(Icons.Outlined.VisibilityOff, tr("حالت حریم خصوصی", "Privacy mode"),
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 4.dp).size(18.dp))
            if (onSearch != null && !showBack) IconButton(onClick = onSearch) {
                Icon(Icons.Outlined.Search, tr("جستجو", "Search"), modifier = Modifier.size(23.dp))
            }
            if (!showBack) {
                val label = if (attentionCount > 0) tr("اعلان‌ها، $attentionCount مورد", "Notifications, $attentionCount items") else tr("اعلان‌ها", "Notifications")
                IconButton(onClick = onNotifications, modifier = Modifier.testTag("toolbar-notifications")) {
                    BadgedBox(badge = {
                        if (attentionCount > 0) Badge(containerColor = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                            contentColor = if (urgent) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onTertiary) {
                            Text(if (attentionCount > 9) "9+" else attentionCount.toString())
                        }
                    }) { Icon(Icons.Outlined.NotificationsNone, label, modifier = Modifier.size(23.dp)) }
                }
                IconButton(onClick = onSettings, modifier = Modifier.testTag("toolbar-settings")) {
                    Icon(Icons.Outlined.Settings, tr("تنظیمات", "Settings"), modifier = Modifier.size(23.dp))
                }
            }
        }
    }
}

/**
 * Material navigation bar with the approved 6.0.0 order. «ثبت» is the centre action: a filled
 * pill instead of an indicator, so it reads as "add", while still being a normal, labelled tab.
 */
@Composable
private fun AppBottomBar(selected: AppDestination, onSelect: (AppDestination) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, tonalElevation = 0.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))) {
        NavigationBar(containerColor = Color.Transparent, tonalElevation = 0.dp,
            windowInsets = WindowInsets.navigationBars, modifier = Modifier.fillMaxWidth()) {
            AppDestination.bottomBar.forEach { item ->
                val active = selected == item
                val centre = item == AppDestination.SERVICES
                val label = when {
                    centre -> tr("ثبت", "Add")
                    LocalLanguage.current == "en" -> item.englishTitle
                    else -> item.title
                }
                NavigationBarItem(selected = active, onClick = { onSelect(item) },
                    modifier = Modifier.testTag("nav-${item.name}"),
                    icon = {
                        if (centre) Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary) {
                            Icon(Icons.Outlined.Add, null, Modifier.padding(horizontal = 14.dp, vertical = 4.dp).size(24.dp))
                        } else Icon(if (active) item.selectedIcon else item.icon, null)
                    },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, overflow = TextOverflow.Ellipsis) },
                    colors = NavigationBarItemDefaults.colors(
                        indicatorColor = if (centre) Color.Transparent else MaterialTheme.colorScheme.primaryContainer,
                        selectedIconColor = if (centre) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant))
            }
        }
    }
}

/** Kept so the settings screen can describe the current theme without duplicating logic. */
fun themeLabel(settings: AppSettings): String = when (settings.themeMode) {
    AppSettings.THEME_LIGHT -> "روشن"
    AppSettings.THEME_DARK -> "تاریک"
    else -> "هماهنگ با سیستم"
}


/** A calendar quick link in flight: which tool to open, and the day it was tapped on. */
private data class QuickEntry(val tool: ToolDestination, val date: String)

/** A child of Reports, deliberately absent from the tools hub. */
private data object CompanyReportRoute
