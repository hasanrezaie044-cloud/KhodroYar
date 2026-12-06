package com.khodroyar.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khodroyar.app.BuildConfig
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkPolicy
import com.khodroyar.app.maps.MapCdnSource
import com.khodroyar.app.maps.MapRuntime
import com.khodroyar.app.maps.MapRuntimeSpec
import com.khodroyar.app.maps.MapWebViews
import com.khodroyar.app.notifications.Notifications
import com.khodroyar.app.security.NeshanApiKey
import com.khodroyar.app.traffic.TrafficCorridor
import com.khodroyar.app.traffic.TrafficRepository
import com.khodroyar.app.ui.components.LocalToast
import com.khodroyar.app.ui.components.FieldShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** One line of the report: null [ok] = information only (no pass/fail). */
internal data class DiagLine(val title: String, val ok: Boolean?, val detail: String)

/** Persian reason for a failed map/CDN probe (never the URL's query or any key). */
internal fun mapProbeErrorFa(e: Throwable, host: String): String = when (e) {
    is com.khodroyar.app.core.net.NetworkBlockedException -> e.reason.messageFa
    is java.net.UnknownHostException -> "نام $host پیدا نشد (DNS)؛ احتمالاً فیلتر است یا اینترنت وصل نیست."
    is java.net.SocketTimeoutException -> "پاسخ $host نرسید (timeout)؛ احتمالاً فیلتر یا اینترنت ضعیف."
    is javax.net.ssl.SSLException -> "اتصال امن به $host برقرار نشد؛ احتمالاً فیلتر/پروکسی."
    is java.net.ConnectException, is java.net.NoRouteToHostException -> "به $host وصل نشد."
    else -> "${e.javaClass.simpleName}"
}

/**
 * «عیب‌یابی اتصال»: checks, on the user's tap only, every link the traffic tab depends on and shows the real reason
 * of each failure. One request to Neshan (first route) and one header-only request to each map host; nothing is
 * stored and no key is shown or copied.
 */
internal suspend fun runTrafficDiagnostics(context: Context, routes: List<TrafficCorridor>, apiKey: String, notifyOn: Boolean): List<DiagLine> = coroutineScope {
    val policy = NetworkPolicy.state.value
    val lines = mutableListOf<DiagLine>()
    lines += DiagLine("نسخهٔ برنامه", null, BuildConfig.VERSION_NAME)
    val privacy = policy.blockReason(NetService.NESHAN)
    lines += DiagLine("اجازهٔ اتصال «نشان · وضعیت ترافیک»", privacy == null, privacy?.messageFa ?: "مجاز")
    val bg = policy.blockReason(NetService.NESHAN_BACKGROUND)
    lines += DiagLine("اجازهٔ اتصال پس‌زمینه (هشدار ترافیک)", bg == null, bg?.messageFa ?: "مجاز")
    val mapBlock = policy.blockReason(NetService.OSM_MAP)
    lines += DiagLine("اجازهٔ اتصال «نقشهٔ OpenStreetMap»", mapBlock == null, mapBlock?.messageFa ?: "مجاز")

    val key = NeshanApiKey.normalize(apiKey)
    lines += when {
        apiKey.isBlank() -> DiagLine("کلید نشان", false, "ذخیره نشده؛ در کارت «اتصال به نشان» کلید نوع «سرویس» را وارد کنید.")
        key == null -> DiagLine("کلید نشان", false, NeshanApiKey.problemFa(apiKey) ?: "قالب کلید معتبر نیست.")
        NeshanApiKey.isWebMapKey(key) -> DiagLine("کلید نشان", false, "کلید از نوع «نقشه وب» (web.) است؛ ترافیک کلید «سرویس» (service.) می‌خواهد.")
        else -> DiagLine("کلید نشان", true, "ذخیره شده · ${key.length} نویسه" +
            // Only the public type prefix («service.»), never any part of the secret itself.
            (key.substringBefore('.', "").takeIf { key.contains('.') && it.length in 1..10 && it.all(Char::isLetter) }?.let { " · نوع «$it»" } ?: ""))
    }
    lines += DiagLine("مسیرها", routes.isNotEmpty(), if (routes.isEmpty()) "مسیری در فهرست نیست." else "${routes.size} مسیر")

    // Network checks run in parallel.
    val neshan = async(Dispatchers.IO) {
        when {
            key == null || routes.isEmpty() -> DiagLine("پاسخ سرور نشان", null, "آزمایش نشد (کلید یا مسیر نیست).")
            privacy != null -> DiagLine("پاسخ سرور نشان", false, privacy.messageFa)
            else -> try {
                val first = routes.first()
                val r = TrafficRepository().fetchEach(key, listOf(first)).getValue(first.id)
                r.fold(
                    { DiagLine("پاسخ سرور نشان", true, "کلید کار می‌کند · ${first.title.substringBefore('(').trim()}: ${it.labelFa}${it.detail?.let { d -> " · $d" } ?: ""}") },
                    { DiagLine("پاسخ سرور نشان", false, TrafficRepository.errorMessageFa(it)) },
                )
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                DiagLine("پاسخ سرور نشان", false, TrafficRepository.errorMessageFa(e))
            }
        }
    }
    fun probe(title: String, url: String) = async(Dispatchers.IO) {
        val host = java.net.URI(url).host
        if (mapBlock != null) DiagLine(title, false, mapBlock.messageFa) else try {
            val status = MapCdnSource.probe(url)
            DiagLine(title, status == 200, if (status == 200) "در دسترس (HTTP 200)" else "HTTP $status")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            DiagLine(title, false, mapProbeErrorFa(e, host))
        }
    }
    val tiles = probe("سرور نقشه (${NetService.MAP_TILE_HOST})", "https://${NetService.MAP_TILE_HOST}/styles/positron")
    val runtime = MapRuntime.get(context)
    val installed = withContext(Dispatchers.IO) { runtime.installed() }
    val cdn = if (installed) null else MapRuntimeSpec.FILES.first().urls.map { url -> probe("دانلود موتور نقشه (${java.net.URI(url).host})", url) }

    lines += neshan.await()
    val chrome = MapWebViews.chromeMajor(context)
    lines += DiagLine("بررسی خودکار هر ۴ ساعت", if (!notifyOn) null else key != null && routes.isNotEmpty() && bg == null,
        when {
            !notifyOn -> "خاموش است (کلید «اعلان خودکار ترافیک»)."
            key == null -> "روشن است ولی بدون کلید اجرا نمی‌شود."
            else -> "روشن"
        })
    lines += DiagLine("اجازهٔ اعلان", Notifications.canPost(context), if (Notifications.canPost(context)) "مجاز" else "اعلان برنامه در تنظیمات اندروید خاموش است.")
    lines += DiagLine("موتور نقشه روی گوشی", installed, if (installed) "نصب شده (${MapRuntimeSpec.VERSION})" else "دریافت نشده")
    lines += DiagLine("WebView گوشی", chrome != null && chrome >= MapWebViews.MIN_CHROME,
        chrome?.let { "Chrome $it${if (it < MapWebViews.MIN_CHROME) " — قدیمی است؛ Android System WebView را از بازار/گوگل‌پلی به‌روز کنید" else ""}" } ?: "در دسترس نیست")
    lines += tiles.await()
    cdn?.forEach { d -> lines.add(d.await()) }
    lines
}

internal fun diagnosticsReport(lines: List<DiagLine>): String = buildString {
    appendLine("عیب‌یابی خودرویار — ترافیک و نقشه")
    lines.forEach { l -> appendLine("${when (l.ok) { true -> "✓"; false -> "✗"; null -> "•" }} ${l.title}: ${l.detail}") }
}

@Composable
fun TrafficDiagnosticsDialog(routes: List<TrafficCorridor>, apiKey: String, notifyOn: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val toast = LocalToast.current
    var lines by remember { mutableStateOf<List<DiagLine>?>(null) }
    var run by remember { mutableIntStateOf(0) }
    LaunchedEffect(run) {
        lines = null
        lines = runTrafficDiagnostics(context.applicationContext, routes, apiKey, notifyOn)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("traffic-diagnostics"),
        icon = { Icon(Icons.Outlined.NetworkCheck, null) },
        title = { Text("عیب‌یابی اتصال", style = MaterialTheme.typography.titleLarge) },
        text = {
            val current = lines
            if (current == null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text("در حال بررسی نشان و سرورهای نقشه…", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    current.forEach { l ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(when (l.ok) { true -> Icons.Outlined.CheckCircle; false -> Icons.Outlined.ErrorOutline; null -> Icons.Outlined.Info }, null,
                                tint = when (l.ok) { true -> MaterialTheme.colorScheme.primary; false -> MaterialTheme.colorScheme.error; null -> MaterialTheme.colorScheme.onSurfaceVariant },
                                modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f)) {
                                Text(l.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                Text(l.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Text("هیچ کلیدی در این گزارش نیست. با «کپی گزارش» می‌توانید آن را برای پشتیبانی بفرستید.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        shape = MaterialTheme.shapes.extraLarge,
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { run++ }, enabled = lines != null) { Text("دوباره") }
                Button(onClick = {
                    val text = diagnosticsReport(lines.orEmpty())
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("KhodroYar diagnostics", text))
                    toast.show("گزارش کپی شد")
                }, enabled = lines != null, shape = FieldShape, modifier = Modifier.testTag("traffic-diagnostics-copy")) { Text("کپی گزارش") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
    )
}
