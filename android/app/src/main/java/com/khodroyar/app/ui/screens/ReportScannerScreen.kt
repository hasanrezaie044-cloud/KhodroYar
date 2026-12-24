package com.khodroyar.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.khodroyar.app.scanner.DocumentScanner
import com.khodroyar.app.scanner.core.DocumentDetector
import com.khodroyar.app.workreport.ReportScanState
import com.khodroyar.app.workreport.WorkReportViewModel

/** Colours of the dark crop/review surface (ported from the source app's OverlayColors). */
private object ScanOverlay {
    val base = Color(0xFF0B0E0D)
    val detecting = Color(0xFF3FC3A8)
    val caution = Color(0xFFE3BE55)
    val scrim = Color(0x99000000)
}

/**
 * Optional on-device scanner: crop (manual four-corner adjustment with a magnifier) →
 * preview → explicit confirmation. Nothing replaces the imported page until «تأیید و
 * افزودن»; «بدون اسکن» keeps the page exactly as imported.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ReportScannerDialog(vm: WorkReportViewModel, state: ReportScanState) {
    val saving = state.stage == ReportScanState.Stage.SAVING
    // Only the back button can dismiss (outside clicks are off): from review it returns to the
    // corner editor; while saving it does nothing so a half-written scan is never abandoned.
    Dialog(onDismissRequest = {
        when {
            saving -> Unit
            state.stage == ReportScanState.Stage.REVIEW -> vm.editScanCorners()
            else -> vm.closeScanner()
        }
    }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag("report-scanner"), color = ScanOverlay.base, contentColor = Color.White) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = vm::closeScanner, enabled = !saving) { Icon(Icons.Outlined.Close, "بستن اسکنر", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text("اسکن صفحه", style = MaterialTheme.typography.titleMedium)
                        Text(state.pageName + if (state.queued > 0) " · ${state.queued} صفحهٔ دیگر" else "",
                            style = MaterialTheme.typography.labelSmall, color = Color(0xCCFFFFFF), maxLines = 1)
                    }
                }
                when (state.stage) {
                    ReportScanState.Stage.CROP -> CropStage(vm, state)
                    ReportScanState.Stage.REVIEW -> ReviewStage(vm, state)
                    ReportScanState.Stage.FAILED -> Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(state.message, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = vm::skipScan, modifier = Modifier.testTag("report-scan-continue")) {
                            Text(if (state.queued > 0) "ادامه با صفحهٔ بعد" else "ادامه بدون اسکن")
                        }
                    }
                    else -> Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = ScanOverlay.detecting)
                        Spacer(Modifier.height(12.dp))
                        Text(state.message.ifBlank { "در حال پردازش…" }, textAlign = TextAlign.Center)
                        if (!saving) TextButton(onClick = vm::skipScan) { Text("بدون اسکن", color = Color.White) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CropStage(vm: WorkReportViewModel, state: ReportScanState) {
    val preview = state.preview ?: return
    val detection = state.detection
    val imgW = state.sourceWidth.toFloat().coerceAtLeast(1f)
    val imgH = state.sourceHeight.toFloat().coerceAtLeast(1f)
    val image = remember(preview) { preview.asImageBitmap() }
    fun toOffsets(q: DocumentDetector.Quad?) = q?.let { List(4) { i -> Offset(it.x[i], it.y[i]) } }
    val auto = remember(state.pageId, detection) { toOffsets(detection?.quad) }
    var corners by remember(state.pageId, detection) { mutableStateOf(toOffsets(state.quad) ?: auto) }
    var dragPoint by remember(state.pageId) { mutableStateOf<Offset?>(null) }
    val confidence = detection?.confidence?.takeIf { it.size == 4 } ?: List(4) { 0.5f }
    val view = remember { ScanViewSize() }

    Box(Modifier.weight(1f).fillMaxWidth()) {
        Canvas(Modifier.fillMaxSize().testTag("report-scan-crop")
            .onSizeChanged { view.w = it.width.toFloat(); view.h = it.height.toFloat() }
            .pointerInput(state.pageId, detection) {
                var dragged: Int? = null
                detectDragGestures(
                    onDragStart = { start ->
                        val scale = minOf(view.w / imgW, view.h / imgH)
                        val ox = (view.w - imgW * scale) / 2f
                        val oy = (view.h - imgH * scale) / 2f
                        val touch = Offset((start.x - ox) / scale, (start.y - oy) / scale)
                        val c: List<Offset> = corners.orEmpty()
                        val nearest = c.indices.minByOrNull { (c[it] - touch).getDistance() }
                        // A touch has to be near a handle: dragging the page's middle never teleports a corner.
                        dragged = nearest?.takeIf { (c[it] - touch).getDistance() <= 90f / scale }
                        dragPoint = if (dragged != null) start else null
                    },
                    onDragEnd = { dragged = null; dragPoint = null },
                    onDragCancel = { dragged = null; dragPoint = null },
                    onDrag = { change, amount ->
                        val i = dragged ?: return@detectDragGestures
                        val c = corners ?: return@detectDragGestures
                        change.consume()
                        val scale = minOf(view.w / imgW, view.h / imgH)
                        corners = c.toMutableList().also {
                            it[i] = Offset((it[i].x + amount.x / scale).coerceIn(0f, imgW - 1f), (it[i].y + amount.y / scale).coerceIn(0f, imgH - 1f))
                        }
                        dragPoint = change.position
                    },
                )
            }) {
            val scale = minOf(size.width / imgW, size.height / imgH)
            val dw = imgW * scale
            val dh = imgH * scale
            val ox = (size.width - dw) / 2f
            val oy = (size.height - dh) / 2f
            drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(image.width, image.height),
                dstOffset = IntOffset(ox.toInt(), oy.toInt()), dstSize = IntSize(dw.toInt(), dh.toInt()))
            val c = corners ?: return@Canvas
            fun pt(p: Offset) = Offset(ox + p.x * scale, oy + p.y * scale)
            val outline = Path().apply { moveTo(pt(c[0]).x, pt(c[0]).y); for (k in 1..3) lineTo(pt(c[k]).x, pt(c[k]).y); close() }
            val outside = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                moveTo(pt(c[0]).x, pt(c[0]).y); for (k in 1..3) lineTo(pt(c[k]).x, pt(c[k]).y); close()
            }
            drawPath(outside, ScanOverlay.scrim)
            drawPath(outline, ScanOverlay.detecting, style = Stroke(width = 4f))
            for ((i, p) in c.withIndex()) {
                val q = pt(p)
                drawCircle(Color.White, radius = 18f, center = q)
                drawCircle(if (confidence[i] < DocumentScanner.WEAK_CORNER) ScanOverlay.caution else ScanOverlay.detecting, radius = 11f, center = q)
            }
            // 2.4× loupe above the finger: the corner being moved is always under it.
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
            drawCircle(ScanOverlay.detecting, radius = r, center = centre, style = Stroke(width = 3f))
            drawLine(ScanOverlay.detecting, Offset(centre.x - r / 2, centre.y), Offset(centre.x + r / 2, centre.y), strokeWidth = 1.5f)
            drawLine(ScanOverlay.detecting, Offset(centre.x, centre.y - r / 2), Offset(centre.x, centre.y + r / 2), strokeWidth = 1.5f)
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(state.message, style = MaterialTheme.typography.bodySmall, color = Color(0xCCFFFFFF), textAlign = TextAlign.Center,
            modifier = Modifier.testTag("report-scan-hint"))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = vm::skipScan, modifier = Modifier.testTag("report-scan-skip")) { Text("بدون اسکن", color = Color.White) }
            if (auto != null && corners != auto) IconButton(onClick = { corners = auto }) {
                Icon(Icons.Outlined.Refresh, "بازگرداندن کادر خودکار", tint = ScanOverlay.detecting)
            }
            Button(onClick = {
                val c = corners ?: return@Button
                vm.confirmScanCrop(DocumentDetector.Quad(FloatArray(4) { c[it].x }, FloatArray(4) { c[it].y }))
            }, enabled = corners != null, modifier = Modifier.weight(1f).testTag("report-scan-crop-confirm"),
                colors = ButtonDefaults.buttonColors(containerColor = ScanOverlay.detecting, contentColor = ScanOverlay.base)) {
                Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("تأیید کادر")
            }
        }
    }
}

@Composable
private fun ColumnScope.ReviewStage(vm: WorkReportViewModel, state: ReportScanState) {
    val review = state.review ?: return
    val image = remember(review) { review.asImageBitmap() }
    Image(image, "پیش‌نمایش صفحهٔ اسکن‌شده", Modifier.weight(1f).fillMaxWidth().background(Color.Black).testTag("report-scan-preview"),
        contentScale = ContentScale.Fit)
    Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            DocumentScanner.Output.entries.forEach { output ->
                FilterChip(selected = state.output == output, onClick = { vm.setScanOutput(output) },
                    label = { Text(output.labelFa) }, modifier = Modifier.testTag("report-scan-output-${output.name.lowercase()}"))
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = vm::rotateScan) { Icon(Icons.Outlined.RotateRight, "چرخش ۹۰ درجه", tint = Color.White) }
        }
        Text("${state.outputWidth}×${state.outputHeight} پیکسل · ${state.message}", style = MaterialTheme.typography.labelSmall,
            color = Color(0xCCFFFFFF), modifier = Modifier.testTag("report-scan-notes"))
        Text("عکس اصلی حذف نمی‌شود و از فهرست صفحه‌ها قابل بازگرداندن است.", style = MaterialTheme.typography.labelSmall, color = Color(0xCCFFFFFF))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = vm::editScanCorners) {
                Icon(Icons.Outlined.Crop, null, Modifier.size(18.dp), tint = Color.White); Spacer(Modifier.width(4.dp)); Text("گوشه‌ها", color = Color.White)
            }
            OutlinedButton(onClick = vm::skipScan, modifier = Modifier.testTag("report-scan-keep-original")) { Text("عکس اصلی", color = Color.White) }
            Button(onClick = vm::acceptScan, modifier = Modifier.weight(1f).testTag("report-scan-accept"),
                colors = ButtonDefaults.buttonColors(containerColor = ScanOverlay.detecting, contentColor = ScanOverlay.base)) {
                Text("تأیید و افزودن")
            }
        }
    }
}

/** Plain holder shared by the draw scope and the gesture handler (not snapshot state). */
private class ScanViewSize {
    var w: Float = 1f
    var h: Float = 1f
}
