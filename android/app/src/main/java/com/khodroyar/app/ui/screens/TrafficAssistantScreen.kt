package com.khodroyar.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkBlockedException
import com.khodroyar.app.core.net.NetworkPolicy
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.security.NeshanApiKey
import com.khodroyar.app.traffic.TrafficRepository
import com.khodroyar.app.traffic.TrafficLevel
import com.khodroyar.app.traffic.RouteStatus
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.notifications.TrafficCheckScheduler
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.appAccents
import com.khodroyar.app.notifications.TrafficSchedule
import com.khodroyar.app.traffic.TrafficCorridor
import com.khodroyar.app.traffic.TrafficRoutes
import kotlinx.coroutines.launch

private val BUILTIN_IDS = TrafficRepository.CORRIDORS.map { it.id }.toSet()

@Composable
fun TrafficAssistantScreen(repository: AppRepository, traffic: TrafficRepository = remember { TrafficRepository() }) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)

    // The saved key is never shown again or pre-filled; it stays Keystore-encrypted.
    var apiKeyDraft by remember { mutableStateOf("") }
    val policy by NetworkPolicy.state.collectAsState()
    val neshanBlock = policy.blockReason(NetService.NESHAN)
    var showKey by remember { mutableStateOf(false) }
    var keySavedMsg by remember { mutableStateOf<String?>(null) }

    // The user's route list (Room v10). null = still loading, so the empty state never flashes.
    val routeList by remember { repository.trafficRoutes() }.collectAsState(initial = null)
    val routes = routeList.orEmpty()
    var statuses by remember { mutableStateOf<Map<String, RouteStatus>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var lastUpdated by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var deleteRoute by remember { mutableStateOf<TrafficCorridor?>(null) }
    var renameRoute by remember { mutableStateOf<TrafficCorridor?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    var mapOpen by rememberSaveable { mutableStateOf(false) }
    var diagnosticsOpen by remember { mutableStateOf(false) }
    var newRouteOpen by rememberSaveable { mutableStateOf(false) }

    fun refresh() {
        if (routes.isEmpty()) return
        // Read the store directly: right after «ذخیره کلید» the collected settings may not have recomposed yet.
        val key = SettingsStore.get(context).current.neshanApiKey.trim()
        if (key.isBlank()) {
            error = "ابتدا کلید API نشان را وارد و ذخیره کنید"
            return
        }
        if (neshanBlock != null) {
            error = neshanBlock.messageFa
            return
        }
        scope.launch {
            loading = true
            error = null
            try {
                // 6.4.1: each route on its own, and the real reason (key, quota, network…) instead of a generic line.
                val results = traffic.fetchEach(key, routes)
                val ok = results.mapNotNull { (id, r) -> r.getOrNull()?.let { id to it } }.toMap()
                statuses = ok
                val failures = results.values.mapNotNull { it.exceptionOrNull() }
                if (ok.isNotEmpty()) lastUpdated = java.text.SimpleDateFormat("HH:mm", java.util.Locale("fa")).format(java.util.Date())
                if (failures.isNotEmpty()) {
                    val reason = TrafficRepository.errorMessageFa(failures.first())
                    error = if (ok.isEmpty()) reason else "${failures.size} مسیر از ${results.size} بررسی نشد: $reason"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = TrafficRepository.errorMessageFa(e)
            } finally {
                loading = false
            }
        }
    }

    // 5.9.2: no request when the screen opens; only «به‌روزرسانی»/«بررسی» reach api.neshan.org from here.
    // 6.3.0: the on-screen 15-minute loop is gone; the only automatic check is the 4-hour background job.

    if (mapOpen) {
        androidx.activity.compose.BackHandler { mapOpen = false }
        ToolHeader(subtitle = "رایگان  |  OpenStreetMap")
        // Colour = this session's result, else the last stored level (background check), else grey.
        val stored = remember(settings.trafficLastLevels) { com.khodroyar.app.traffic.TrafficLevels.parse(settings.trafficLastLevels) }
        val mapRoutes = routes.map { c ->
            com.khodroyar.app.maps.MapRoute(c.id, TrafficRoutes.split(c.title).first, c.originLat, c.originLng, c.destLat, c.destLng,
                statuses[c.id]?.level?.name ?: stored[c.id])
        }
        TrafficMapPage(routes = mapRoutes, onBack = { mapOpen = false })
        return
    }

    val hasKey = settings.neshanApiKey.isNotBlank()
    var keyPanel by remember { mutableStateOf(!hasKey) }
    var moreMenu by remember { mutableStateOf(false) }
    val toast = LocalToast.current
    /** Live traffic for one route in the Neshan app (or neshan.org): no key, no request from this app. */
    val openInNeshan = { c: TrafficCorridor ->
        val ok = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TrafficRoutes.neshanLink(c)))) }.isSuccess
        if (!ok) toast.show("برنامه یا مرورگری برای باز کردن نشان پیدا نشد")
    }
    ToolHeader(subtitle = if (routeList == null) "داده از نشان" else "${routes.size} مسیر  |  داده از نشان") {
        Box {
            IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, tr("گزینه‌های بیشتر", "More options")) }
            DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                DropdownMenuItem(text = { Text("دریافت کلید از platform.neshan.org") }, onClick = {
                    moreMenu = false
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.neshan.org/"))) }
                })
                DropdownMenuItem(text = { Text("مسیر جدید") }, leadingIcon = { Icon(Icons.Outlined.AddRoad, null) },
                    onClick = { moreMenu = false; newRouteOpen = true })
                DropdownMenuItem(text = { Text("عیب‌یابی اتصال") }, leadingIcon = { Icon(Icons.Outlined.NetworkCheck, null) },
                    modifier = Modifier.testTag("traffic-diagnostics-open"), onClick = { moreMenu = false; diagnosticsOpen = true })
                DropdownMenuItem(text = { Text("بازگردانی مسیرهای پیش‌فرض") }, leadingIcon = { Icon(Icons.Outlined.RestartAlt, null) },
                    modifier = Modifier.testTag("traffic-restore-defaults"), onClick = { moreMenu = false; confirmRestore = true })
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("traffic-list")
            .padding(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        /* ------------------------------------------- connection, notification, interval, refresh (B-11) */
        PaperCard(Modifier.testTag("traffic-connection"), contentPadding = PaddingValues(16.dp)) {
            // Tapping the key icon, title or key state opens the key panel. The «آخرین بررسی» text stays its own node.
            val togglePanel = Modifier.clickable(onClickLabel = "کلید API نشان") { keyPanel = !keyPanel }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShapeIcon(Icons.Outlined.Key, Modifier.clip(CircleShape).then(togglePanel), tone = Tone.POSITIVE, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                Column(Modifier.weight(1f)) {
                    Text("اتصال به نشان", togglePanel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (hasKey) "کلید ذخیره شده" else "کلید تنظیم نشده", togglePanel, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        lastUpdated?.let {
                            Box(Modifier.width(2.dp).height(12.dp).background(MaterialTheme.colorScheme.outlineVariant))
                            Text("آخرین بررسی $it", modifier = Modifier.testTag("traffic-last-updated"), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
                val connected = hasKey && neshanBlock == null
                TonePill(if (connected) "متصل" else "متصل نیست", tone = if (connected) Tone.POSITIVE else Tone.NEUTRAL,
                    icon = if (connected) Icons.Outlined.CheckCircle else null)
            }
            if (keyPanel) {
                Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("کلید API نشان", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (hasKey) Text(
                        "کلید از قبل با Android Keystore رمزنگاری و ذخیره شده است و دوباره نمایش داده نمی‌شود. برای تعویض، کلید جدید را وارد کنید.",
                        modifier = Modifier.testTag("traffic-key-saved"), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = apiKeyDraft,
                        onValueChange = { apiKeyDraft = it; keySavedMsg = null },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = FieldShape,
                        colors = fieldColors(),
                        label = { Text("Api-Key") },
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (showKey) "پنهان کردن کلید" else "نمایش کلید")
                            }
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            val store = SettingsStore.get(context)
                            val problem = NeshanApiKey.problemFa(apiKeyDraft)
                            val saved = problem == null && store.saveNeshanKey(apiKeyDraft)
                            keySavedMsg = when {
                                problem != null -> problem
                                !saved -> "ذخیرهٔ امن کلید ممکن نشد؛ کلید ذخیره نشد."
                                NeshanApiKey.isWebMapKey(apiKeyDraft) -> "ذخیره شد، ولی این کلید «نقشه وب» (web.) است؛ ترافیک کلید نوع «سرویس» (service.) می‌خواهد."
                                else -> "کلید رمزنگاری و ذخیره شد؛ مسیرها همین حالا با آن بررسی می‌شوند."
                            }
                            if (problem == null) apiKeyDraft = ""
                            TrafficCheckScheduler.sync(context)
                            // Test the key right away so a wrong key shows its real reason now, not after 4 hours.
                            if (saved) scope.launch {
                                kotlinx.coroutines.delay(150)
                                refresh()
                            }
                        }, enabled = apiKeyDraft.isNotBlank(), modifier = Modifier.testTag("traffic-key-save")) { Text("ذخیره کلید") }
                        if (hasKey) OutlinedButton(onClick = {
                            val store = SettingsStore.get(context)
                            keySavedMsg = if (store.clearNeshanKey()) "کلید حذف شد؛ بررسی خودکار تا ذخیرهٔ کلید جدید متوقف است." else "حذف کلید انجام نشد"
                            statuses = emptyMap()
                            // 6.4.1: the alert switch is kept; without a key the job is cancelled, and saving a new key
                            // resumes it (it used to stay off silently after re-entering the key).
                            TrafficCheckScheduler.sync(context)
                        }, modifier = Modifier.testTag("traffic-key-clear")) { Text("حذف کلید") }
                    }
                    keySavedMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShapeIcon(Icons.Outlined.NotificationsActive, tone = Tone.PRIMARY, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                Column(Modifier.weight(1f)) {
                    Text("اعلان خودکار ترافیک", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("فقط وقتی مسیری نیمه‌سنگین یا سنگین شود", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.trafficNotifyEnabled,
                    onCheckedChange = { on ->
                        repository.updateSettings { it.copy(trafficNotifyEnabled = on) }
                        TrafficCheckScheduler.sync(context)
                    },
                    enabled = hasKey,
                    thumbContent = if (settings.trafficNotifyEnabled) { { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) } } else null,
                    modifier = Modifier.testTag("traffic-notify"),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                // One fixed interval for every traffic background check (TrafficSchedule); informational, not a toggle.
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("traffic-auto")) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Icon(Icons.Outlined.Timer, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(TrafficSchedule.LABEL_FA, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                FilledTonalButton(
                    onClick = { refresh() },
                    enabled = !loading && hasKey && neshanBlock == null && routes.isNotEmpty(),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("traffic-refresh"),
                ) {
                    if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.Refresh, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (loading) "در حال بررسی…" else "به‌روزرسانی", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
            MapRuntimeRow(onOpen = { mapOpen = true })
        }
        neshanBlock?.let {
            Text(it.messageFa + " برای استفاده، آن را از «تنظیمات › اتصالات اینترنت و حریم خصوصی» روشن کنید.",
                modifier = Modifier.testTag("traffic-network-blocked"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        error?.let {
            Text(it, modifier = Modifier.testTag("traffic-error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        /* ------------------------------------------------------------------- route cards */
        if (routeList != null && routes.isEmpty()) {
            EmptyRoutesCard(onNew = { newRouteOpen = true }, onRestore = { confirmRestore = true })
        }
        routes.forEach { c ->
            Box(Modifier.testTag("traffic-route-${c.id}")) {
                RouteStatusCard(title = c.title, coverage = c.coverageFa, builtin = c.id in BUILTIN_IDS, status = statuses[c.id],
                    loading = loading && statuses[c.id] == null,
                    canCheck = !loading && hasKey && neshanBlock == null, onCheck = { refresh() },
                    menu = {
                        Box {
                            IconButton(onClick = { menuFor = c.id }, modifier = Modifier.size(36.dp).testTag("traffic-route-menu-${c.id}")) {
                                Icon(Icons.Outlined.MoreVert, tr("گزینه‌های مسیر", "Route options"), Modifier.size(20.dp))
                            }
                            DropdownMenu(expanded = menuFor == c.id, onDismissRequest = { menuFor = null }) {
                                DropdownMenuItem(text = { Text("دیدن ترافیک در نشان") }, leadingIcon = { Icon(Icons.Outlined.Traffic, null) },
                                    modifier = Modifier.testTag("traffic-route-neshan-${c.id}"), onClick = { menuFor = null; openInNeshan(c) })
                                DropdownMenuItem(text = { Text("تغییر نام") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                    modifier = Modifier.testTag("traffic-route-rename-${c.id}"), onClick = { menuFor = null; renameRoute = c })
                                DropdownMenuItem(text = { Text("حذف این مسیر", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                    modifier = Modifier.testTag("traffic-route-delete-${c.id}"), onClick = { menuFor = null; deleteRoute = c })
                            }
                        }
                    })
            }
        }

        /* ------------------------------------------------------------------- privacy */
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Shield, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Text("فقط با «به‌روزرسانی» یا «بررسی» (و بررسی خودکار هر ۴ ساعت، اگر اعلان را روشن کنید) مختصات ثابت ابتدا و انتهای مسیرهای همین فهرست به api.neshan.org ارسال می‌شود. موقعیت و GPS شما هرگز خوانده یا ارسال نمی‌شود. «دیدن ترافیک در نشان» فقط برنامهٔ نشان را با همان دو نقطه باز می‌کند.",
                    modifier = Modifier.weight(1f).testTag("traffic-privacy-note"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("مختصات مسیرها: © مشارکت‌کنندگان OpenStreetMap · ODbL",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
    }
        RoundFab(tr("مسیر جدید", "New route"), Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("traffic-new-route"),
            icon = Icons.Outlined.AddRoad) { newRouteOpen = true }
    }

    deleteRoute?.let { route ->
        val name = TrafficRoutes.split(route.title).first
        AlertDialog(
            onDismissRequest = { deleteRoute = null },
            modifier = Modifier.testTag("traffic-delete-confirm"),
            icon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("حذف «$name»؟", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text((if (route.id in BUILTIN_IDS) "این مسیر پیش‌فرض" else "این مسیر") +
                    " و آخرین نتیجه‌های آن حذف می‌شود و دیگر بررسی یا اعلان نمی‌شود.\nبا شروع دوبارهٔ برنامه برنمی‌گردد؛ فقط با «بازگردانی مسیرهای پیش‌فرض».",
                    style = MaterialTheme.typography.bodyLarge)
            },
            shape = MaterialTheme.shapes.extraLarge,
            confirmButton = {
                Button(onClick = {
                    deleteRoute = null
                    statuses = statuses - route.id
                    scope.launch {
                        val ok = repository.deleteTrafficRoute(route.id)
                        toast.show(if (ok) "«$name» حذف شد" else "حذف مسیر انجام نشد")
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    shape = FieldShape, modifier = Modifier.testTag("traffic-delete-yes")) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { deleteRoute = null }) { Text("انصراف") } },
        )
    }

    if (diagnosticsOpen) {
        TrafficDiagnosticsDialog(routes = routes, apiKey = settings.neshanApiKey, notifyOn = settings.trafficNotifyEnabled,
            onDismiss = { diagnosticsOpen = false })
    }

    if (newRouteOpen) {
        NewRouteDialog(
            onDismiss = { newRouteOpen = false },
            onSave = { name, direction, origin, destination, minutes ->
                when (val r = repository.addTrafficRoute(name, direction, origin, destination, minutes)) {
                    is TrafficRoutes.NewRoute.Ok -> {
                        newRouteOpen = false
                        toast.show("«${TrafficRoutes.split(r.entity.title).first}» اضافه شد")
                        null
                    }
                    is TrafficRoutes.NewRoute.Invalid -> r.messageFa
                }
            },
            onPreview = { o, d -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse(TrafficRoutes.neshanLink(o.first, o.second, d.first, d.second)))) } },
        )
    }

    renameRoute?.let { route ->
        var draft by remember(route.id) { mutableStateOf(TrafficRoutes.split(route.title).first) }
        val valid = TrafficRoutes.renamed(route.title, draft) != null
        AlertDialog(
            onDismissRequest = { renameRoute = null },
            modifier = Modifier.testTag("traffic-rename-dialog"),
            title = { Text("تغییر نام مسیر", style = MaterialTheme.typography.titleLarge) },
            text = {
                OutlinedTextField(draft, { draft = it.take(TrafficRoutes.MAX_TITLE) }, singleLine = true, shape = FieldShape, colors = fieldColors(),
                    label = { Text("نام مسیر") }, isError = !valid, modifier = Modifier.fillMaxWidth().testTag("traffic-rename-field"))
            },
            shape = MaterialTheme.shapes.extraLarge,
            confirmButton = {
                Button(onClick = {
                    renameRoute = null
                    scope.launch { if (!repository.renameTrafficRoute(route.id, draft)) toast.show("تغییر نام انجام نشد") }
                }, enabled = valid, shape = FieldShape, modifier = Modifier.testTag("traffic-rename-save")) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { renameRoute = null }) { Text("انصراف") } },
        )
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            modifier = Modifier.testTag("traffic-restore-confirm"),
            icon = { Icon(Icons.Outlined.RestartAlt, null) },
            title = { Text("بازگردانی مسیرهای پیش‌فرض؟", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text("مسیرهای پیش‌فرضی که حذف کرده‌اید دوباره اضافه می‌شوند. مسیرهای فعلی و نام‌هایی که تغییر داده‌اید دست نمی‌خورند.",
                    style = MaterialTheme.typography.bodyLarge)
            },
            shape = MaterialTheme.shapes.extraLarge,
            confirmButton = {
                Button(onClick = {
                    confirmRestore = false
                    scope.launch {
                        val added = repository.restoreDefaultTrafficRoutes()
                        toast.show(if (added == 0) "همهٔ مسیرهای پیش‌فرض از قبل در فهرست هستند" else "$added مسیر پیش‌فرض بازگردانی شد")
                    }
                }, shape = FieldShape, modifier = Modifier.testTag("traffic-restore-yes")) { Text("بازگردانی") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("انصراف") } },
        )
    }
}

/**
 * «مسیر جدید»: name, optional direction, the two fixed ends (typed, pasted from Neshan/Google/OSM, or tapped on the
 * free map when it is installed) and an optional normal travel time. [onSave] returns null on success or the
 * validation message. Nothing leaves the device here; «پیش‌نمایش در نشان» only opens the Neshan app.
 */
@Composable
private fun NewRouteDialog(onDismiss: () -> Unit, onSave: suspend (String, String, String, String, String) -> String?,
    onPreview: (Pair<Double, Double>, Pair<Double, Double>) -> Unit) {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var direction by rememberSaveable { mutableStateOf("") }
    var origin by rememberSaveable { mutableStateOf("") }
    var destination by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<String?>(null) } // "o" | "d"
    val mapUsable = rememberMapUsable()
    val o = TrafficRoutes.parsePoint(origin)
    val d = TrafficRoutes.parsePoint(destination)
    val distanceKm = if (o != null && d != null) TrafficRoutes.distanceMeters(o, d) / 1000 else null

    @Composable
    fun PointField(value: String, onValue: (String) -> Unit, label: String, which: String, tag: String) {
        val parsed = TrafficRoutes.parsePoint(value)
        OutlinedTextField(value, { onValue(it.take(2048)); message = null }, Modifier.fillMaxWidth().testTag(tag),
            singleLine = true, shape = FieldShape, colors = fieldColors(), label = { Text(label) },
            placeholder = { Text("32.6539, 51.6660") },
            isError = value.isNotBlank() && parsed == null,
            supportingText = {
                Text(when {
                    value.isBlank() -> if (mapUsable) "روی نقشه انتخاب کنید یا مختصات/لینک نشان را بچسبانید" else "مختصات یا لینک مکان از نشان / گوگل‌مپ را بچسبانید"
                    parsed == null -> "مختصات داخل ایران شناخته نشد"
                    else -> TrafficRoutes.format(parsed)
                }, maxLines = 2)
            },
            trailingIcon = if (mapUsable) { {
                IconButton(onClick = { picking = which }, modifier = Modifier.testTag("$tag-map")) { Icon(Icons.Outlined.Map, "انتخاب روی نقشه") }
            } } else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        modifier = Modifier.testTag("traffic-new-route-dialog"),
        icon = { Icon(Icons.Outlined.AddRoad, null) },
        title = { Text("مسیر جدید", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it.take(TrafficRoutes.MAX_TITLE); message = null }, Modifier.fillMaxWidth().testTag("traffic-new-name"),
                    singleLine = true, shape = FieldShape, colors = fieldColors(), label = { Text("نام مسیر") },
                    placeholder = { Text("مثلاً خانه تا محل کار") })
                OutlinedTextField(direction, { direction = it.take(60); message = null }, Modifier.fillMaxWidth().testTag("traffic-new-direction"),
                    singleLine = true, shape = FieldShape, colors = fieldColors(), label = { Text("جهت (اختیاری)") },
                    placeholder = { Text("خانه ← کار") })
                PointField(origin, { origin = it }, "ابتدای مسیر", "o", "traffic-new-origin")
                PointField(destination, { destination = it }, "انتهای مسیر", "d", "traffic-new-destination")
                OutlinedTextField(minutes, { minutes = it.filter { c -> c.isDigit() || c == '.' || c == '٫' }.take(5); message = null },
                    Modifier.fillMaxWidth().testTag("traffic-new-minutes"), singleLine = true, shape = FieldShape, colors = fieldColors(),
                    label = { Text("زمان عادی بدون ترافیک، دقیقه (اختیاری)") },
                    supportingText = { Text("خالی = خودکار از طول مسیری که نشان می‌دهد", maxLines = 2) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (distanceKm != null) Text(String.format(java.util.Locale("fa"), "فاصلهٔ مستقیم دو نقطه: %.1f کیلومتر", distanceKm),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (o != null && d != null) TextButton(onClick = { onPreview(o, d) }, modifier = Modifier.testTag("traffic-new-preview")) {
                    Icon(Icons.Outlined.Traffic, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("پیش‌نمایش مسیر در نشان")
                }
                message?.let { Text(it, Modifier.testTag("traffic-new-error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        shape = MaterialTheme.shapes.extraLarge,
        confirmButton = {
            Button(onClick = {
                saving = true
                scope.launch {
                    message = try { onSave(name, direction, origin, destination, minutes) } finally { saving = false }
                }
            }, enabled = !saving && name.isNotBlank() && o != null && d != null, shape = FieldShape,
                modifier = Modifier.testTag("traffic-new-save")) { Text("افزودن") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("انصراف") } },
    )

    picking?.let { which ->
        MapPointPicker(
            title = if (which == "o") "ابتدای مسیر" else "انتهای مسیر",
            start = if (which == "o") o else d,
            other = if (which == "o") d else o,
            onPicked = { p ->
                if (which == "o") origin = TrafficRoutes.format(p) else destination = TrafficRoutes.format(p)
                message = null
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

/** R3: every route deleted. The background check is cancelled until a route exists again. */
@Composable
private fun EmptyRoutesCard(onNew: () -> Unit, onRestore: () -> Unit) {
    PaperCard(Modifier.testTag("traffic-empty"), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 28.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            ShapeIcon(Icons.Outlined.WrongLocation, tone = Tone.NEUTRAL, shape = ExpressiveShapes.Cookie9, size = 56.dp)
            Text("مسیری برای بررسی نیست", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("بررسی خودکار تا وقتی مسیری اضافه نشود اجرا نمی‌شود.", Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onNew, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.AddRoad, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("مسیر جدید", maxLines = 1)
                }
                OutlinedButton(onClick = onRestore, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("traffic-empty-restore")) {
                    Icon(Icons.Outlined.RestartAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("بازگردانی پیش‌فرض‌ها", maxLines = 1)
                }
            }
        }
    }
}


@Composable
private fun RouteStatusCard(title: String, coverage: String, builtin: Boolean, status: RouteStatus?, loading: Boolean, canCheck: Boolean,
    onCheck: () -> Unit, menu: @Composable () -> Unit = {}) {
    val warning = toneColors(Tone.WARNING).content
    val color = when (status?.level) {
        TrafficLevel.SMOOTH -> appAccents.positive
        TrafficLevel.MODERATE -> warning
        TrafficLevel.HEAVY -> MaterialTheme.colorScheme.error
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val tone = when (status?.level) {
        TrafficLevel.SMOOTH -> Tone.POSITIVE
        TrafficLevel.MODERATE -> Tone.WARNING
        TrafficLevel.HEAVY -> Tone.ERROR
        null -> Tone.NEUTRAL
    }
    val (name, direction) = remember(title) { TrafficRoutes.split(title) }
    val subtitle = direction.ifBlank { coverage }
    val minutes = remember(status) { status?.detail?.let { Regex("(\\d+)\\s*دقیقه").find(it)?.groupValues?.get(1) } }
    PaperCard(contentPadding = PaddingValues(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapeIcon(Icons.Outlined.Route, tone = tone, shape = ExpressiveShapes.Clover, size = 48.dp)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2)
                val sub = listOf(subtitle, if (builtin) "پیش‌فرض" else "مسیر شما").filter { it.isNotBlank() }.joinToString("  ·  ")
                Text(sub, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            when {
                loading -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                status != null -> Column(horizontalAlignment = Alignment.End) {
                    if (minutes != null) Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(minutes, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("دقیقه", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp))
                    }
                    TonePill(status.labelFa, tone = tone)
                }
                else -> OutlinedButton(onClick = onCheck, enabled = canCheck, shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 16.dp)) {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("بررسی", fontWeight = FontWeight.Bold)
                }
            }
            menu()
        }
        if (status != null) {
            Spacer(Modifier.height(14.dp))
            // One bar for the whole corridor: Neshan's direction reply has no per-segment traffic, so none is drawn.
            Box(Modifier.fillMaxWidth().height(10.dp).background(color, RoundedCornerShape(50)))
            val ends = direction.split('←').map { it.trim() }.filter { it.isNotBlank() }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(ends.getOrNull(0).orEmpty(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text(status.detail.orEmpty().substringAfter("·").trim(), Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text(ends.getOrNull(1).orEmpty(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        } else if (!loading) {
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.HourglassEmpty, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Text("هنوز بررسی نشده", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
