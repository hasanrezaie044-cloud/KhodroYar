package com.khodroyar.app.ui.screens

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khodroyar.app.ai.AiMode
import com.khodroyar.app.ai.AiSettingsStore
import com.khodroyar.app.ai.FastOcrApiKeyStore
import com.khodroyar.app.ai.OpenRouterApiKeyStore
import com.khodroyar.app.ai.ProviderApiKeyStore
import com.khodroyar.app.core.net.NetEvent
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkPolicy
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.update.BazaarAutoCheck
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Whether the user has set the service up (key saved / feature on). Read locally; never sent anywhere. */
private fun configured(context: Context, service: NetService, settings: AppSettings): Boolean = runCatching {
    when (service) {
        NetService.GROQ -> !ProviderApiKeyStore(context, AiMode.GROQ).read().isNullOrBlank()
        NetService.OPENROUTER -> !OpenRouterApiKeyStore(context).read().isNullOrBlank()
        NetService.OPENROUTER_MODEL_REFRESH -> AiSettingsStore(context).load().let { it.enabled && it.mode == AiMode.OPENROUTER && it.consented }
        NetService.FASTOCR -> FastOcrApiKeyStore(context).key() != null
        NetService.NESHAN -> settings.neshanApiKey.isNotBlank()
        NetService.NESHAN_BACKGROUND -> settings.neshanApiKey.isNotBlank()
        NetService.VISION_MODEL -> com.khodroyar.app.vision.VisionModelStore(context).allReady()
        NetService.UVDOC_MODEL -> com.khodroyar.app.scanner.dewarp.UvDocModel.installed(context)
    }
}.getOrDefault(false)

private fun time(at: Long): String = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(at))

private fun clock(at: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(at))

/**
 * Board 28 «اتصالات اینترنت»: the global Privacy Mode card with what the app never does, one compact row per
 * service with its host and switch (tap a row for purpose, data, status and history), and the latest
 * connections with allowed / blocked. Rendered as Settings list items.
 */
fun LazyListScope.networkPrivacyItems(settings: AppSettings) {
    item { NetworkPrivacyHeader() }
    item { NetSectionTitle("سرویس‌های مجاز") }
    NetService.entries.forEach { service -> item(key = "net-${service.id}") { NetworkServiceCard(service, settings) } }
    item(key = "net-bazaar") { BazaarRow() }
    item { RecentConnections() }
}

@Composable
private fun NetSectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, start = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetworkPrivacyHeader() {
    val state by NetworkPolicy.state.collectAsState()
    val scheme = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = scheme.surfaceContainerLowest,
        border = BorderStroke(1.5.dp, scheme.secondary.copy(alpha = 0.55f)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth().testTag("privacy-mode-row"), verticalAlignment = Alignment.CenterVertically) {
                ShapeIcon(Icons.Outlined.Shield, tone = Tone.POSITIVE, size = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("حالت حریم خصوصی", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (state.privacyMode) "روشن: همهٔ اتصال‌ها قطع است" else "با روشن کردن، همهٔ اتصال‌ها قطع می‌شود",
                        style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                }
                Switch(checked = state.privacyMode, onCheckedChange = { NetworkPolicy.setPrivacyMode(it) }, modifier = Modifier.testTag("privacy-mode-switch"))
            }
            Spacer(Modifier.height(10.dp))
            // What the app never contains or reads (no Firebase/ads/analytics SDKs, no location permission).
            FlowRow(Modifier.fillMaxWidth().testTag("privacy-mode-explainer"), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("بدون Firebase", "بدون تبلیغ", "بدون ردیاب", "GPS خوانده نمی‌شود").forEach { label ->
                    Surface(shape = RoundedCornerShape(50), color = scheme.secondaryContainer) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Check, null, Modifier.size(14.dp), tint = scheme.onSecondaryContainer)
                            Spacer(Modifier.width(4.dp))
                            Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSecondaryContainer, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

private fun NetService.icon(): Pair<ImageVector, Tone> = when (this) {
    NetService.NESHAN -> Icons.Outlined.Traffic to Tone.POSITIVE
    NetService.NESHAN_BACKGROUND -> Icons.Outlined.NotificationsActive to Tone.POSITIVE
    NetService.GROQ -> Icons.Outlined.AutoAwesome to Tone.PRIMARY
    NetService.OPENROUTER -> Icons.Outlined.Hub to Tone.SECONDARY
    NetService.OPENROUTER_MODEL_REFRESH -> Icons.Outlined.Sync to Tone.SECONDARY
    NetService.FASTOCR -> Icons.Outlined.DocumentScanner to Tone.WARNING
    NetService.VISION_MODEL -> Icons.Outlined.Download to Tone.PRIMARY
    NetService.UVDOC_MODEL -> Icons.Outlined.Download to Tone.SECONDARY
}

@Composable
private fun NetRow(icon: ImageVector, tone: Tone, title: String, host: String, checked: Boolean, onChecked: (Boolean) -> Unit,
                   modifier: Modifier, switchModifier: Modifier, onClick: () -> Unit, details: (@Composable ColumnScope.() -> Unit)?) {
    PaperCard(modifier, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
            ShapeIcon(icon, tone = tone, size = 38.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(host, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Switch(checked = checked, onCheckedChange = onChecked, modifier = switchModifier)
        }
        if (details != null) Column(Modifier.padding(top = 8.dp), content = details)
    }
}

@Composable
private fun NetworkServiceCard(service: NetService, settings: AppSettings) {
    val context = LocalContext.current
    val state by NetworkPolicy.state.collectAsState()
    val isConfigured = remember(service, settings.neshanApiKey, state.history.size) { configured(context, service, settings) }
    var expanded by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    val block = state.blockReason(service)
    val (icon, tone) = service.icon()
    NetRow(icon, tone, service.titleFa.replace(" · ", "  |  "), service.domain, state.enabled(service),
        onChecked = { NetworkPolicy.setEnabled(service, it) },
        modifier = Modifier.testTag("net-service-${service.id}"), switchModifier = Modifier.testTag("net-toggle-${service.id}"),
        onClick = { expanded = !expanded },
        details = if (!expanded) null else ({
            Text("کاربرد: ${service.purposeFa}", style = MaterialTheme.typography.bodySmall)
            Text("داده‌های ارسالی: ${service.dataFa}", style = MaterialTheme.typography.bodySmall)
            Text("زمان اتصال: ${service.triggerFa}", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            StatusLine("پیکربندی", if (isConfigured) "انجام شده" else "انجام نشده (نیاز به اقدام شما)", isConfigured)
            StatusLine("وضعیت", block?.messageFa ?: "مجاز", block == null)
            val success = state.lastSuccess(service)
            val error = state.lastError(service)
            val attempt = state.lastAttempt(service)
            StatusLine("آخرین اتصال موفق", success?.let { time(it.at) } ?: "هنوز نه", success != null)
            error?.let { StatusLine("آخرین خطا", "${time(it.at)} · ${NetworkPolicy.describe(it.outcome)}", false) }
            attempt?.let { StatusLine("آخرین تلاش", "${time(it.at)} · ${NetworkPolicy.describe(it.outcome)}", it.ok) }
            val events = state.history.filter { it.service == service }
            if (events.isNotEmpty()) {
                TextButton(onClick = { showHistory = !showHistory }, modifier = Modifier.testTag("net-history-${service.id}")) {
                    Text(if (showHistory) "پنهان کردن تاریخچه" else "تاریخچه (${events.size})")
                }
                if (showHistory) events.take(15).forEach { HistoryLine(it) }
            }
        }),
    )
}

/** Bazaar is reached through Android IPC with the Bazaar app (the app itself opens no connection). */
@Composable
private fun BazaarRow() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(BazaarAutoCheck.enabled(context)) }
    var expanded by remember { mutableStateOf(false) }
    NetRow(Icons.Outlined.Shop, Tone.WARNING, "بازار  |  به‌روزرسانی", "cafebazaar.ir", enabled,
        onChecked = { enabled = it; BazaarAutoCheck.set(context, it) },
        modifier = Modifier.testTag("net-other-connections"), switchModifier = Modifier.testTag("net-toggle-bazaar"),
        onClick = { expanded = !expanded },
        details = if (!expanded) null else ({
            Text("بررسی خودکار نسخهٔ جدید هنگام ورود، از طریق ارتباط داخلی اندروید با برنامهٔ بازار؛ «بررسی به‌روزرسانی» دستی همیشه کار می‌کند.",
                style = MaterialTheme.typography.bodySmall)
            Text("پیوندهای neshan.org، cafebazaar.ir، console.groq.com و openrouter.ai فقط با لمس شما در مرورگر باز می‌شوند.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }),
    )
}

@Composable
private fun RecentConnections() {
    val state by NetworkPolicy.state.collectAsState()
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { NetSectionTitle("آخرین اتصال‌ها") }
            if (state.history.isNotEmpty()) TextButton(onClick = { NetworkPolicy.clearHistory() }, modifier = Modifier.testTag("network-history-clear")) {
                Text("پاک کردن")
            }
        }
        PaperCard(Modifier.testTag("network-recent"), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
            if (state.history.isEmpty()) Text("هنوز اتصالی برقرار نشده است.", style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
            state.history.take(8).forEach { event ->
                val blocked = event.outcome.startsWith("blocked:")
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(event.service.domain, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f), maxLines = 1)
                    Text(clock(event.at), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    val (label, bg, fg) = when {
                        event.ok -> Triple("مجاز", scheme.secondaryContainer, scheme.onSecondaryContainer)
                        blocked -> Triple("مسدود شد", scheme.errorContainer, scheme.onErrorContainer)
                        else -> Triple("خطا", scheme.tertiaryContainer, scheme.onTertiaryContainer)
                    }
                    Surface(shape = RoundedCornerShape(50), color = bg) {
                        Text(label, Modifier.padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, color = fg)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String, good: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text("$label: ", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium,
            color = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun HistoryLine(event: NetEvent) {
    Text("• ${time(event.at)} — ${NetworkPolicy.describe(event.outcome)}", style = MaterialTheme.typography.labelSmall,
        color = if (event.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
}
