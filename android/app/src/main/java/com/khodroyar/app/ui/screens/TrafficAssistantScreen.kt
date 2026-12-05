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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

private val CORRIDORS = TrafficRepository.CORRIDORS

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

    var statuses by remember { mutableStateOf<Map<String, RouteStatus>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var lastUpdated by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var autoRefresh by remember { mutableStateOf(false) }

    fun refresh() {
        val key = settings.neshanApiKey.trim()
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
                statuses = traffic.fetch(key).statuses
                lastUpdated = java.text.SimpleDateFormat("HH:mm", java.util.Locale("fa")).format(java.util.Date())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: NetworkBlockedException) {
                error = e.reason.messageFa
            } catch (_: Exception) {
                error = "دریافت وضعیت معتبر مسیر انجام نشد؛ اینترنت و کلید نشان را بررسی کنید."
            } finally {
                loading = false
            }
        }
    }

    // 5.9.2: no request when the screen opens; only the refresh button or the user's own
    // auto-refresh switch reaches api.neshan.org.
    LaunchedEffect(autoRefresh, settings.neshanApiKey, neshanBlock) {
        if (neshanBlock != null) autoRefresh = false
        while (autoRefresh && settings.neshanApiKey.isNotBlank()) {
            delay(TimeUnit.MINUTES.toMillis(15))
            if (autoRefresh) refresh()
        }
    }

    val hasKey = settings.neshanApiKey.isNotBlank()
    var keyPanel by remember { mutableStateOf(!hasKey) }
    var moreMenu by remember { mutableStateOf(false) }
    val soon = tr("به‌زودی", "Coming soon")
    val toast = LocalToast.current
    val openZobahan = {
        val c = CORRIDORS[1]
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://neshan.org/maps/routing/car/origin/${c.originLat},${c.originLng}/destination/${c.destLat},${c.destLng}")))
        }
        Unit
    }
    ToolHeader(subtitle = "مسیرهای ثابت شما  |  داده از نشان") {
        Box {
            IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, tr("گزینه‌های بیشتر", "More options")) }
            DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                DropdownMenuItem(text = { Text("دریافت کلید از platform.neshan.org") }, onClick = {
                    moreMenu = false
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.neshan.org/"))) }
                })
                DropdownMenuItem(text = { Text("باز کردن مسیر ذوب‌آهن در نشان") }, onClick = { moreMenu = false; openZobahan() })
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
                            keySavedMsg = when {
                                NeshanApiKey.normalize(apiKeyDraft) == null -> "کلید معتبر نیست (بدون فاصله، حداقل ۸ نویسه)."
                                store.saveNeshanKey(apiKeyDraft) -> "کلید رمزنگاری و ذخیره شد"
                                else -> "ذخیرهٔ امن کلید ممکن نشد؛ کلید ذخیره نشد."
                            }
                            apiKeyDraft = ""
                            TrafficCheckScheduler.sync(context)
                        }, enabled = apiKeyDraft.isNotBlank(), modifier = Modifier.testTag("traffic-key-save")) { Text("ذخیره کلید") }
                        if (hasKey) OutlinedButton(onClick = {
                            val store = SettingsStore.get(context)
                            keySavedMsg = if (store.clearNeshanKey()) "کلید حذف شد" else "حذف کلید انجام نشد"
                            statuses = emptyMap(); autoRefresh = false
                            if (settings.trafficNotifyEnabled) repository.updateSettings { it.copy(trafficNotifyEnabled = false) }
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
                    Text("وقتی وضعیت مسیرها تغییر کند", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                // The background check runs every 15 minutes (fixed); this also turns the on-screen auto refresh on/off.
                OutlinedButton(
                    onClick = { autoRefresh = !autoRefresh; if (autoRefresh) refresh() },
                    enabled = hasKey && neshanBlock == null,
                    shape = RoundedCornerShape(50),
                    colors = if (autoRefresh) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ButtonDefaults.outlinedButtonColors(),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("traffic-auto"),
                ) {
                    Icon(Icons.Outlined.Timer, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                    Text("هر ۱۵ دقیقه", fontWeight = FontWeight.Bold, maxLines = 1)
                    if (autoRefresh) { Spacer(Modifier.width(6.dp)); Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) }
                }
                FilledTonalButton(
                    onClick = { refresh() },
                    enabled = !loading && hasKey && neshanBlock == null,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("traffic-refresh"),
                ) {
                    if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.Refresh, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (loading) "در حال بررسی…" else "به‌روزرسانی", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        neshanBlock?.let {
            Text(it.messageFa + " برای استفاده، آن را از «تنظیمات › اتصالات اینترنت و حریم خصوصی» روشن کنید.",
                modifier = Modifier.testTag("traffic-network-blocked"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        error?.let {
            Text(it, modifier = Modifier.testTag("traffic-error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        /* ------------------------------------------------------------------- route cards */
        CORRIDORS.forEach { c ->
            Box(Modifier.testTag("traffic-route-${c.id}")) {
                RouteStatusCard(title = c.title, coverage = c.coverageFa, status = statuses[c.id], loading = loading && statuses[c.id] == null,
                    canCheck = !loading && hasKey && neshanBlock == null, onCheck = { refresh() })
            }
        }

        /* ------------------------------------------------------------------- privacy */
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Shield, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Text("فقط با «به‌روزرسانی» یا «بررسی» (یا تازه‌سازی خودکاری که خودتان روشن کنید) مختصات ثابت ابتدا و انتهای مسیرها به api.neshan.org ارسال می‌شود. موقعیت و GPS شما هرگز خوانده یا ارسال نمی‌شود.",
                    modifier = Modifier.weight(1f).testTag("traffic-privacy-note"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("وضعیت، برآورد زمان کل مسیر در جهت مشخص‌شده است؛ نه ترافیک تک‌تک نقاط. مختصات مسیرهای جدید: © مشارکت‌کنندگان OpenStreetMap · ODbL",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
    }
        RoundFab(tr("مسیر جدید", "New route"), Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("traffic-new-route"),
            icon = Icons.Outlined.AddRoad) { toast.show(soon) }
    }
}

/** Splits «اتوبان اصفهان–شیراز (مبارکه ← اصفهان)» into the name and its direction. */
private fun splitTitle(title: String): Pair<String, String> {
    val open = title.indexOf('(')
    return if (open > 0 && title.endsWith(")")) title.substring(0, open).trim() to title.substring(open + 1, title.length - 1).trim()
    else title to ""
}

@Composable
private fun RouteStatusCard(title: String, coverage: String, status: RouteStatus?, loading: Boolean, canCheck: Boolean, onCheck: () -> Unit) {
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
    val (name, direction) = remember(title) { splitTitle(title) }
    val subtitle = direction.ifBlank { coverage }
    val minutes = remember(status) { status?.detail?.let { Regex("(\\d+)\\s*دقیقه").find(it)?.groupValues?.get(1) } }
    PaperCard(contentPadding = PaddingValues(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapeIcon(Icons.Outlined.Route, tone = tone, shape = ExpressiveShapes.Clover, size = 48.dp)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2)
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
