package com.khodroyar.app.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.khodroyar.app.ui.components.SurfaceCard
import com.khodroyar.app.ui.components.SwitchRow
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
    }
}.getOrDefault(false)

private fun time(at: Long): String = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(at))

/**
 * «اتصالات اینترنت و حریم خصوصی»: the global Privacy Mode switch plus every service the app
 * can reach — domain, purpose, data, trigger, configured / enabled / last success / last
 * error / history — each with its own switch. Rendered as Settings list items.
 */
fun LazyListScope.networkPrivacyItems(settings: AppSettings) {
    item { NetworkPrivacyHeader() }
    NetService.entries.forEach { service -> item(key = "net-${service.id}") { NetworkServiceCard(service, settings) } }
    item { OtherConnectionsCard() }
}

@Composable
private fun NetworkPrivacyHeader() {
    val state by NetworkPolicy.state.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.testTag("privacy-mode-row")) {
            SwitchRow(
                "حالت حریم خصوصی (بدون اینترنت)",
                if (state.privacyMode) "روشن: هیچ اتصال اینترنتی برقرار نمی‌شود و درخواست‌های در جریان قطع شدند."
                else "خاموش: سرویس‌ها فقط طبق تنظیمات زیر و با اقدام شما وصل می‌شوند.",
                state.privacyMode,
            ) { NetworkPolicy.setPrivacyMode(it) }
        }
        SurfaceCard(Modifier.testTag("privacy-mode-explainer")) {
            Text("با روشن کردن این حالت، Groq، OpenRouter، FastOCR، نشان، به‌روزرسانی فهرست مدل‌ها و همهٔ کارهای اینترنتی پس‌زمینه در لایهٔ شبکهٔ برنامه مسدود می‌شوند. کلیدهای API حذف نمی‌شوند و هر وقت خواستید می‌توانید آن را خاموش کنید. ثبت سرویس، گزارش‌ها، یادآورها، پشتیبان و بقیهٔ امکانات بدون اینترنت کار می‌کنند.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            Text("برنامه ردیاب، تبلیغ، آمارگیر یا سرور اختصاصی ندارد و به موقعیت مکانی دسترسی ندارد.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.history.isNotEmpty()) TextButton(onClick = { NetworkPolicy.clearHistory() }, modifier = Modifier.testTag("network-history-clear")) {
                Text("پاک کردن تاریخچهٔ اتصال‌ها")
            }
        }
    }
}

@Composable
private fun NetworkServiceCard(service: NetService, settings: AppSettings) {
    val context = LocalContext.current
    val state by NetworkPolicy.state.collectAsState()
    val isConfigured = remember(service, settings.neshanApiKey, state.history.size) { configured(context, service, settings) }
    var showHistory by remember { mutableStateOf(false) }
    val block = state.blockReason(service)
    SurfaceCard(Modifier.testTag("net-service-${service.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(service.titleFa, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(service.domain, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Switch(
                checked = state.enabled(service),
                onCheckedChange = { NetworkPolicy.setEnabled(service, it) },
                modifier = Modifier.testTag("net-toggle-${service.id}"),
            )
        }
        Spacer(Modifier.height(6.dp))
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

@Composable
private fun OtherConnectionsCard() {
    SurfaceCard(Modifier.testTag("net-other-connections")) {
        Text("موارد دیگر (بدون ارسال داده توسط برنامه)", style = MaterialTheme.typography.titleSmall)
        Text("• بازار (com.farsitel.bazaar): بررسی نسخهٔ جدید از طریق ارتباط داخلی اندروید با خودِ برنامهٔ بازار؛ برنامه مستقیم به اینترنت وصل نمی‌شود.", style = MaterialTheme.typography.bodySmall)
        Text("• پیوندهای neshan.org، platform.neshan.org، cafebazaar.ir، console.groq.com و openrouter.ai فقط با لمس شما در مرورگر باز می‌شوند.", style = MaterialTheme.typography.bodySmall)
    }
}
