package com.khodroyar.app.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.khodroyar.app.scanner.LiveFrame
import com.khodroyar.app.scanner.ScannerBitmaps
import com.khodroyar.app.scanner.TableScanner
import com.khodroyar.app.scanner.core.DocumentDetector
import com.khodroyar.app.scanner.core.Gray
import com.khodroyar.app.scanner.core.ScanQuality
import com.khodroyar.app.scanner.core.TableCheck
import com.khodroyar.app.scanner.core.TableScan
import com.khodroyar.app.scanner.dewarp.UvDocModel
import com.khodroyar.app.scanner.dewarp.UvDocNative
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** Where the report scanner starts: the live camera, or a picture chosen from the gallery. */
sealed interface ScanStart {
    data object Camera : ScanStart
    data class Picture(val uri: Uri) : ScanStart
}

private object ScanColors {
    val base = Color(0xFF0B0E0D)
    val ready = Color(0xFF3FC3A8)
    val searching = Color(0xFFE3BE55)
    val scrim = Color(0x99000000)
    val dim = Color(0xCCFFFFFF)
}

private enum class ScanStage { CAMERA, WORKING, CORNERS, RESULT, FAILED }

/**
 * 7.0.8 «اسکنر گزارش» (like CamScanner, fully offline): live camera with a green frame that follows the sheet and
 * takes the picture by itself once the phone is steady → the table cut at its outer border, flattened and cleaned →
 * a preview with the method menu, manual corners, «ذخیره در گالری» and «خواندن جدول». A gallery picture enters at
 * the processing step; a finished scan is left untouched by «خودکار».
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ReportScannerFlow(start: ScanStart, onRead: (Uri) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf(if (start is ScanStart.Camera) ScanStage.CAMERA else ScanStage.WORKING) }
    var source by remember { mutableStateOf<TableScanner.Source?>(null) }
    var fromCamera by remember { mutableStateOf(start is ScanStart.Camera) }
    var method by remember { mutableStateOf(TableScan.Method.AUTO) }
    var manualQuad by remember { mutableStateOf<DocumentDetector.Quad?>(null) }
    var outcome by remember { mutableStateOf<TableScan.Outcome?>(null) }
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    var working by remember { mutableStateOf("در حال آماده‌سازی تصویر…") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // 7.1.0 «صاف‌کن هوشمند» (UVDoc): installed? / download progress 0..1 / last download error.
    var smartInstalled by remember { mutableStateOf(UvDocModel.installed(context)) }
    var smartProgress by remember { mutableStateOf<Float?>(null) }
    var smartError by remember { mutableStateOf("") }
    var smartJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) { onDispose { TableScanner.discardCaptures(context) } }

    fun fail(text: String) { message = text; stage = ScanStage.FAILED }

    fun run(src: TableScanner.Source, m: TableScan.Method, quad: DocumentDetector.Quad?) {
        stage = ScanStage.WORKING
        val smartFor = m == TableScan.Method.AUTO || m == TableScan.Method.CURVED || (quad != null && m != TableScan.Method.PHOTO)
        working = when {
            m == TableScan.Method.READY -> "بدون تغییر…"
            smartFor && smartInstalled && m != TableScan.Method.AUTO -> "بریدن جدول، صاف‌کردن (با صاف‌کن هوشمند) و پاک‌سازی… چند ثانیه"
            else -> "بریدن جدول، صاف‌کردن و پاک‌سازی…"
        }
        scope.launch {
            try {
                val (o, bmp) = withContext(Dispatchers.Default) {
                    val smart = if (!smartFor) null else UvDocModel.engine(context)?.let { engine ->
                        runCatching { TableScan.Smart(src.color, engine, TableCheck::of) }.getOrNull()
                    }
                    val o = if (quad != null && m != TableScan.Method.READY) TableScan.processQuad(src.luma, quad, m, smart)
                    else TableScan.process(src.luma, src.paper, m, smart)
                    o to (o.page?.let { ScannerBitmaps.toBitmap(it, TableScanner.PREVIEW_LONG_EDGE) } ?: src.preview)
                }
                outcome = o; shown = bmp; message = ""; stage = ScanStage.RESULT
            } catch (e: OutOfMemoryError) {
                fail("حافظهٔ گوشی برای این عکس کافی نبود؛ عکس را با وضوح کمتر بگیرید.")
            } catch (e: Exception) {
                fail("پردازش تصویر انجام نشد: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun load(uri: Uri, camera: Boolean) {
        fromCamera = camera
        stage = ScanStage.WORKING
        working = "در حال آماده‌سازی تصویر…"
        scope.launch {
            val src = try {
                withContext(Dispatchers.IO) { TableScanner.load(context, uri) }
            } catch (e: OutOfMemoryError) {
                fail("تصویر باز نشد: حافظهٔ گوشی برای این عکس کافی نبود."); return@launch
            } catch (e: TableScanner.LoadException) {
                fail("تصویر باز نشد: ${e.message}"); return@launch
            } catch (e: Exception) {
                fail("تصویر باز نشد: ${e.javaClass.simpleName}: ${e.message ?: ""}"); return@launch
            }
            source = src; manualQuad = null
            run(src, method, null)
        }
    }

    LaunchedEffect(start) { if (start is ScanStart.Picture) load(start.uri, camera = false) }

    Dialog(onDismissRequest = {
        when {
            busy -> Unit
            stage == ScanStage.CORNERS -> stage = ScanStage.RESULT
            else -> onDismiss()
        }
    }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag("vision-scanner"),
            color = ScanColors.base, contentColor = Color.White) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.testTag("vision-scanner-close")) {
                        Icon(Icons.Outlined.Close, "بستن اسکنر", tint = Color.White)
                    }
                    Text(when (stage) {
                        ScanStage.CAMERA -> "اسکن گزارش"
                        ScanStage.CORNERS -> "تنظیم گوشه‌های جدول"
                        else -> "صفحهٔ اسکن‌شده"
                    }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                }
                when (stage) {
                    ScanStage.CAMERA -> LiveCamera(Modifier.weight(1f).fillMaxWidth(),
                        onCaptured = { file -> load(Uri.fromFile(file), camera = true) },
                        onFailed = { fail(it) })
                    ScanStage.WORKING -> Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = ScanColors.ready)
                        Spacer(Modifier.height(12.dp))
                        Text(working, textAlign = TextAlign.Center)
                    }
                    ScanStage.FAILED -> Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(message, textAlign = TextAlign.Center, modifier = Modifier.testTag("vision-scanner-error"))
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (fromCamera || start is ScanStart.Camera) Button(onClick = { stage = ScanStage.CAMERA }) { Text("عکس دوباره") }
                            OutlinedButton(onClick = onDismiss) { Text("بستن", color = Color.White) }
                        }
                    }
                    ScanStage.CORNERS -> {
                        val src = source
                        if (src == null) Text("تصویری نیست.", Modifier.weight(1f).padding(24.dp)) else {
                            val o = outcome
                            val initial = manualQuad ?: o?.frame ?: o?.paper ?: insetQuad(src.luma)
                            CornerEditor(src, initial, onCancel = { stage = ScanStage.RESULT }, onConfirm = { q ->
                                manualQuad = q
                                if (method == TableScan.Method.READY || method == TableScan.Method.AUTO) method = TableScan.Method.CURVED
                                run(src, method, q)
                            })
                        }
                    }
                    ScanStage.RESULT -> {
                        val src = source; val o = outcome; val bmp = shown
                        if (src == null || o == null || bmp == null) Text("تصویری نیست.", Modifier.weight(1f).padding(24.dp)) else ResultStage(
                            bitmap = bmp, original = src.preview, outcome = o, method = method, busy = busy, message = message, fromCamera = fromCamera,
                            smart = SmartUi(smartInstalled, smartProgress, smartError, supported = UvDocNative.available()),
                            onSmartDownload = {
                                if (smartJob?.isActive != true) {
                                    smartError = ""; smartProgress = 0f
                                    smartJob = scope.launch {
                                        try {
                                            withContext(Dispatchers.IO) {
                                                UvDocModel.download(context, onProgress = { done, total -> smartProgress = done.toFloat() / total })
                                            }
                                            smartInstalled = UvDocModel.installed(context)
                                            smartProgress = null
                                            if (!UvDocNative.available()) {
                                                smartError = "مدل دانلود شد ولی موتور صاف‌کن روی این گوشی بارگذاری نشد."
                                            } else if (method == TableScan.Method.CURVED || method == TableScan.Method.AUTO) {
                                                run(src, method, manualQuad.takeIf { method == TableScan.Method.CURVED })
                                            }
                                        } catch (e: kotlinx.coroutines.CancellationException) {
                                            smartProgress = null
                                            throw e
                                        } catch (e: Exception) {
                                            smartProgress = null
                                            smartError = UvDocModel.describe(e)
                                        }
                                    }
                                }
                            },
                            onSmartCancel = { smartJob?.cancel(); smartJob = null; smartProgress = null },
                            onSmartDelete = {
                                UvDocModel.delete(context); smartInstalled = false; smartError = ""
                            },
                            onMethod = { m ->
                                method = m
                                run(src, m, if (m == TableScan.Method.PHOTO || m == TableScan.Method.CURVED) manualQuad else null)
                            },
                            onCorners = { stage = ScanStage.CORNERS },
                            onRetake = { stage = ScanStage.CAMERA },
                            onDiscard = { if (fromCamera) stage = ScanStage.CAMERA else onDismiss() },
                            onSave = {
                                busy = true
                                scope.launch {
                                    message = try {
                                        withContext(Dispatchers.IO) {
                                            // 7.1.2: the saved picture loses the dark paper/desk edge around the table
                                            // (only bands outside the frame; the reader keeps the page as shown).
                                            val page = o.page ?: src.luma
                                            val clean = runCatching { TableScan.forGallery(page) }.getOrNull()
                                            TableScanner.saveToGallery(context, clean ?: page) +
                                                (if (clean != null) " · $GALLERY_EDGE_NOTE" else "")
                                        }
                                    } catch (e: Exception) { "ذخیره در گالری انجام نشد: ${e.message ?: ""}" }
                                    busy = false
                                }
                            },
                            onRead = {
                                busy = true
                                scope.launch {
                                    try {
                                        val uri = withContext(Dispatchers.IO) {
                                            val page = o.page
                                            // An untouched gallery scan goes to the reader exactly as it was picked.
                                            if (page == null && !fromCamera) src.uri else TableScanner.forReader(context, page ?: src.luma, src.preview)
                                        }
                                        busy = false
                                        onRead(uri)
                                    } catch (e: Exception) {
                                        busy = false
                                        message = "آماده‌سازی برای خواندن انجام نشد: ${e.message ?: ""}"
                                    }
                                }
                            })
                    }
                }
            }
        }
    }
}

private fun insetQuad(g: Gray): DocumentDetector.Quad {
    val mx = g.w * 0.08f; val my = g.h * 0.08f
    return DocumentDetector.Quad(floatArrayOf(mx, g.w - mx, g.w - mx, mx), floatArrayOf(my, my, g.h - my, g.h - my))
}

// ---------------------------------------------------------------------------------------------- live camera

/** Plain holder for values the analyzer callback compares across frames (not snapshot state). */
private class LiveMemory {
    var previous: Gray? = null
    var lastQuad: DocumentDetector.Quad? = null
    var stableSince: Long = -1L
}

@Composable
private fun LiveCamera(modifier: Modifier, onCaptured: (File) -> Unit, onFailed: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val controller = remember { LifecycleCameraController(context) }
    val analysis = remember { Executors.newSingleThreadExecutor() }
    val memory = remember { LiveMemory() }
    var live by remember { mutableStateOf<LiveFrame.Result?>(null) }
    var auto by remember { mutableStateOf(true) }
    var torch by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    var steady by remember { mutableFloatStateOf(0f) }
    var good by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf("برگه را کامل در کادر بیاورید") }
    val captured by rememberUpdatedState(onCaptured)
    val failed by rememberUpdatedState(onFailed)

    DisposableEffect(owner) {
        val main = ContextCompat.getMainExecutor(context)
        try {
            controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            val ratio = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
            controller.setPreviewResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
            controller.setImageCaptureResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio)
                .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build())
            controller.setImageAnalysisResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio)
                .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
            controller.setImageCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            controller.setImageAnalysisBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            controller.setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
            controller.setImageAnalysisAnalyzer(analysis) { proxy ->
                val result = try { LiveFrame.analyze(proxy) } catch (_: Throwable) { null } finally { proxy.close() }
                if (result != null) main.execute { live = result }
            }
            controller.bindToLifecycle(owner)
        } catch (e: Exception) {
            failed("دوربین باز نشد: ${e.message ?: e.javaClass.simpleName}")
        }
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            analysis.shutdown()
        }
    }

    fun capture() {
        if (capturing) return
        capturing = true
        val file = TableScanner.captureFile(context)
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        try {
            controller.takePicture(options, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    capturing = false
                    captured(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    capturing = false
                    file.delete()
                    failed("عکس گرفته نشد: ${exception.message ?: ""}")
                }
            })
        } catch (e: Exception) {
            capturing = false
            failed("عکس گرفته نشد: ${e.message ?: ""}")
        }
    }

    // Guidance + auto-capture: the sheet found, big enough, not tilted, sharp, lit, and still for one second.
    LaunchedEffect(live) {
        val r = live ?: return@LaunchedEffect
        val prev = memory.previous
        memory.previous = r.luma
        val moving = prev != null && ScanQuality.motionScore(prev, r.luma) > ScanQuality.MOTION_MEAN
        val q = r.quad
        val last = memory.lastQuad
        memory.lastQuad = q
        val still = q != null && last != null && q.maxCornerDistance(last) < 0.03f * max(r.width, r.height)
        hint = when {
            q == null -> "برگه را کامل در کادر بیاورید؛ روی زمینهٔ تیره‌تر بهتر پیدا می‌شود"
            r.quality.isTooDark -> "نور کم است؛ چراغ را روشن کنید"
            r.quality.hasGlare -> "بازتاب نور روی برگه است؛ زاویه را کمی عوض کنید"
            r.coverage < 0.25f -> "نزدیک‌تر بیایید"
            r.tilted -> "گوشی را موازی برگه نگه دارید"
            moving || !still -> "گوشی را ثابت نگه دارید"
            r.quality.isBlurry -> "تصویر تار است؛ روی برگه ضربه بزنید تا فوکوس شود"
            else -> if (auto) "ثابت بمانید… عکس گرفته می‌شود" else "آماده؛ دکمهٔ عکس را بزنید"
        }
        good = q != null && !r.quality.isTooDark && !r.quality.isBlurry && r.coverage >= 0.25f && !r.tilted && !moving && still
        val now = SystemClock.uptimeMillis()
        if (good) {
            if (memory.stableSince < 0) memory.stableSince = now
            steady = ((now - memory.stableSince) / STEADY_MS.toFloat()).coerceAtMost(1f)
            if (auto && !capturing && now - memory.stableSince >= STEADY_MS) { memory.stableSince = -1L; steady = 0f; capture() }
        } else {
            memory.stableSince = -1L; steady = 0f
        }
    }

    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    this.controller = controller
                }
            }, modifier = Modifier.fillMaxSize().testTag("vision-scanner-preview"))
            Canvas(Modifier.fillMaxSize()) {
                val r = live ?: return@Canvas
                val q = r.quad ?: return@Canvas
                // FIT_CENTER: the 4:3 analysis frame and the preview show the same field of view.
                val scale = min(size.width / r.width, size.height / r.height)
                val ox = (size.width - r.width * scale) / 2f
                val oy = (size.height - r.height * scale) / 2f
                val path = Path().apply {
                    moveTo(ox + q.x[0] * scale, oy + q.y[0] * scale)
                    for (i in 1..3) lineTo(ox + q.x[i] * scale, oy + q.y[i] * scale)
                    close()
                }
                val colour = if (good) ScanColors.ready else ScanColors.searching
                drawPath(path, colour.copy(alpha = 0.18f))
                drawPath(path, colour, style = Stroke(width = 5f))
            }
            if (capturing) Box(Modifier.fillMaxSize().background(Color(0x66FFFFFF)))
            Text(hint, Modifier.align(Alignment.TopCenter).padding(12.dp).background(ScanColors.scrim, CircleShape)
                .padding(horizontal = 14.dp, vertical = 6.dp).testTag("vision-scanner-hint"), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { torch = !torch; runCatching { controller.enableTorch(torch) } }) {
                Icon(if (torch) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff, "چراغ قوه", tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(84.dp)) {
                CircularProgressIndicator(progress = { steady }, modifier = Modifier.fillMaxSize(), color = ScanColors.ready,
                    strokeWidth = 4.dp, trackColor = Color(0x33FFFFFF))
                Box(Modifier.size(64.dp).clip(CircleShape).background(if (capturing) Color.Gray else Color.White)
                    .clickable(enabled = !capturing) { capture() }.testTag("vision-scanner-shutter"))
            }
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Switch(auto, { auto = it }, Modifier.testTag("vision-scanner-auto"))
                Text("خودکار", style = MaterialTheme.typography.labelSmall, color = ScanColors.dim)
            }
        }
        Text("برای بزرگ‌نمایی دو انگشت را باز کنید؛ برای فوکوس روی برگه ضربه بزنید.", Modifier.fillMaxWidth().padding(bottom = 8.dp),
            style = MaterialTheme.typography.labelSmall, color = ScanColors.dim, textAlign = TextAlign.Center)
    }
}

private const val STEADY_MS = 1000L

// ---------------------------------------------------------------------------------------------- result

@Composable
private fun ColumnScope.ResultStage(
    bitmap: Bitmap, original: Bitmap, outcome: TableScan.Outcome, method: TableScan.Method, busy: Boolean, message: String, fromCamera: Boolean,
    smart: SmartUi, onSmartDownload: () -> Unit, onSmartCancel: () -> Unit, onSmartDelete: () -> Unit,
    onMethod: (TableScan.Method) -> Unit, onCorners: () -> Unit, onRetake: () -> Unit, onSave: () -> Unit, onRead: () -> Unit,
    onDiscard: () -> Unit = {},
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val before = remember(original) { original.asImageBitmap() }
    // 7.1.1 before/after: while a finger rests on the preview, the photo as captured is shown instead of the result.
    val comparable = outcome.page != null && original !== bitmap
    var holding by remember(bitmap) { mutableStateOf(false) }
    val showOriginal = comparable && holding
    Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black).then(
        if (!comparable) Modifier else Modifier.pointerInput(bitmap) {
            detectTapGestures(onPress = { holding = true; try { tryAwaitRelease() } finally { holding = false } })
        })) {
        Image(if (showOriginal) before else image,
            if (showOriginal) "عکس اصلی، پیش از اسکن" else "پیش‌نمایش صفحهٔ اسکن‌شده",
            Modifier.fillMaxSize().testTag(if (showOriginal) "vision-scanner-original" else "vision-scanner-result"),
            contentScale = ContentScale.Fit)
        if (comparable) Text(if (showOriginal) "عکس اصلی (قبل)" else "برای دیدن عکس اصلی، انگشت را روی تصویر نگه دارید",
            style = MaterialTheme.typography.labelSmall, color = Color.White,
            modifier = Modifier.align(Alignment.TopCenter).padding(6.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 3.dp).testTag("vision-scanner-compare-hint"))
    }
    // 7.3.0 board 03: the settings live in a light bottom sheet — method as a segmented button, the processing as short
    // chips («جزئیات» opens the rest), the tools as one row of icons with short labels, «خواندن جدول» always last and wide.
    var details by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.outlineVariant))
            ReaderSegmented(TableScan.Method.entries.toList(), method, { m ->
                when (m) {
                    TableScan.Method.AUTO -> "خودکار"; TableScan.Method.READY -> "آماده"
                    TableScan.Method.PHOTO -> "عکس"; TableScan.Method.CURVED -> "خم‌شده"
                }
            }, { m -> "vision-scanner-method-${m.name.lowercase()}" }, { m -> if (!busy && m != method) onMethod(m) }, enabled = !busy)
            val chips = (if (method == TableScan.Method.AUTO) listOf(outcome.method.labelFa) else emptyList()) +
                outcome.notes.filter { it.length <= 26 } + (if (smart.installed) listOf("UVDoc") else emptyList()) +
                "%.1f ثانیه".format(java.util.Locale.US, outcome.elapsedMs / 1000.0)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                chips.forEachIndexed { i, c ->
                    val tint = if (i == 0 && method == TableScan.Method.AUTO) ScanColors.searching else ScanColors.ready
                    Text(c, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.clip(CircleShape).background(tint.copy(alpha = 0.22f)).padding(horizontal = 10.dp, vertical = 4.dp))
                }
            }
            Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { details = !details }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("جزئیات", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(if (details) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val parts = (if (method == TableScan.Method.AUTO) listOf("انتخاب خودکار: ${outcome.method.labelFa}") else emptyList()) +
                outcome.notes + "${outcome.elapsedMs} میلی‌ثانیه"
            if (details) {
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("vision-scanner-notes"))
                SmartDewarpRow(smart, busy, onSmartDownload, onSmartCancel, onSmartDelete)
            } else if (smart.progress != null || smart.error.isNotEmpty()) SmartDewarpRow(smart, busy, onSmartDownload, onSmartCancel, onSmartDelete)
            if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("vision-scanner-message"))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ScanTool(Icons.Outlined.Crop, "گوشه‌ها", !busy, "vision-scanner-corners", onCorners)
                if (fromCamera) ScanTool(Icons.Outlined.PhotoCamera, "عکس دوباره", !busy, "vision-scanner-retake", onRetake)
                ScanTool(Icons.Outlined.SaveAlt, "ذخیره", !busy, "vision-scanner-save", onSave)
                ScanTool(Icons.Outlined.DeleteOutline, "حذف", !busy, "vision-scanner-discard", onDiscard, danger = true)
            }
            Button(onClick = onRead, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("vision-scanner-read"),
                shape = RoundedCornerShape(20.dp)) {
                Icon(Icons.Outlined.GridOn, null); Spacer(Modifier.width(8.dp)); Text("خواندن جدول", fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** One tool of board 03: a round tinted icon with a short label under it (never a vertical word wrap). */
@Composable
private fun ScanTool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, tag: String, onClick: () -> Unit, danger: Boolean = false) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, onClick = onClick).padding(6.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = tint.copy(alpha = if (enabled) 1f else 0.4f))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
    }
}

/** 7.1.0: what the result screen shows about the optional UVDoc model. */
private data class SmartUi(val installed: Boolean, val progress: Float?, val error: String, val supported: Boolean = true)

/**
 * «صاف‌کن هوشمند»: not installed → one download button with the size (nothing is fetched until it is pressed);
 * downloading → progress + cancel (a later press resumes); installed → a short status and «حذف».
 */
@Composable
private fun SmartDewarpRow(smart: SmartUi, busy: Boolean, onDownload: () -> Unit, onCancel: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("vision-scanner-smart"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val progress = smart.progress
        when {
            progress != null -> {
                Text("دانلود صاف‌کن هوشمند… ${(progress * 100).toInt()}٪ از ${UvDocModel.SIZE_FA}", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = onCancel) { Text("لغو", color = MaterialTheme.colorScheme.primary) }
                }
            }
            !smart.supported && !smart.installed -> Text(
                "صاف‌کن هوشمند (UVDoc) فقط روی گوشی‌های ۶۴ بیتی اجرا می‌شود؛ روی این گوشی صاف‌کردن با خطوط جدول انجام می‌شود.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("vision-scanner-smart-unsupported"))
            smart.installed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("صاف‌کن هوشمند (UVDoc) نصب است؛ «برگهٔ خم‌شده» از آن استفاده می‌کند و «خودکار» فقط وقتی صاف‌سازی با خطوط مطمئن نباشد.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = onDelete, enabled = !busy, modifier = Modifier.testTag("vision-scanner-smart-delete")) { Text("حذف", color = MaterialTheme.colorScheme.primary) }
            }
            else -> {
                Text("برای برگه‌های خیلی خم‌شده یا تاخورده: صاف‌کن هوشمند آفلاین (UVDoc). فقط یک بار دانلود می‌شود و عکس‌ها از گوشی خارج نمی‌شوند. (UVDoc · مجوز ${UvDocModel.LICENSE})",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onDownload, enabled = !busy, modifier = Modifier.testTag("vision-scanner-smart-download")) {
                    Text("دانلود صاف‌کن هوشمند (${UvDocModel.SIZE_FA})", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (smart.error.isNotEmpty()) Text(smart.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("vision-scanner-smart-error"))
    }
}

// ---------------------------------------------------------------------------------------------- corners

/** Plain holder shared by the draw scope and the gesture handler (not snapshot state). */
private class EditorViewSize {
    var w: Float = 1f
    var h: Float = 1f
}

/** Four draggable corners over the colour preview, with a 2.4× loupe above the finger (as in the report scanner). */
@Composable
private fun ColumnScope.CornerEditor(src: TableScanner.Source, initial: DocumentDetector.Quad, onCancel: () -> Unit,
    onConfirm: (DocumentDetector.Quad) -> Unit) {
    val imgW = src.luma.w.toFloat(); val imgH = src.luma.h.toFloat()
    val image = remember(src) { src.preview.asImageBitmap() }
    val auto = remember(initial) { List(4) { Offset(initial.x[it], initial.y[it]) } }
    var corners by remember(initial) { mutableStateOf(auto) }
    var dragPoint by remember { mutableStateOf<Offset?>(null) }
    val view = remember { EditorViewSize() }

    Box(Modifier.weight(1f).fillMaxWidth()) {
        Canvas(Modifier.fillMaxSize().testTag("vision-scanner-crop")
            .onSizeChanged { view.w = it.width.toFloat(); view.h = it.height.toFloat() }
            .pointerInput(initial) {
                var dragged: Int? = null
                detectDragGestures(
                    onDragStart = { start ->
                        val scale = min(view.w / imgW, view.h / imgH)
                        val ox = (view.w - imgW * scale) / 2f
                        val oy = (view.h - imgH * scale) / 2f
                        val touch = Offset((start.x - ox) / scale, (start.y - oy) / scale)
                        val c = corners
                        val nearest = c.indices.minByOrNull { (c[it] - touch).getDistance() }
                        dragged = nearest?.takeIf { (c[it] - touch).getDistance() <= 90f / scale }
                        dragPoint = if (dragged != null) start else null
                    },
                    onDragEnd = { dragged = null; dragPoint = null },
                    onDragCancel = { dragged = null; dragPoint = null },
                    onDrag = { change, amount ->
                        val i = dragged ?: return@detectDragGestures
                        change.consume()
                        val scale = min(view.w / imgW, view.h / imgH)
                        corners = corners.toMutableList().also {
                            it[i] = Offset((it[i].x + amount.x / scale).coerceIn(0f, imgW - 1f), (it[i].y + amount.y / scale).coerceIn(0f, imgH - 1f))
                        }
                        dragPoint = change.position
                    },
                )
            }) {
            val scale = min(size.width / imgW, size.height / imgH)
            val dw = imgW * scale; val dh = imgH * scale
            val ox = (size.width - dw) / 2f; val oy = (size.height - dh) / 2f
            drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(image.width, image.height),
                dstOffset = IntOffset(ox.toInt(), oy.toInt()), dstSize = IntSize(dw.toInt(), dh.toInt()))
            val c = corners
            fun pt(p: Offset) = Offset(ox + p.x * scale, oy + p.y * scale)
            val outline = Path().apply { moveTo(pt(c[0]).x, pt(c[0]).y); for (k in 1..3) lineTo(pt(c[k]).x, pt(c[k]).y); close() }
            val outside = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                moveTo(pt(c[0]).x, pt(c[0]).y); for (k in 1..3) lineTo(pt(c[k]).x, pt(c[k]).y); close()
            }
            drawPath(outside, ScanColors.scrim)
            drawPath(outline, ScanColors.ready, style = Stroke(width = 4f))
            for (p in c) { val q = pt(p); drawCircle(Color.White, radius = 18f, center = q); drawCircle(ScanColors.ready, radius = 11f, center = q) }
            val finger = dragPoint ?: return@Canvas
            val r = 58.dp.toPx()
            val centre = Offset(finger.x, finger.y - 118.dp.toPx())
            val zoom = 2.4f
            val half = (r / (zoom * scale)).coerceAtLeast(4f)
            val bmpScale = image.width / imgW
            val sx = (((finger.x - ox) / scale - half) * bmpScale).toInt().coerceAtLeast(0)
            val sy = (((finger.y - oy) / scale - half) * bmpScale).toInt().coerceAtLeast(0)
            val sw = (2 * half * bmpScale).toInt()
            clipPath(Path().apply { addOval(Rect(centre.x - r, centre.y - r, centre.x + r, centre.y + r)) }) {
                drawImage(image, srcOffset = IntOffset(sx, sy),
                    srcSize = IntSize(sw.coerceIn(1, (image.width - sx).coerceAtLeast(1)), sw.coerceIn(1, (image.height - sy).coerceAtLeast(1))),
                    dstOffset = IntOffset((centre.x - r).toInt(), (centre.y - r).toInt()), dstSize = IntSize((2 * r).toInt(), (2 * r).toInt()))
            }
            drawCircle(ScanColors.ready, radius = r, center = centre, style = Stroke(width = 3f))
            drawLine(ScanColors.ready, Offset(centre.x - r / 2, centre.y), Offset(centre.x + r / 2, centre.y), strokeWidth = 1.5f)
            drawLine(ScanColors.ready, Offset(centre.x, centre.y - r / 2), Offset(centre.x, centre.y + r / 2), strokeWidth = 1.5f)
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("گوشه‌ها را روی چهار گوشهٔ خط دور جدول بگذارید.", style = MaterialTheme.typography.bodySmall, color = ScanColors.dim,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onCancel) { Text("انصراف", color = Color.White) }
            if (corners != auto) IconButton(onClick = { corners = auto }) {
                Icon(Icons.Outlined.Refresh, "بازگرداندن کادر خودکار", tint = ScanColors.ready)
            }
            Button(onClick = { onConfirm(DocumentDetector.Quad(FloatArray(4) { corners[it].x }, FloatArray(4) { corners[it].y })) },
                modifier = Modifier.weight(1f).testTag("vision-scanner-crop-confirm"),
                colors = ButtonDefaults.buttonColors(containerColor = ScanColors.ready, contentColor = ScanColors.base)) {
                Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("تأیید گوشه‌ها")
            }
        }
    }
}

/** 7.1.2: shown after «ذخیره در گالری» when [TableScan.forGallery] removed a dark edge from the saved picture. */
private const val GALLERY_EDGE_NOTE = "سایهٔ تیرهٔ لبهٔ کاغذ در تصویر ذخیره‌شده سفید شد"
