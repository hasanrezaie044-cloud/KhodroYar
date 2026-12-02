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
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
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

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("traffic-list").padding(AppDimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("اصفهان و مسیرهای مبارکه", style = MaterialTheme.typography.titleMedium)
        Text("وضعیت، برآورد زمان مسیر در جهت مشخص‌شده است؛ نه ترافیک تک‌تک نقاط.", style = MaterialTheme.typography.bodySmall)
        Text("فقط با دکمهٔ «بروزرسانی» (یا تازه‌سازی خودکاری که خودتان روشن کنید) مختصات ثابت ابتدا و انتهای مسیرها به api.neshan.org فرستاده می‌شود؛ موقعیت و GPS شما هرگز خوانده یا ارسال نمی‌شود.",
            modifier = Modifier.testTag("traffic-privacy-note"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        neshanBlock?.let {
            Text(it.messageFa + " برای استفاده، آن را از «تنظیمات › اتصالات اینترنت و حریم خصوصی» روشن کنید.",
                modifier = Modifier.testTag("traffic-network-blocked"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Collapsible(title = "اتصال به نشان", summary = if (settings.neshanApiKey.isBlank()) "کلید تنظیم نشده" else "کلید ذخیره شده",
            initiallyExpanded = settings.neshanApiKey.isBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("کلید API نشان", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (settings.neshanApiKey.isNotBlank()) Text(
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
                    if (settings.neshanApiKey.isNotBlank()) OutlinedButton(onClick = {
                        val store = SettingsStore.get(context)
                        keySavedMsg = if (store.clearNeshanKey()) "کلید حذف شد" else "حذف کلید انجام نشد"
                        statuses = emptyMap(); autoRefresh = false
                        if (settings.trafficNotifyEnabled) repository.updateSettings { it.copy(trafficNotifyEnabled = false) }
                        TrafficCheckScheduler.sync(context)
                    }, modifier = Modifier.testTag("traffic-key-clear")) { Text("حذف کلید") }
                }
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.neshan.org/"))) }
                }) { Text("دریافت کلید از platform.neshan.org") }
                keySavedMsg?.let {
                    Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                }
            }
        }


        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("اعلان خودکار ترافیک", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
                Switch(
                    checked = settings.trafficNotifyEnabled,
                    onCheckedChange = { on ->
                        repository.updateSettings { it.copy(trafficNotifyEnabled = on) }
                        TrafficCheckScheduler.sync(context)
                    },
                    enabled = settings.neshanApiKey.isNotBlank(),
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { refresh() },
                enabled = !loading && settings.neshanApiKey.isNotBlank() && neshanBlock == null,
                modifier = Modifier.weight(1f).testTag("traffic-refresh"),
            ) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                } else {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (loading) "در حال بررسی…" else "بروزرسانی")
            }
            FilterChip(
                selected = autoRefresh,
                onClick = { autoRefresh = !autoRefresh; if (autoRefresh) refresh() },
                enabled = settings.neshanApiKey.isNotBlank() && neshanBlock == null,
                label = { Text("خودکار ۱۵ دقیقه") },
            )
        }

        lastUpdated?.let {
            Text("آخرین بروزرسانی: $it", modifier = Modifier.testTag("traffic-last-updated"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        error?.let {
            Text(it, modifier = Modifier.testTag("traffic-error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        CORRIDORS.forEach { c ->
            Box(Modifier.testTag("traffic-route-${c.id}")) {
                RouteStatusCard(title = c.title, coverage = c.coverageFa, status = statuses[c.id], loading = loading && statuses[c.id] == null)
            }
        }

        Text("مختصات مسیرهای جدید: © مشارکت‌کنندگان OpenStreetMap · ODbL", style = MaterialTheme.typography.labelSmall)
        OutlinedButton(
            onClick = {
                val c = CORRIDORS[1]
                val uri = Uri.parse(
                    "https://neshan.org/maps/routing/car/origin/${c.originLat},${c.originLng}/destination/${c.destLat},${c.destLng}"
                )
                context.startActivity(Intent(Intent.ACTION_VIEW, uri))
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("باز کردن مسیر ذوب‌آهن در نشان")
        }
    }
}

@Composable
private fun RouteStatusCard(title: String, coverage: String, status: RouteStatus?, loading: Boolean) {
    val color = when (status?.level) {
        TrafficLevel.SMOOTH -> appAccents.positive
        TrafficLevel.MODERATE -> MaterialTheme.colorScheme.tertiary
        TrafficLevel.HEAVY -> MaterialTheme.colorScheme.error
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    SurfaceCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconBadge(Icons.Outlined.DirectionsCar, tint = color)
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        }
        if (coverage.isNotBlank()) Text(coverage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        when {
            loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            status != null -> {
                StatusPill(status.labelFa, color = color)
                status.detail?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            else -> Text("هنوز بررسی نشده", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
