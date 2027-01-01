package com.khodroyar.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.khodroyar.app.ui.nav.NavBackStack
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Tune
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
    // 7.2.0: hidden-by-default company comparison (5 taps on the Tools version line). Turning it off closes it at once.
    val companyReportVisible by remember { com.khodroyar.app.workreport.CompanyReportVisibility.flow(context) }.collectAsState()
    LaunchedEffect(companyReportVisible) { if (!companyReportVisible) companyReportOpen = false }
    var tool by remember { mutableStateOf<ToolDestination?>(null) }
    // Board 25: the open settings sub-page (null = the index); the assistant sheet asked for from settings.
    var settingsPage by rememberSaveable { mutableStateOf<String?>(null) }
    // Board 10 header: the report range subtitle and the share / filter icons, owned by ReportsScreen.
    var reportSubtitle by remember { mutableStateOf("") }
    var reportShare by remember { mutableIntStateOf(0) }
    var reportFilter by remember { mutableIntStateOf(0) }
    // 6.1.0: filters and the open type detail (R2) survive opening a record from the report.
    val reportState = rememberReportUiState()
    var historyMonth by remember { mutableIntStateOf(0) }
    var assistantSheet by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(destination) { if (destination != AppDestination.SETTINGS) settingsPage = null }
    LaunchedEffect(tool) { if (tool != ToolDestination.AI_ASSISTANT) assistantSheet = null }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    // 6.5.0: the centre «ثبت» brings Home's «ثبت سریع» (all former sheet options); holding it repeats the last service.
    var repeatLastOpen by remember { mutableStateOf(false) }
    val recentEntry by repository.quickEntries.receipt.collectAsState()
    var pendingUndo by remember { mutableStateOf<EntryReceipt?>(null) }
    var undoBusy by remember { mutableStateOf(false) }
    // Calendar quick links (fuel / repairs / expense for a given day): the tool opens
    // straight on its entry form with that date, and returns to the calendar afterwards.
    var quick by remember { mutableStateOf<QuickEntry?>(null) }
    // 6.0.0: the History tab has two views; the calendar view is what the old Calendar tab showed.
    // 6.8.0: it opens in the view pinned with a 5-second hold (default: the list).
    var historyCalendar by remember { mutableStateOf(repository.settingsNow.historyDefaultCalendar) }
    // 6.8.0 (round 16): a real back stack — «back» returns to the exact previous screen with its state.
    val navStack = remember { NavBackStack<NavSnap>() }
    val screenStates = rememberSaveableStateHolder()
    val routeKey = shellRouteKey(overlay, tool, companyReportOpen, destination)
    val stateKey = remember(routeKey) { navStack.stateKeyFor(routeKey) }
    val currentSnap = NavSnap(destination, tool, overlay, companyReportOpen, quick, historyCalendar, settingsPage, agentReturn)
    SideEffect {
        navStack.onShown(currentSnap, routeKey, stateKey)
        navStack.drainDropped().forEach { screenStates.removeState(it) }
    }
    /** Restores the previous screen (tab, tool, overlay, quick form, history view, settings page). */
    fun popScreen(): Boolean {
        val snap = navStack.pop() ?: return false
        destination = snap.destination; tool = snap.tool; overlay = snap.overlay; companyReportOpen = snap.companyReport
        quick = snap.quick; historyCalendar = snap.historyCalendar; settingsPage = snap.settingsPage; agentReturn = snap.agentReturn
        return true
    }
    /** A screen closing itself (✕, «ذخیره», «بازگشت»): back to whatever opened it, else [fallback]. */
    fun closeScreen(fallback: () -> Unit) { if (!popScreen()) fallback() }
    var exitRequested by remember { mutableStateOf(false) }
    val reportStateForBack = reportState
    /**
     * ONE back rule for the system back and the header ←: in-screen layers first (keyboard, the assistant
     * return, the report type detail, a settings sub-page), then the back stack, then the old fallbacks.
     * The exit confirmation stays the very last branch (home tab, nothing stacked).
     */
    fun goBack(fromHeader: Boolean) {
        val onTabNow = overlay == null && tool == null && !companyReportOpen
        when {
            keyboardVisible -> { focus.clearFocus(force = true); keyboard?.hide() }
            agentReturn -> { overlay = null; tool = ToolDestination.AI_ASSISTANT; agentReturn = false }
            onTabNow && destination == AppDestination.REPORTS && reportStateForBack.detail != null -> reportStateForBack.detail = null
            onTabNow && destination == AppDestination.SETTINGS && settingsPage != null -> settingsPage = null
            popScreen() -> Unit
            overlay != null -> overlay = null
            tool != null -> tool = null
            companyReportOpen -> companyReportOpen = false
            destination == AppDestination.SETTINGS -> destination = AppDestination.TOOLS
            fromHeader -> destination = AppDestination.TOOLS
            destination != AppDestination.HOME -> destination = AppDestination.HOME
            else -> exitRequested = true
        }
    }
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
            Notifications.TARGET_BACKUP -> { tool = null; destination = AppDestination.SETTINGS; settingsPage = "backup" }
            Notifications.TARGET_CALENDAR -> { tool = null; historyCalendar = true; destination = AppDestination.CALENDAR }
            else -> { tool = null; destination = AppDestination.HOME }
        }
        onLaunchHandled()
    }
    val attention by remember(repository) { repository.attentionFeed() }
        .collectAsState(initial = emptyList<com.khodroyar.app.core.analytics.AttentionItem>())
    val openTarget: (String) -> Unit = { target ->
        overlay = null; quick = null; companyReportOpen = false; agentReturn = false
        when (target) {
            Notifications.TARGET_MAINTENANCE -> tool = ToolDestination.MAINTENANCE
            Notifications.TARGET_FINANCE -> tool = ToolDestination.FINANCE
            Notifications.TARGET_INSURANCE -> tool = ToolDestination.INSURANCE
            Notifications.TARGET_BACKUP -> { tool = null; destination = AppDestination.SETTINGS; settingsPage = "backup" }
            Notifications.TARGET_SETTINGS -> { tool = null; destination = AppDestination.SETTINGS }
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
    // 6.8.0: one encrypted safety copy of the data on the first launch after an update.
    val preUpgradeDone = tr("پیش از استفاده از نسخهٔ جدید، یک پشتیبان از اطلاعات در Documents/KhodroYar/Backups گرفته شد", "A backup of your data was taken before this update")
    LaunchedEffect(Unit) {
        if (com.khodroyar.app.data.backup.AutoBackup.beforeFirstLaunchOfVersion(context)) toast.show(preUpgradeDone)
    }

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
        destination == AppDestination.SETTINGS && settingsPage != null ->
            settingsPageTitle(settingsPage, settings.language == AppSettings.LANGUAGE_EN) ?: destination.title
        else -> if (settings.language == AppSettings.LANGUAGE_EN) destination.englishTitle else destination.title
    }

    // Round 5: tool screens put their own subtitle and header actions (calendar, history, …) here.
    val toolHeader = remember { ToolHeaderState() }
    // Home «ثبت سریع»: each type opens exactly the form the old ＋ sheet opened.
    val pickQuick: (QuickAddTarget) -> Unit = { target ->
        agentReturn = false
        overlay = null
        companyReportOpen = false
        val today = Jalali.todayString()
        when (target) {
            QuickAddTarget.SERVICE -> { tool = null; destination = AppDestination.SERVICES }
            QuickAddTarget.FUEL -> { quick = QuickEntry(ToolDestination.FUEL, today); tool = ToolDestination.FUEL }
            QuickAddTarget.MAINTENANCE -> { quick = QuickEntry(ToolDestination.MAINTENANCE, today); tool = ToolDestination.MAINTENANCE }
            QuickAddTarget.PURCHASE -> { quick = QuickEntry(ToolDestination.FINANCE, today); tool = ToolDestination.FINANCE }
            QuickAddTarget.INCOME -> { quick = QuickEntry(ToolDestination.FINANCE, today, "income"); tool = ToolDestination.FINANCE }
            QuickAddTarget.INSTALLMENT -> { quick = QuickEntry(ToolDestination.FINANCE, today, "installment"); tool = ToolDestination.FINANCE }
            QuickAddTarget.LOAN -> { quick = QuickEntry(ToolDestination.FINANCE, today, "loan"); tool = ToolDestination.FINANCE }
            QuickAddTarget.INSURANCE -> { quick = QuickEntry(ToolDestination.INSURANCE, today); tool = ToolDestination.INSURANCE }
        }
    }
    CompositionLocalProvider(
        LocalLayoutDirection provides(if (settings.language == AppSettings.LANGUAGE_EN) LayoutDirection.Ltr else LayoutDirection.Rtl),
        LocalLanguage provides settings.language,
        LocalToast provides toast,
        LocalPrivacyMode provides settings.privacyMode,
        LocalToolHeader provides toolHeader,
        LocalOpenSimilarService provides { template -> overlay = Overlay.NewServiceLike(template) },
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
                            // A bottom tab is top-level navigation: the back stack starts over (back → Home).
                            navStack.reset(routeChanges = routeKey != shellRouteKey(null, null, false, picked))
                            agentReturn = false
                            if (picked == AppDestination.CALENDAR && destination != AppDestination.CALENDAR) historyCalendar = settings.historyDefaultCalendar
                            destination = picked
                            companyReportOpen = false
                            tool = null
                            overlay = null
                        },
                        // 6.5.1: «ثبت» opens the service registration form directly, as before; the other
                        // registration types stay in Home's «ثبت سریع» section.
                        onAdd = {
                            agentReturn = false; overlay = null; tool = null; quick = null; companyReportOpen = false
                            destination = AppDestination.SERVICES
                        },
                        onAddLong = { repeatLastOpen = true },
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
                    val goSettings = { agentReturn = false; overlay = null; tool = null; companyReportOpen = false; destination = AppDestination.SETTINGS }
                    // A6: the home avatar opens the profile page directly (same SettingsScreen «profile» page as before).
                    val goProfile = { agentReturn = false; overlay = null; tool = null; companyReportOpen = false
                        destination = AppDestination.SETTINGS; settingsPage = "profile" }
                    val goSearch = { overlay = Overlay.Search }
                    val goNotifications = { overlay = Overlay.NotificationCenter }
                    val onTab = overlay == null && tool == null && !companyReportOpen && !agentReturn
                    // The service form (tab and overlays) draws its own approved 1a header: ✕, title, ⋮.
                    val formOwnsHeader = (onTab && destination == AppDestination.SERVICES) ||
                        overlay is Overlay.EditService || overlay is Overlay.NewServiceOn || overlay is Overlay.NewServiceLike ||
                        // Board 29: the personnel page draws its own back / edit / ⋮ bar.
                        overlay is Overlay.PersonnelDetail ||
                        // The report type detail (R2) draws its own header: back, title, share.
                        (onTab && destination == AppDestination.REPORTS && reportState.detail != null)
                    val avatar = settings.userFirstName.trim().firstOrNull()?.toString() ?: ""
                    when {
                        assistantOpen -> Unit
                        formOwnsHeader -> Spacer(Modifier.statusBarsPadding())
                        onTab && destination == AppDestination.HOME -> HomeHeader(
                            name = settings.userFirstName.trim(), avatar = avatar, privacyMode = settings.privacyMode,
                            attentionCount = attention.size,
                            urgent = attention.any { it.level == com.khodroyar.app.core.analytics.AttentionLevel.URGENT },
                            onAvatar = goProfile, onSearch = goSearch, onNotifications = goNotifications,
                        )
                        onTab && destination != AppDestination.SETTINGS -> TabHeader(
                            title = title, subtitle = if (destination == AppDestination.REPORTS && reportSubtitle.isNotBlank()) reportSubtitle else tabSubtitle(destination), avatar = avatar, privacyMode = settings.privacyMode,
                            onAvatar = goSettings,
                            trailing = if (destination == AppDestination.CALENDAR) {
                                { HistoryViewToggle(historyCalendar, { historyCalendar = it },
                                    pinnedCalendar = settings.historyDefaultCalendar,
                                    onPin = { calendar ->
                                        // Holding the pinned view (or the list) un-pins; holding the calendar pins it.
                                        val pin = calendar && !settings.historyDefaultCalendar
                                        repository.updateSettings { it.copy(historyDefaultCalendar = pin) }
                                        historyCalendar = calendar
                                        toast.show(if (pin) "نمای تقویم پیش‌فرض تاریخچه شد؛ تا غیرفعال‌کردن با همین نما باز می‌شود"
                                            else "پیش‌فرض تقویم غیرفعال شد؛ تاریخچه با فهرست باز می‌شود")
                                    }) }
                            } else null,
                        ) {
                            if (destination == AppDestination.CALENDAR && !historyCalendar) {
                                IconButton(onClick = { historyMonth++ }, modifier = Modifier.testTag("toolbar-history-month")) {
                                    Icon(Icons.Outlined.Tune, tr("انتخاب ماه", "Choose month"), modifier = Modifier.size(22.dp))
                                }
                            }
                            if (destination == AppDestination.TOOLS) {
                                FilledTonalIconButton(onClick = goSettings, modifier = Modifier.testTag("toolbar-settings")) {
                                    Icon(Icons.Outlined.Settings, tr("تنظیمات", "Settings"), modifier = Modifier.size(22.dp))
                                }
                            }
                            if (destination == AppDestination.REPORTS) {
                                IconButton(onClick = { reportShare++ }, modifier = Modifier.testTag("toolbar-report-share")) {
                                    Icon(Icons.Outlined.IosShare, tr("اشتراک گزارش", "Share report"), modifier = Modifier.size(22.dp))
                                }
                                IconButton(onClick = { reportFilter++ }, modifier = Modifier.testTag("toolbar-report-filter")) {
                                    Icon(Icons.Outlined.Tune, tr("فیلتر نوع سرویس", "Filter by service type"), modifier = Modifier.size(22.dp))
                                }
                            }
                            if (destination != AppDestination.REPORTS) IconButton(onClick = goSearch) {
                                Icon(Icons.Outlined.Search, tr("جستجو", "Search"), modifier = Modifier.size(23.dp))
                            }
                        }
                        else -> SubPageHeader(
                            title = title,
                            subtitle = if (overlay is Overlay.NotificationCenter) tr("${attention.size} مورد نیاز به توجه", "${attention.size} items need attention")
                                else if (tool != null && overlay == null) toolHeader.subtitle else "",
                            privacyMode = settings.privacyMode,
                            onBack = {
                                if (overlay is Overlay.FastEntry && !keyboardVisible) (context as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
                                else goBack(fromHeader = true)
                            },
                        ) {
                            if (overlay is Overlay.NotificationCenter) IconButton(onClick = goSettings) {
                                Icon(Icons.Outlined.Settings, tr("تنظیمات یادآورها", "Reminder settings"), modifier = Modifier.size(22.dp))
                            }
                            if (tool != null && overlay == null) toolHeader.actions?.invoke(this)
                        }
                    }
                    AnimatedContent(
                        targetState = ShellScreen((overlay ?: tool ?: if (companyReportOpen && destination == AppDestination.REPORTS) CompanyReportRoute else destination) as Any, stateKey),
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                        label = "screen",
                        modifier = Modifier.fillMaxSize(),
                    ) { screen ->
                        val target = screen.target
                        // 6.8.0: each visit keeps its own saved UI state; returning with «back» restores it.
                        screenStates.SaveableStateProvider(screen.stateKey) {
                        when (target) {
                            /* ------------------------------------------- overlays */
                            is Overlay.FastEntry -> key(target.kind, target.maintenanceType, target.editing?.revision) {
                                QuickEntryScreen(repository, initialKind = target.kind,
                                    initialMaintenanceType = target.maintenanceType, editing = target.editing,
                                    onFullService = { date -> overlay = Overlay.NewServiceOn(date) },
                                    onDone = { closeScreen { overlay = null } })
                            }
                            is Overlay.EditService -> ServiceEntryScreen(
                                repository = repository,
                                initialDate = target.service.date,
                                editing = target.service,
                                onDone = { closeScreen { overlay = null } },
                                onClose = { closeScreen { overlay = null } },
                            )
                            is Overlay.NewServiceOn -> ServiceEntryScreen(
                                repository = repository,
                                initialDate = target.date,
                                editing = null,
                                onDone = { closeScreen { overlay = null } },
                                onClose = { closeScreen { overlay = null } },
                            )
                            is Overlay.NewServiceLike -> ServiceEntryScreen(
                                repository = repository,
                                initialDate = Jalali.todayString(),
                                editing = null,
                                onDone = { closeScreen { overlay = null } },
                                onClose = { closeScreen { overlay = null } },
                                template = target.template,
                            )
                            is Overlay.PersonnelDetail -> PersonnelDetailScreen(
                                repository = repository,
                                personnelId = target.person.id,
                                startEditing = target.edit,
                                onBack = { closeScreen { overlay = null } },
                                onEditService = { service -> overlay = Overlay.EditService(service) },
                            )
                            is Overlay.Odometer -> OdometerScreen(
                                repository = repository,
                                onOpenMaintenance = { overlay = null; tool = ToolDestination.MAINTENANCE },
                                onDone = { closeScreen { overlay = null } },
                            )
                            is Overlay.NotificationCenter -> NotificationCenterScreen(
                                items = attention,
                                onOpen = { item -> openTarget(item.target) },
                            )
                            is Overlay.Search -> SearchScreen(
                                repository = repository,
                                onEditService = { overlay = Overlay.EditService(it) },
                                onOpenTool = { t -> overlay = null; quick = null; tool = t },
                                onOpenPerson = { person -> overlay = Overlay.PersonnelDetail(person) },
                                onClose = { closeScreen { overlay = null } },
                            )

                            /* ---------------------------------------------- tools */
                            CompanyReportRoute -> WorkReportScreen(onOpenOfflineReader = { companyReportOpen = false; tool = ToolDestination.VISION_REPORT })
                            ToolDestination.FUEL -> FuelScreen(
                                repository,
                                quickDate = quick?.takeIf { it.tool == ToolDestination.FUEL }?.date,
                                onQuickDone = { closeScreen { quick = null; tool = null } },
                            )
                            ToolDestination.FINANCE -> key(quick) { FinanceScreen(
                                repository,
                                quickDate = quick?.takeIf { it.tool == ToolDestination.FINANCE && it.action.isEmpty() }?.date,
                                onQuickDone = { closeScreen { quick = null; tool = null } },
                                quickAction = quick?.takeIf { it.tool == ToolDestination.FINANCE }?.action?.ifEmpty { null },
                            ) }
                            ToolDestination.MAINTENANCE -> MaintenanceScreen(
                                repository,
                                quickDate = quick?.takeIf { it.tool == ToolDestination.MAINTENANCE }?.date,
                                onQuickDone = { closeScreen { quick = null; tool = null } },
                            )
                            ToolDestination.RATES -> RatesScreen(repository)
                            ToolDestination.INSURANCE -> key(quick) { InsuranceScreen(repository, openForm = quick?.tool == ToolDestination.INSURANCE) }
                            ToolDestination.TRAFFIC -> TrafficAssistantScreen(repository)
                            ToolDestination.VISION_REPORT -> VisionReportScreen()
                            ToolDestination.AI_ASSISTANT -> AiAssistantScreen(initialSheet = assistantSheet, onBack = { agentReturn = false; closeScreen { tool = null } }, onNavigate = { section ->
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
                                    AgentSection.WORK_REPORT -> { tool = null; destination = AppDestination.REPORTS; companyReportOpen = companyReportVisible }
                                    AgentSection.VISION_READER -> tool = ToolDestination.VISION_REPORT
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
                                onOpenOdometer = { overlay = Overlay.Odometer },
                                onOpenAssistant = { agentReturn = false; tool = ToolDestination.AI_ASSISTANT },
                                onOpenFuel = { tool = ToolDestination.FUEL },
                                attention = attention,
                                onOpenAttention = { item -> openTarget(item.target) },
                                onOpenNotifications = { overlay = Overlay.NotificationCenter },
                                onOpenFinance = { tool = ToolDestination.FINANCE },
                                onOpenSettings = { destination = AppDestination.SETTINGS },
                                onQuickPick = pickQuick,
                                focusQuick = false,
                                onQuickFocused = {},
                            )
                            AppDestination.SERVICES -> ServicesScreen(repository, onClose = { closeScreen { destination = AppDestination.HOME } })
                            AppDestination.TOOLS -> ToolsHubScreen(
                                activeTool = tool,
                                attentionCount = attention.size,
                                onPick = { picked -> agentReturn = false; quick = null; overlay = null; tool = picked },
                                onQuickAdd = { overlay = Overlay.FastEntry() },
                                onCalendar = { historyCalendar = true; destination = AppDestination.CALENDAR },
                                onNotifications = { overlay = Overlay.NotificationCenter },
                                onSearch = { overlay = Overlay.Search },
                                onSettings = { destination = AppDestination.SETTINGS },
                                repository = repository,
                                settings = settings,
                                attention = attention,
                                onBackup = { destination = AppDestination.SETTINGS; settingsPage = "backup" },
                                onCompanyReport = { agentReturn = false; quick = null; overlay = null; tool = null; destination = AppDestination.REPORTS; companyReportOpen = true },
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
                                monthRequests = historyMonth,
                            )
                            AppDestination.REPORTS -> ReportsScreen(repository, onOpenService = { overlay = Overlay.EditService(it) }, onWorkReport = { companyReportOpen = true }, showWorkReport = companyReportVisible,
                                onHeader = { reportSubtitle = it }, shareRequests = reportShare, filterRequests = reportFilter, state = reportState,
                                onOpenProfile = { destination = AppDestination.SETTINGS; settingsPage = "profile" })
                            AppDestination.SETTINGS -> SettingsScreen(repository, settings, onToggleTheme,
                                page = settingsPage, onPage = { settingsPage = it },
                                onOpenTool = { tool = it },
                                onOpenAssistant = { sheet -> assistantSheet = sheet; tool = ToolDestination.AI_ASSISTANT })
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
                                onOpenOdometer = { overlay = Overlay.Odometer },
                                onOpenAssistant = { agentReturn = false; tool = ToolDestination.AI_ASSISTANT },
                                onOpenFuel = { tool = ToolDestination.FUEL },
                                attention = attention,
                                onOpenAttention = { item -> openTarget(item.target) },
                                onOpenNotifications = { overlay = Overlay.NotificationCenter },
                                onOpenFinance = { tool = ToolDestination.FINANCE },
                                onOpenSettings = { destination = AppDestination.SETTINGS },
                                onQuickPick = pickQuick,
                                focusQuick = false,
                                onQuickFocused = {},
                            )
                        }
                        }
                    }
                }
            }

        /*
         * ONE back handler for the whole app, so the exit confirmation can never fire
         * while the user is merely navigating: it is the last branch, reached only when
         * nothing is open and we are already on the home tab.
         */
        if (repeatLastOpen) RepeatLastServiceDialog(repository, onDismiss = { repeatLastOpen = false })
        BackHandler(enabled = overlay !is Overlay.FastEntry) { goBack(fromHeader = false) }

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

        if (exitRequested) {
            ConfirmDialog(
                title = "خروج از برنامه",
                message = "آیا مطمئن هستید که می‌خواهید از برنامه خارج شوید؟",
                confirmLabel = "خروج",
                dismissLabel = "انصراف",
                destructive = true,
                onConfirm = {
                    exitRequested = false
                    (context as? Activity)?.finish()
                },
                onDismiss = { exitRequested = false },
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

    /** Board 08 «ثبت مشابه»: a new service pre-filled from [template]. */
    data class NewServiceLike(val template: ServiceEntity) : Overlay {
        override val title: String get() = "ثبت مشابه"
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

    /** 6.8.0: the Home km chip's page — the current odometer, editable; used everywhere in the app. */
    data object Odometer : Overlay {
        override val title: String get() = "کیلومترشمار"
    }
}

/** 6.8.0: one shell screen as the back stack remembers it (everything needed to show it again). */
private data class NavSnap(
    val destination: AppDestination,
    val tool: ToolDestination?,
    val overlay: Overlay?,
    val companyReport: Boolean,
    val quick: QuickEntry?,
    val historyCalendar: Boolean,
    val settingsPage: String?,
    val agentReturn: Boolean,
)

/** The AnimatedContent target: the screen plus the key of its saved UI state. */
private data class ShellScreen(val target: Any, val stateKey: String)

/** A stable string per screen (record screens include the record id), used by the back stack. */
private fun shellRouteKey(overlay: Overlay?, tool: ToolDestination?, companyReport: Boolean, destination: AppDestination): String = when {
    overlay != null -> when (overlay) {
        is Overlay.FastEntry -> "fast:${overlay.kind.name}:${overlay.maintenanceType.orEmpty()}:${overlay.editing?.revision ?: ""}"
        is Overlay.EditService -> "edit:${overlay.service.id}"
        is Overlay.NewServiceOn -> "new:${overlay.date}"
        is Overlay.NewServiceLike -> "like:${overlay.template.id}"
        is Overlay.PersonnelDetail -> "person:${overlay.person.id}:${overlay.edit}"
        Overlay.Search -> "search"
        Overlay.NotificationCenter -> "notifications"
        Overlay.Odometer -> "odometer"
    }
    tool != null -> "tool:${tool.name}"
    companyReport && destination == AppDestination.REPORTS -> "company-report"
    else -> "tab:${destination.name}"
}


/* ------------------------------------------------------------------ headers */

/**
 * Big round A6: the minimal user avatar — a thin primary ring around a soft tonal disc with the user's
 * initial, or a two-stroke head-and-shoulders mark (drawn, not an icon font) when no name is set.
 * On the home header it opens the profile page; on the other tab headers it still opens settings.
 */
@Composable
private fun AvatarButton(letter: String, onClick: () -> Unit, label: String = tr("نمایه و تنظیمات", "Profile and settings")) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .clickable(onClickLabel = label, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("user-avatar"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(40.dp).border(1.5.dp, scheme.primary.copy(alpha = 0.55f), CircleShape).padding(3.dp)
                .clip(CircleShape).background(scheme.primaryContainer.copy(alpha = 0.65f)),
            contentAlignment = Alignment.Center,
        ) {
            // 8.0.0: the driver picture chosen on the profile page, when there is one.
            val avatarId = com.khodroyar.app.data.prefs.SettingsStore.get(androidx.compose.ui.platform.LocalContext.current).state.collectAsState().value.avatarId
            val picture = PROFILE_AVATARS.getOrNull(avatarId - 1)
            if (picture != null) androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(picture), null, Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else if (letter.isNotBlank()) Text(letter, color = scheme.onPrimaryContainer,
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            else {
                val ink = scheme.onPrimaryContainer
                androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
                    val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = size.minDimension * 0.11f,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    val w = size.width; val h = size.height
                    drawCircle(ink, radius = w * 0.2f, center = androidx.compose.ui.geometry.Offset(w / 2f, h * 0.32f), style = stroke)
                    drawArc(ink, startAngle = 200f, sweepAngle = 140f, useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(w * 0.14f, h * 0.62f),
                        size = androidx.compose.ui.geometry.Size(w * 0.72f, h * 0.62f), style = stroke)
                }
            }
        }
    }
}

@Composable
private fun PrivacyMark(privacyMode: Boolean) {
    if (privacyMode) Icon(Icons.Outlined.VisibilityOff, tr("حالت حریم خصوصی", "Privacy mode"),
        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 6.dp).size(18.dp))
}

@Composable
private fun homeDateLabel(): String {
    val today = remember { Jalali.todayString() }
    return remember(today) {
        val d = Jalali.parse(today) ?: return@remember today
        "${Jalali.weekdayName(d.year, d.month, d.day)} ${d.day} ${Jalali.monthName(d.month)} ${d.year}"
    }
}

@Composable
private fun tabSubtitle(destination: AppDestination): String {
    val today = remember { Jalali.todayString() }
    val d = remember(today) { Jalali.parse(today) }
    val month = d?.let { "${Jalali.monthName(it.month)} ${it.year}" } ?: ""
    return when (destination) {
        AppDestination.CALENDAR -> tr("همهٔ ثبت‌ها در یک جا  |  $month", "Every record in one place  |  $month")
        AppDestination.REPORTS -> d?.let { tr("1 تا ${it.day} ${Jalali.monthName(it.month)} ${it.year}", "1–${it.day} ${Jalali.monthName(it.month)} ${it.year}") } ?: ""
        AppDestination.TOOLS -> tr("همهٔ بخش‌های خودرویار، با خلاصهٔ زنده", "Every part of KhodroYar, with a live summary")
        else -> ""
    }
}

/** Board 01 header: avatar, «سلام، علی» with today's date, search and the notification centre. */
@Composable
private fun HomeHeader(
    name: String, avatar: String, privacyMode: Boolean, attentionCount: Int, urgent: Boolean,
    onAvatar: () -> Unit, onSearch: () -> Unit, onNotifications: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).statusBarsPadding()
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AvatarButton(avatar, onAvatar, label = tr("نمایهٔ کاربری", "Your profile"))
        Column(Modifier.weight(1f)) {
            Text(if (name.isNotBlank()) tr("سلام، $name", "Hi, $name") else tr("سلام، خوش آمدید", "Welcome back"),
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp, lineHeight = 30.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(homeDateLabel(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PrivacyMark(privacyMode)
        Row {
            IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, tr("جستجو", "Search"), modifier = Modifier.size(24.dp)) }
            NotificationsButton(attentionCount, urgent, onNotifications)
        }
    }
}

@Composable
private fun NotificationsButton(attentionCount: Int, urgent: Boolean, onClick: () -> Unit) {
    val label = if (attentionCount > 0) tr("اعلان‌ها، $attentionCount مورد", "Notifications, $attentionCount items") else tr("اعلان‌ها", "Notifications")
    IconButton(onClick = onClick, modifier = Modifier.testTag("toolbar-notifications")) {
        BadgedBox(badge = {
            if (attentionCount > 0) Badge(containerColor = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                contentColor = if (urgent) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onTertiary) {
                Text(if (attentionCount > 9) "9+" else attentionCount.toString())
            }
        }) { Icon(Icons.Outlined.NotificationsNone, label, modifier = Modifier.size(24.dp)) }
    }
}

/** Boards 06/10/12: avatar and actions on one row, then the large title and a one-line subtitle. */
@Composable
private fun TabHeader(
    title: String, subtitle: String, avatar: String, privacyMode: Boolean, onAvatar: () -> Unit,
    /** Shown at the end of the title block (board 06: the list / calendar toggle). */
    trailing: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).statusBarsPadding()
        .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AvatarButton(avatar, onAvatar)
            Spacer(Modifier.weight(1f))
            PrivacyMark(privacyMode)
            actions()
        }
        if (trailing == null) LargeTitle(title, subtitle)
        else Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) { LargeTitle(title, subtitle) }
            Box(Modifier.padding(bottom = 2.dp)) { trailing() }
        }
    }
}

/** Sub-pages (tools, overlays, settings): tonal back button, optional actions, then the large title. */
@Composable
private fun SubPageHeader(
    title: String, subtitle: String, privacyMode: Boolean, onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).statusBarsPadding()
        .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = onBack, colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface)) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("بازگشت", "Back"), modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.weight(1f))
            PrivacyMark(privacyMode)
            actions()
        }
        Column(Modifier.padding(start = 4.dp)) { LargeTitle(title, subtitle, size = 28) }
    }
}

@Composable
private fun LargeTitle(title: String, subtitle: String, size: Int = 30) {
    Text(title, Modifier.padding(top = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.headlineLarge.copy(fontSize = size.sp, lineHeight = (size + 12).sp),
        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 20.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/* --------------------------------------------------------------- bottom bar */

/**
 * Round-4 navigation. Light (Indigo Paper): a flat bar whose centre «+ ثبت» is a filled pill.
 * Dark (Petrol Night): a floating pill whose centre is a cookie-shaped "+" without a label.
 * Every item is a real, labelled, selectable tab (`nav-<NAME>`), so TalkBack and tests see the same thing.
 */
@Composable
private fun AppBottomBar(selected: AppDestination, onSelect: (AppDestination) -> Unit, onAdd: () -> Unit, onAddLong: () -> Unit) {
    val dark = LocalDarkTheme.current
    val row: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier, verticalAlignment = if (dark) Alignment.CenterVertically else Alignment.Top) {
            AppDestination.bottomBar.forEach { item ->
                if (item == AppDestination.SERVICES) NavItem(item, selected == item, dark, Modifier.weight(1f), onLongClick = onAddLong, onClick = onAdd)
                else NavItem(item, selected == item, dark, Modifier.weight(1f)) { onSelect(item) }
            }
        }
    }
    if (dark) {
        Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = 14.dp, top = 6.dp)) {
            Surface(shape = RoundedCornerShape(34.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 12.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 6.dp))
            }
        }
    } else {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 8.dp))
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NavItem(item: AppDestination, active: Boolean, dark: Boolean, modifier: Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val centre = item == AppDestination.SERVICES
    val label = when {
        centre -> tr("ثبت", "Add")
        LocalLanguage.current == "en" -> item.englishTitle
        else -> item.title
    }
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.testTag("nav-${item.name}")
            .then(if (onLongClick != null) Modifier.combinedClickable(onClickLabel = label, onLongClickLabel = tr("تکرار آخرین سرویس", "Repeat last trip"),
                role = androidx.compose.ui.semantics.Role.Button, onLongClick = onLongClick, onClick = onClick)
            else Modifier.selectable(selected = active, onClick = onClick, role = androidx.compose.ui.semantics.Role.Tab))
            .then(if (centre && dark) Modifier.semantics { contentDescription = label } else Modifier)
            .heightIn(min = 52.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        when {
            centre && dark -> Box(Modifier.size(54.dp).clip(com.khodroyar.app.ui.components.ExpressiveShapes.Cookie9).background(colors.primary),
                contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Add, null, tint = colors.onPrimary, modifier = Modifier.size(28.dp)) }
            centre -> Box(Modifier.size(width = 54.dp, height = 30.dp).clip(RoundedCornerShape(12.dp)).background(colors.primary),
                contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Add, null, tint = colors.onPrimary, modifier = Modifier.size(24.dp)) }
            else -> Box(Modifier.size(width = 54.dp, height = 30.dp).clip(RoundedCornerShape(15.dp))
                .background(if (active) colors.primaryContainer else Color.Transparent), contentAlignment = Alignment.Center) {
                Icon(if (active) item.selectedIcon else item.icon, null, modifier = Modifier.size(24.dp),
                    tint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
        }
        if (!(centre && dark)) Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, color = if (active) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Kept so the settings screen can describe the current theme without duplicating logic. */
fun themeLabel(settings: AppSettings): String = when (settings.themeMode) {
    AppSettings.THEME_LIGHT -> "روشن"
    AppSettings.THEME_DARK -> "تاریک"
    else -> "هماهنگ با سیستم"
}


/** A calendar quick link in flight: which tool to open, and the day it was tapped on. */
private data class QuickEntry(val tool: ToolDestination, val date: String, val action: String = "")

/** A child of Reports, deliberately absent from the tools hub. */
private data object CompanyReportRoute
