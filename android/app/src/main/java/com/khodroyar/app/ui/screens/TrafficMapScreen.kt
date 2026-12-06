package com.khodroyar.app.ui.screens

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkPolicy
import com.khodroyar.app.maps.MapDownloadState
import com.khodroyar.app.maps.MapPageState
import com.khodroyar.app.maps.MapRoute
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
 * The optional free map (OpenStreetMap via OpenFreeMap, no key): not installed → consent → progress + cancel →
 * installed, or a failure with retry. Nothing is downloaded without the consent sheet's «دانلود».
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapRuntimeRow(onOpen: () -> Unit) {
    val context = LocalContext.current
    val runtime = remember { MapRuntime.get(context) }
    val download by remember { runtime.downloadState() }.collectAsState(initial = MapDownloadState.Idle)
    // Re-read after every job state change (success installs, «حذف نقشه» removes).
    val installed = remember(download) { runtime.installed() }
    // 6.4.0: the old Neshan kit (another version directory) is useless now; reclaim its ~1.7 MB once.
    LaunchedEffect(download is MapDownloadState.Running) {
        if (download !is MapDownloadState.Running) withContext(Dispatchers.IO) { runtime.installer.pruneOtherVersions() }
    }
    var consent by remember { mutableStateOf(false) }
    val policy by NetworkPolicy.state.collectAsState()
    val blocked = policy.blockReason(NetService.OSM_MAP)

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
                    Text("نقشهٔ مسیرها", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("رایگان  ·  بدون کلید  ·  نصب شده", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        MapRuntime.ERROR_BLOCKED -> "اتصال «نقشهٔ OpenStreetMap» یا حالت حریم خصوصی مانع است"
                        else -> "اینترنت را بررسی کنید؛ چیزی ذخیره نشد"
                    }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                OutlinedButton(onClick = { consent = true }, shape = RoundedCornerShape(50), modifier = Modifier.testTag("map-runtime-retry")) {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("تلاش دوباره")
                }
            } else {
                ShapeIcon(Icons.Outlined.Map, tone = Tone.NEUTRAL, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                Column(Modifier.weight(1f).testTag("map-runtime-row")) {
                    Text("نقشهٔ مسیرها", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (runtime.wanted) "در پشتیبان فعال بود  ·  دوباره دریافت کنید" else "رایگان و بدون کلید  ·  دانلود حدود ${mb(MapRuntimeSpec.TOTAL_BYTES)} مگابایت",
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
                Text("دریافت نقشهٔ رایگان", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("نقشهٔ OpenStreetMap برای همیشه رایگان است و کلید، حساب یا ثبت‌نام نمی‌خواهد. موتور نمایش نقشه (MapLibre) داخل برنامه نیست تا حجم نصب کم بماند؛ یک بار دریافت می‌شود.",
                    Modifier.padding(top = 4.dp, bottom = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PaperCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    KvRow("حجم دانلود", "حدود ${mb(MapRuntimeSpec.TOTAL_BYTES)} مگابایت")
                    KvRow("اینترنت", "لازم است — برای دانلود و هر بار دیدن نقشه")
                    KvRow("منبع موتور نقشه", MapRuntimeSpec.SOURCE_HOST, ltr = true)
                    KvRow("کاشی‌های نقشه", NetService.MAP_TILE_HOST, ltr = true)
                    KvRow("بررسی سلامت فایل", "SHA-256 ثابت داخل برنامه")
                    KvRow("محل ذخیره", "حافظهٔ داخلی برنامه — قابل حذف")
                }
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text("نقشه ترافیک زنده ندارد. مسیرهای شما روی آن با رنگ آخرین بررسی نشان (کلید نشان لازم است) کشیده می‌شوند؛ برای ترافیک زنده «دیدن ترافیک در نشان» را بزنید. هنگام دیدن نقشه فقط محدودهٔ نمایش‌داده‌شده از ${NetService.MAP_TILE_HOST} گرفته می‌شود، نه موقعیت شما.",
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
 * The installed kit (re-verified on every open), «باز کردن نقشه» and «حذف نقشه». The map itself is a sandboxed
 * WebView (see [MapWebClient]) that shows free OpenStreetMap tiles and the user's routes; there is no key.
 */
@Composable
fun TrafficMapPage(routes: List<MapRoute>, onBack: () -> Unit) {
    val context = LocalContext.current
    val runtime = remember { MapRuntime.get(context) }
    val toast = LocalToast.current
    // null = checking; the full SHA-256 check runs off the main thread on every open.
    var verified by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { verified = withContext(Dispatchers.IO) { runtime.installer.verifyAll() } }
    val chrome = remember { MapWebViews.chromeMajor(context) }
    val supported = chrome != null && chrome >= MapWebViews.MIN_CHROME
    var showMap by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var pageState by remember { mutableStateOf(MapPageState()) }
    val policy by NetworkPolicy.state.collectAsState()
    val blocked = policy.blockReason(NetService.OSM_MAP)
    val dark = LocalDarkTheme.current

    if (showMap && verified == true && supported && blocked == null) {
        androidx.activity.compose.BackHandler { showMap = false }
        Column(Modifier.fillMaxSize()) {
            MapStatusLine(pageState, routes.isNotEmpty())
            RouteMapView(runtime, remember(routes, dark) { MapWebViews.config(dark, routes) }, onState = { pageState = it },
                modifier = Modifier.weight(1f).fillMaxWidth())
            MapLegend()
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("map-runtime-page")
            .padding(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("نقشهٔ مسیرها", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        PaperCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShapeIcon(Icons.Outlined.Map, tone = if (verified == false) Tone.ERROR else Tone.POSITIVE, shape = ExpressiveShapes.Cookie9, size = 46.dp)
                Column(Modifier.weight(1f)) {
                    Text("نقشهٔ OpenStreetMap · رایگان", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${MapRuntimeSpec.VERSION} · ${MapRuntimeSpec.LICENSE}", style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when (verified) {
                    null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    true -> TonePill("سالم", tone = Tone.POSITIVE, icon = Icons.Outlined.Verified, modifier = Modifier.testTag("map-runtime-verified"))
                    false -> TonePill("تأیید نشد", tone = Tone.ERROR, icon = Icons.Outlined.GppBad, modifier = Modifier.testTag("map-runtime-invalid"))
                }
            }
            KvRow("کلید / حساب", "لازم نیست")
            KvRow("کاشی‌های نقشه", NetService.MAP_TILE_HOST, ltr = true)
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
                        Text("نیاز به WebGL و Android System WebView نسخهٔ ${MapWebViews.MIN_CHROME} به بالا. بقیهٔ دستیار ترافیک بدون نقشه کار می‌کند.",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        blocked?.let {
            Text(it.messageFa + " برای استفاده، «نقشهٔ OpenStreetMap» را در «تنظیمات › اتصالات اینترنت و حریم خصوصی» روشن کنید.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("map-runtime-blocked"))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { pageState = MapPageState(); showMap = true },
                enabled = verified == true && supported && blocked == null, shape = RoundedCornerShape(50),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("map-runtime-show")) {
                Icon(Icons.Outlined.Map, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("باز کردن نقشه", maxLines = 1)
            }
            OutlinedButton(onClick = { confirmRemove = true }, shape = RoundedCornerShape(50),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("map-runtime-remove")) {
                Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("حذف نقشه", maxLines = 1)
            }
        }
        Text(MAP_CREDITS, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            modifier = Modifier.testTag("map-runtime-remove-confirm"),
            title = { Text("حذف نقشه؟", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text("${mb(runtime.installer.usedBytes())} مگابایت آزاد می‌شود. مسیرها، اعلان‌ها و کلید نشان دست نمی‌خورند و هر وقت خواستید می‌توانید دوباره دریافت کنید.",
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

internal const val MAP_CREDITS = "نقشه: OpenFreeMap © OpenMapTiles · داده‌ها © مشارکت‌کنندگان OpenStreetMap (ODbL). " +
    "موتور نقشه: MapLibre GL JS (BSD-3-Clause) و افزونهٔ متن راست‌به‌چپ (BSD-2-Clause)."

/** One honest line above the map: loading, ready, or why it failed. There is never a live traffic claim. */
@Composable
private fun MapStatusLine(state: MapPageState, hasRoutes: Boolean) {
    val (text, error) = when {
        state.error == "webgl" || state.error == "webview" -> "این گوشی نقشه را پشتیبانی نمی‌کند (WebGL / WebView قدیمی). بقیهٔ دستیار ترافیک کار می‌کند." to true
        state.error == "kit" -> "موتور نقشه بارگذاری نشد؛ نقشه را حذف و دوباره دریافت کنید." to true
        state.error == "style" || state.error == "network" -> (if (state.status == 429) "سرور نقشهٔ رایگان شلوغ است؛ کمی بعد دوباره امتحان کنید."
            else "سرور نقشهٔ رایگان (${NetService.MAP_TILE_HOST}) در دسترس نیست؛ اینترنت را بررسی کنید.") to true
        state.error.isNotBlank() && state.phase != "ready" -> "نقشه بارگذاری نشد؛ اینترنت را بررسی کنید." to true
        state.phase != "ready" -> "در حال بارگذاری نقشه…" to false
        state.tiles == "error" -> "کاشی‌های نقشه دریافت نشد؛ اینترنت را بررسی کنید." to true
        !hasRoutes -> "نقشه آماده است. مسیری در فهرست نیست." to false
        else -> "خط‌چین = ابتدا و انتهای هر مسیر، با رنگ آخرین بررسی نشان. ترافیک زنده: «دیدن ترافیک در نشان»." to false
    }
    Surface(color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("map-status"), style = MaterialTheme.typography.bodySmall,
            color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MapLegend() {
    val items = listOf("روان" to androidx.compose.ui.graphics.Color(0xFF2E7D32), "نیمه‌سنگین" to androidx.compose.ui.graphics.Color(0xFFE68A00),
        "سنگین" to androidx.compose.ui.graphics.Color(0xFFC62828), "بررسی نشده" to androidx.compose.ui.graphics.Color(0xFF607D8B))
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().testTag("map-legend")) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEach { (label, color) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(width = 16.dp, height = 4.dp).background(color, RoundedCornerShape(50)))
                    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** The sandboxed WebView. The configuration is handed to the page once (evaluateJavascript); the state is polled. */
@Composable
internal fun RouteMapView(runtime: MapRuntime, config: String, onState: (MapPageState) -> Unit, modifier: Modifier) {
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
                        v.evaluateJavascript(MapWebViews.startScript(config), null)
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
            delay(700)
            v.evaluateJavascript(MapWebViews.STATE_SCRIPT) { raw -> MapPageState.fromJsResult(raw)?.let(onState) }
        }
    }
    DisposableEffect(Unit) { onDispose { view?.let { MapWebViews.dispose(it) } } }
}

/** True when the map can be shown right now (kit installed, WebView new enough, connection allowed). */
@Composable
fun rememberMapUsable(): Boolean {
    val context = LocalContext.current
    val runtime = remember { MapRuntime.get(context) }
    val policy by NetworkPolicy.state.collectAsState()
    val supported = remember { (MapWebViews.chromeMajor(context) ?: 0) >= MapWebViews.MIN_CHROME }
    return remember(policy) { runtime.installed() } && supported && policy.blockReason(NetService.OSM_MAP) == null
}

/**
 * «انتخاب روی نقشه»: a full-screen map; one tap places the point, «تأیید» returns it. [other] is the opposite end
 * (shown grey) and [start] the current value, so the map opens where the user is working.
 */
@Composable
fun MapPointPicker(title: String, start: Pair<Double, Double>?, other: Pair<Double, Double>?,
    onPicked: (Pair<Double, Double>) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val runtime = remember { MapRuntime.get(context) }
    val dark = LocalDarkTheme.current
    var state by remember { mutableStateOf(MapPageState()) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("map-picker"), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "بستن") }
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val pick = state.pickLat?.let { lat -> state.pickLng?.let { lng -> lat to lng } }
                    Button(onClick = { pick?.let(onPicked) }, enabled = pick != null, shape = RoundedCornerShape(50),
                        modifier = Modifier.testTag("map-picker-ok")) { Text("تأیید") }
                }
                if (state.phase != "ready" || state.error.isNotBlank()) MapStatusLine(state, hasRoutes = true)
                else {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Text("روی نقشه بزنید تا نقطه انتخاب شود. با دو انگشت بزرگ‌نمایی کنید.", Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                RouteMapView(runtime, remember(dark) { MapWebViews.config(dark, emptyList(), pick = true, pickHint = start, other = other) },
                    onState = { state = it }, modifier = Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}
