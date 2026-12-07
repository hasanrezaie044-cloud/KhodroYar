package com.khodroyar.app.ui.screens

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.khodroyar.app.notifications.AgentAutomationScheduler
import com.khodroyar.app.notifications.Notifications
import com.khodroyar.app.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Point-in-time diagnostics, refreshed on resume/tap. No polling, new permissions or battery exemption request. */
@Composable
internal fun BackgroundExecutionCard(onRefresh: () -> Unit = {}) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var refresh by remember { mutableIntStateOf(0) }
    var batteryLimited by remember { mutableStateOf<Boolean?>(null) }
    var backgroundRestricted by remember { mutableStateOf(false) }
    var scheduler by remember { mutableStateOf<String?>(null) }
    var notifications by remember { mutableStateOf(false) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.addObserver(observer); onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(refresh) {
        onRefresh()
        batteryLimited = !(context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)
        backgroundRestricted = Build.VERSION.SDK_INT >= 28 && (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isBackgroundRestricted
        notifications = Notifications.canPost(context)
        scheduler = withContext(Dispatchers.IO) {
            runCatching {
                val rows = WorkManager.getInstance(context).getWorkInfosForUniqueWork(AgentAutomationScheduler.WORK_NAME).get()
                when {
                    rows.any { it.state == WorkInfo.State.RUNNING } -> "در حال اجرا"
                    rows.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED } -> "در صف اندروید"
                    else -> "کار فعالی در صف نیست"
                }
            }.getOrElse { "وضعیت در دسترس نیست" }
        }
    }
    // 6.6.0 (round 11 board 7): key/value rows with coloured states, a tip box and a tonal battery-settings button.
    val positive = com.khodroyar.app.ui.theme.appAccents.positive
    val warn = MaterialTheme.colorScheme.tertiary
    R11Card(Modifier.testTag("background-health")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShapeIcon(Icons.Outlined.BatteryChargingFull, tone = Tone.WARNING, shape = ExpressiveShapes.Cookie9, size = 40.dp)
            Column(Modifier.weight(1f)) {
                Text(tr("اجرای پس‌زمینه", "Background execution"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(tr("اجرای دقیقه‌ای تضمین نمی‌شود", "Exact timing is not guaranteed"), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { refresh++ }) { Icon(Icons.Outlined.Refresh, tr("بازبینی وضعیت", "Refresh status")) }
        }
        Spacer(Modifier.height(4.dp))
        StatusRow(tr("زمان‌بند کارهای خودکار", "Automation scheduler"), scheduler ?: "…", MaterialTheme.colorScheme.onSurface)
        StatusRow(tr("اعلان", "Notifications"), if (notifications) tr("مجاز", "Allowed") else tr("بسته", "Blocked"),
            if (notifications) positive else MaterialTheme.colorScheme.error, check = notifications)
        StatusRow(tr("محدودیت پس‌زمینه", "Background restriction"), if (backgroundRestricted) tr("فعال", "Restricted") else tr("گزارش نشده", "Not reported"),
            if (backgroundRestricted) MaterialTheme.colorScheme.error else warn, divider = false)
        Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Info, null, Modifier.size(18.dp), tint = warn)
                Text(if (batteryLimited == true || backgroundRestricted)
                    tr("محدودیت باتری ممکن است اجرا را عقب بیندازد؛ اجرای دقیقه‌ای تضمین نمی‌شود.", "Battery restrictions may delay work; exact timing is not guaranteed.")
                else tr("اگر یادآورها دیر می‌رسند، بهینه‌سازی باتری را برای خودرویار خاموش کنید.", "If reminders arrive late, turn off battery optimisation for KhodroYar."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(10.dp))
        FilledTonalButton(onClick = {
            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
        }, shape = RoundedCornerShape(50), modifier = Modifier.heightIn(min = 48.dp).testTag("background-battery-settings")) {
            Icon(Icons.Outlined.BatteryChargingFull, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
            Text(tr("تنظیمات باتری برنامه", "App battery settings"), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String, valueColor: androidx.compose.ui.graphics.Color, check: Boolean = false, divider: Boolean = true) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (check) { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = valueColor); Spacer(Modifier.width(4.dp)) }
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1)
        }
        if (divider) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}
