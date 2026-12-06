package com.khodroyar.app.ui.screens

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkPolicy
import com.khodroyar.app.maps.MapDownloadState
import com.khodroyar.app.maps.MapPageState
import com.khodroyar.app.maps.MapRuntime
import com.khodroyar.app.maps.MapRuntimeSpec
import com.khodroyar.app.maps.MapWebClient
import com.khodroyar.app.maps.MapWebViews
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.LocalDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

private fun mb(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / 1_000_000.0)

/**
 * The optional map inside the «اتصال به نشان» card: not installed (R1) → consent (R4) → progress + cancel (R5) →
 * installed, or a failure with retry (R7). Nothing is downloaded without the consent sheet's «دانلود».
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapRuntimeRow(onOpen: () -> Unit) {
    val context = LocalContext.current
    val runtime = remember { MapRuntime.get(context) }
    val download by remember { runtime.downloadState() }.collectAsState(initial = MapDownloadState.Idle)
    // Re-read after every job state change (success installs, «حذف نقشه» removes).
    val installed = remember(download) { runtime.installed() }
    var consent by remember { mutableStateOf(false) }
    val policy by NetworkPolicy.state.collectAsState()
    val blocked = policy.blockReason(NetService.NESHAN_MAP)

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when (val d = download) {
            is MapDownloadState.Running -> {
                ShapeIcon(Icons.Outlined.Downloading, tone = Tone.PRIMARY, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                val total = d.total.coerceAtLeast(1L)
                Column(Modifier.weight(1f).testTag("map-runtime-progress")) {
                    Text("در حال دریافت نقشه", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${mb(d.done)} از ${mb(total)} مگابایت  ·  ${(d.done * 100 / total).coerceIn(0L, 100L)}٪",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                TextButton(onClick = { runtime.cancelDownload() }, modifier = Modifier.testTag("map-runtime-cancel"),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Icon(Icons.Outlined.Close, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("لغو")
                }
            }
            else -> if (installed) {
                ShapeIcon(Icons.Outlined.Map, tone = Tone.POSITIVE, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                Column(Modifier.weight(1f).testTag("map-runtime-installed")) {
                    Text("نقشهٔ ترافیک", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("اختیاری  ·  نصب شده", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(onClick = onOpen, shape = RoundedCornerShape(50), modifier = Modifier.testTag("map-runtime-open")) {
                    Icon(Icons.Outlined.Map, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("باز کردن")
                }
            } else if (d is MapDownloadState.Failed) {
                val hash = d.reason == MapRuntime.ERROR_HASH
                ShapeIcon(if (hash) Icons.Outlined.GppBad else Icons.Outlined.CloudOff, tone = Tone.ERROR, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                Column(Modifier.weight(1f).testTag("map-runtime-failed")) {
                    Text(if (hash) "فایل نقشه تأیید نشد" else "نقشه دریافت نشد", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(when (d.reason) {
                        MapRuntime.ERROR_HASH -> "فایل دریافتی پاک شد و استفاده نشد"
                        MapRuntime.ERROR_BLOCKED -> "اتصال «نشان · نقشهٔ ترافیک» یا حالت حریم خصوصی مانع است"
                        else -> "اینترنت را بررسی کنید؛ چیزی ذخیره نشد"
                    }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                OutlinedButton(onClick = { consent = true }, shape = RoundedCornerShape(50), modifier = Modifier.testTag("map-runtime-retry")) {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("تلاش دوباره")
                }
            } else {
                ShapeIcon(Icons.Outlined.Map, tone = Tone.NEUTRAL, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                Column(Modifier.weight(1f).testTag("map-runtime-row")) {
                    Text("نقشهٔ ترافیک", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (runtime.wanted) "در پشتیبان فعال بود  ·  دوباره دریافت کنید" else "اختیاری  ·  دانلود حدود ${mb(MapRuntimeSpec.TOTAL_BYTES)} مگابایت",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                OutlinedButton(onClick = { consent = true }, shape = RoundedCornerShape(50), modifier = Modifier.testTag("map-runtime-get")) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("دریافت")
                }
            }
        }
    }

    if (consent) {
        ModalBottomSheet(onDismissRequest = { consent = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            modifier = Modifier.testTag("map-runtime-consent")) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
                Text("دریافت نقشهٔ ترافیک", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("نقشه داخل برنامه نیست تا حجم نصب کم بماند. با دریافت آن، نقشهٔ نشان و لایهٔ ترافیک خودِ نشان (اگر در دسترس باشد) نمایش داده می‌شود.",
                    Modifier.padding(top = 4.dp, bottom = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PaperCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    KvRow("حجم دانلود", "حدود ${mb(MapRuntimeSpec.TOTAL_BYTES)} مگابایت")
                    KvRow("اینترنت", "لازم است — برای دانلود و هر بار دیدن نقشه")
                    KvRow("منبع", MapRuntimeSpec.SOURCE_HOST, ltr = true)
                    KvRow("بررسی سلامت فایل", "SHA-256 ثابت داخل برنامه")
                    KvRow("محل ذخیره", "حافظهٔ داخلی برنامه — قابل حذف")
                }
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text("نقشه کلید جداگانهٔ «نقشه وب» نشان می‌خواهد. بقیهٔ بخش‌های برنامه بدون نقشه کار می‌کنند.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                blocked?.let {
                    Text(it.messageFa, Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { consent = false; runtime.startDownload() }, enabled = blocked == null, shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("map-runtime-download")) {
                        Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("دانلود")
                    }
                    OutlinedButton(onClick = { consent = false }, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("بعداً")
                    }
                }
            }
        }
    }
}

@Composable
private fun KvRow(key: String, value: String, ltr: Boolean = false) {
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(key, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f).widthIn(min = 12.dp))
            Text(value, style = MaterialTheme.typography.bodySmall.copy(textDirection = if (ltr) TextDirection.Ltr else TextDirection.Content),
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
        }
    }
}

/**
 * R6/R7: the installed kit (re-verified on every open), its separate «نقشه وب» key, «باز کردن نقشه» and «حذف نقشه».
 * The map itself is a sandboxed WebView (see [MapWebClient]); it shows only what Neshan's style delivers.
 */
@Composable
fun TrafficMapPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val runtime = remember { MapRuntime.get(context) }
    val toast = LocalToast.current
    // null = checking; the full SHA-256 check runs off the main thread on every open.
    var verified by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { verified = withContext(Dispatchers.IO) { runtime.installer.verifyAll() } }
    val chrome = remember { MapWebViews.chromeMajor(context) }
    val supported = chrome != null && chrome >= MapWebViews.MIN_CHROME
    var hasKey by remember { mutableStateOf(runtime.hasMapKey()) }
    var keyEdit by remember { mutableStateOf(!hasKey) }
    var keyDraft by remember { mutableStateOf("") }
    var keyMsg by remember { mutableStateOf<String?>(null) }
    var showMap by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var pageState by remember { mutableStateOf(MapPageState()) }
    val policy by NetworkPolicy.state.collectAsState()
    val blocked = policy.blockReason(NetService.NESHAN_MAP)

    if (showMap && verified == true && supported && hasKey && blocked == null) {
        androidx.activity.compose.BackHandler { showMap = false }
        Column(Modifier.fillMaxSize()) {
            MapStatusLine(pageState)
            NeshanMap(runtime, dark = LocalDarkTheme.current, onState = { pageState = it }, modifier = Modifier.weight(1f).fillMaxWidth())
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("map-runtime-page")
            .padding(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("نقشهٔ ترافیک", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        PaperCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShapeIcon(Icons.Outlined.Map, tone = if (verified == false) Tone.ERROR else Tone.POSITIVE, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                Column(Modifier.weight(1f)) {
                    Text("کیت نقشهٔ وب نشان", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${MapRuntimeSpec.VERSION} · ${MapRuntimeSpec.LICENSE}", style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when (verified) {
                    null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    true -> TonePill("سالم", tone = Tone.POSITIVE, icon = Icons.Outlined.Verified, modifier = Modifier.testTag("map-runtime-verified"))
                    false -> TonePill("تأیید نشد", tone = Tone.ERROR, icon = Icons.Outlined.GppBad, modifier = Modifier.testTag("map-runtime-invalid"))
                }
            }
            KvRow("فضای اشغال‌شده", "${mb(runtime.installer.usedBytes())} مگابایت")
            runtime.installer.installedAt()?.let { KvRow("دریافت‌شده در", java.text.SimpleDateFormat("yyyy/MM/dd", Locale.US).format(java.util.Date(it)), ltr = true) }
            KvRow("آخرین بررسی فایل", "هنگام باز کردن نقشه")
        }
        if (verified == false) {
            Text("فایل نقشه با نسخهٔ تأییدشده یکی نبود و پاک شد. از تب ترافیک دوباره دریافت کنید.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        if (!supported) {
            PaperCard(Modifier.testTag("map-runtime-unsupported"), contentPadding = PaddingValues(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ShapeIcon(Icons.Outlined.PhonelinkErase, tone = Tone.NEUTRAL, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                    Column(Modifier.weight(1f)) {
                        Text("این گوشی نقشه را پشتیبانی نمی‌کند", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("نیاز به WebGL2 و Android System WebView نسخهٔ ${MapWebViews.MIN_CHROME} به بالا. بقیهٔ دستیار ترافیک بدون نقشه کار می‌کند.",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        /* ----------------------------------------------- separate «نقشه وب» key (Keystore, never shown again) */
        PaperCard(Modifier.testTag("map-key-card"), contentPadding = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShapeIcon(Icons.Outlined.Key, tone = Tone.PRIMARY, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                Column(Modifier.weight(1f)) {
                    Text("کلید نقشهٔ وب نشان", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (hasKey) "کلید ذخیره شده  ·  نمایش داده نمی‌شود" else "کلید تنظیم نشده",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (hasKey && !keyEdit) OutlinedButton(onClick = { keyEdit = true }, shape = RoundedCornerShape(50)) {
                    Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("تعویض")
                }
            }
            if (keyEdit) {
                Text("در platform.neshan.org یک کلید از نوع «نقشه وب» بسازید (کلید «سرویس» فعلی برای نقشه کار نمی‌کند). اگر پنل فهرست دامنهٔ مجاز خواست، " +
                    "${MapWebClient.ASSET_HOST} را اضافه کنید. کلید با Android Keystore رمزنگاری می‌شود و در پشتیبان نمی‌آید.",
                    Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(keyDraft, { keyDraft = it; keyMsg = null }, Modifier.fillMaxWidth().padding(top = 10.dp).testTag("map-key-field"),
                    singleLine = true, shape = FieldShape, colors = fieldColors(), label = { Text("کلید نقشه وب") },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = {
                        val ok = runtime.saveMapKey(keyDraft)
                        keyMsg = if (ok) "کلید رمزنگاری و ذخیره شد" else "کلید معتبر نیست یا ذخیرهٔ امن ممکن نشد"
                        keyDraft = ""
                        hasKey = runtime.hasMapKey(); if (ok) keyEdit = false
                    }, enabled = keyDraft.isNotBlank(), modifier = Modifier.testTag("map-key-save")) { Text("ذخیره کلید") }
                    TextButton(onClick = { MapWebViews.openExternal(context, "https://platform.neshan.org/") }) { Text("دریافت کلید") }
                    if (hasKey) TextButton(onClick = {
                        keyMsg = if (runtime.clearMapKey()) "کلید نقشه حذف شد" else "حذف کلید انجام نشد"
                        hasKey = runtime.hasMapKey(); keyEdit = !hasKey; showMap = false
                    }) { Text("حذف کلید") }
                }
            }
            keyMsg?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) }
        }

        blocked?.let {
            Text(it.messageFa + " برای استفاده، «نشان · نقشهٔ ترافیک» را در «تنظیمات › اتصالات اینترنت و حریم خصوصی» روشن کنید.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("map-runtime-blocked"))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { pageState = MapPageState(); showMap = true },
                enabled = verified == true && supported && hasKey && blocked == null, shape = RoundedCornerShape(50),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("map-runtime-show")) {
                Icon(Icons.Outlined.Map, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("باز کردن نقشه", maxLines = 1)
            }
            OutlinedButton(onClick = { confirmRemove = true }, shape = RoundedCornerShape(50),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("map-runtime-remove")) {
                Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("حذف نقشه", maxLines = 1)
            }
        }
        Text("نقشه و لایهٔ ترافیک: © نشان و مشارکت‌کنندگان OpenStreetMap. کیت نقشه: مجوز ISC (Neshan Maps Platform) شامل MapLibre GL JS (BSD-3-Clause).",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            modifier = Modifier.testTag("map-runtime-remove-confirm"),
            title = { Text("حذف نقشه؟", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text("${mb(runtime.installer.usedBytes())} مگابایت آزاد می‌شود. مسیرها، اعلان‌ها و کلیدها دست نمی‌خورند و هر وقت خواستید می‌توانید دوباره دریافت کنید.",
                    style = MaterialTheme.typography.bodyLarge)
            },
            shape = MaterialTheme.shapes.extraLarge,
            confirmButton = {
                Button(onClick = {
                    confirmRemove = false
                    MapWebViews.clearCache(context)
                    toast.show(if (runtime.remove()) "نقشه حذف شد" else "حذف نقشه کامل نشد")
                    onBack()
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    shape = FieldShape, modifier = Modifier.testTag("map-runtime-remove-yes")) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("انصراف") } },
        )
    }
}

/** One honest line above the map: loading, ready, key problems, or whether Neshan's traffic layer is there. */
@Composable
private fun MapStatusLine(state: MapPageState) {
    val (text, error) = when {
        state.error == "webgl" || state.error == "webview" -> "این گوشی نقشه را پشتیبانی نمی‌کند (WebGL2 / WebView قدیمی). بقیهٔ دستیار ترافیک کار می‌کند." to true
        state.error == "kit" -> "کیت نقشه بارگذاری نشد؛ آن را حذف و دوباره دریافت کنید." to true
        state.status == 483 -> "این کلید از نوع «نقشه وب» نیست (خطای 483)." to true
        state.status == 484 -> "دامنهٔ ${MapWebClient.ASSET_HOST} در فهرست مجاز کلید نیست (خطای 484)." to true
        state.status == 485 -> "سرویس نقشه برای این کلید فعال نیست (خطای 485)." to true
        state.status == 401 || state.status == 403 -> "کلید نقشه پذیرفته نشد (${state.status})." to true
        state.error.isNotBlank() && state.phase != "ready" -> "نقشه بارگذاری نشد؛ اینترنت و کلید نقشه را بررسی کنید." to true
        state.phase != "ready" -> "در حال بارگذاری نقشه…" to false
        state.trafficLayer == "absent" -> "لایهٔ ترافیک در سبک نقشهٔ نشان نیست؛ ترافیک روی نقشه نمایش داده نمی‌شود." to true
        state.trafficTiles == "error" -> "لایهٔ ترافیک نشان در دسترس نیست." to true
        state.trafficTiles == "loaded" -> "لایهٔ ترافیک نشان نمایش داده می‌شود." to false
        else -> "نقشه آماده است؛ لایهٔ ترافیک از نشان بارگذاری می‌شود." to false
    }
    Surface(color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("map-status"), style = MaterialTheme.typography.bodySmall,
            color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The sandboxed WebView. The key is handed to the page once (evaluateJavascript); the state is polled. */
@Composable
private fun NeshanMap(runtime: MapRuntime, dark: Boolean, onState: (MapPageState) -> Unit, modifier: Modifier) {
    var view by remember { mutableStateOf<WebView?>(null) }
    var failed by remember { mutableStateOf(false) }
    if (failed) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
            Text("WebView در این گوشی در دسترس نیست.", style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    AndroidView(
        factory = { ctx ->
            val created = runCatching { MapWebViews.create(ctx, runtime.installer) }.getOrNull()
            if (created == null) { failed = true; android.view.View(ctx) } else {
                created.webViewClient = object : MapWebClient(ctx.applicationContext, runtime.installer) {
                    override fun onPageFinished(v: WebView, url: String?) {
                        val key = runtime.mapKey() ?: return
                        v.evaluateJavascript(MapWebViews.startScript(key, dark), null)
                    }
                }
                created.loadUrl(MapWebClient.PAGE_URL)
                view = created
                created
            }
        },
        modifier = modifier.clip(RoundedCornerShape(0.dp)).testTag("map-webview"),
    )
    LaunchedEffect(view) {
        val v = view ?: return@LaunchedEffect
        while (true) {
            delay(1_000)
            v.evaluateJavascript(MapWebViews.STATE_SCRIPT) { raw -> MapPageState.fromJsResult(raw)?.let(onState) }
        }
    }
    DisposableEffect(Unit) { onDispose { view?.let { MapWebViews.dispose(it) } } }
}
