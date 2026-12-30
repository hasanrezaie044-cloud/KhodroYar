package com.khodroyar.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.text.PersianInput
import com.khodroyar.app.vision.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Big round PART B — «گزارش‌خوان هوشمند آفلاین». A separate tool: it never touches the assistants. The model
 * is downloaded only on an explicit tap, loaded only while a page is being read and freed when the screen
 * is left. Every value can be reviewed/edited; app records change only after a confirmation dialog.
 */
@Composable
fun VisionReportScreen(vm: VisionReportViewModel = viewModel()) {
    val context = LocalContext.current
    val modelState by VisionModelManager.state.collectAsState()
    var notice by remember { mutableStateOf("") }
    var cameraTarget by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(Unit) { VisionModelManager.refresh(context); vm.refreshMemoryCount() }
    DisposableEffect(Unit) { onDispose { vm.release() } }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.chooseImage(it) } }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val target = cameraTarget
        if (ok && target != null) vm.chooseImage(target)
        cameraTarget = null
    }
    fun openCamera() {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("vision-camera-") }?.forEach { it.delete() }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(dir, "vision-camera-${UUID.randomUUID()}.jpg"))
        cameraTarget = uri
        runCatching { camera.launch(uri) }.onFailure { notice = "دوربین باز نشد." }
    }

    LazyColumn(Modifier.fillMaxSize().testTag("vision-report-screen"), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ModelCard(modelState, onDownload = { VisionModelManager.start(context)?.let { notice = it } },
            onPause = { VisionModelManager.pause() }, onDelete = { VisionModelManager.delete(context) }) }
        item {
            ImageCard(vm.image, vm.quarterTurns, busy = vm.busy, onRotate = vm::rotate,
                onGallery = { runCatching { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } },
                onCamera = ::openCamera, onRemove = { vm.chooseImage(null) })
        }
        item {
            val ready = modelState is VisionModelManager.State.Ready
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.busy) {
                    val p = vm.progress
                    Text(p?.stage?.labelFa ?: "در حال آماده‌سازی…", style = MaterialTheme.typography.titleSmall)
                    if (p != null && p.total > 0) {
                        LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, Modifier.fillMaxWidth().testTag("vision-progress"))
                        Text(p.detail.ifEmpty { "بخش ${p.done + 1} از ${p.total} · ${p.rowsRead} ردیف خوانده شد" }, style = MaterialTheme.typography.bodySmall)
                    } else LinearProgressIndicator(Modifier.fillMaxWidth().testTag("vision-progress"))
                    OutlinedButton(onClick = vm::cancel, Modifier.fillMaxWidth().testTag("vision-cancel")) { Text("توقف") }
                } else {
                    ReadModeChooser(vm.mode) { vm.mode = it }
                    Button(onClick = vm::read, enabled = ready && vm.image != null, modifier = Modifier.fillMaxWidth().testTag("vision-read")) {
                        Icon(Icons.Outlined.DocumentScanner, null); Spacer(Modifier.width(8.dp)); Text("خواندن گزارش (آفلاین)")
                    }
                    if (!ready) Text("برای خواندن، ابتدا مدل را دانلود کنید.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (vm.memoryEntries > 0) ReadingMemoryLine(vm.memoryEntries, vm.memoryConfirmed, vm::clearMemory)
                }
            }
        }
        if (notice.isNotEmpty() || vm.message.isNotEmpty()) item {
            MessageCard(listOf(notice, vm.message).filter { it.isNotEmpty() }.joinToString("\n")) { notice = ""; vm.clearMessage() }
        }
        vm.result?.let { read ->
            item { SummaryCard(read, vm.notes, vm.lastStats) }
            items(read.rows, key = { "row-${it.index}" }) { row ->
                RowCard(row, onEdit = { c, text -> vm.editCell(row.index, c, text) }, onDelete = { vm.deleteRow(row.index) })
            }
            item {
                var saveTemplate by remember { mutableStateOf(true) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (vm.signature != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(saveTemplate, { saveTemplate = it }, Modifier.testTag("vision-save-template"))
                        Text("ساختار این فرم به‌عنوان قالب ذخیره شود", style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(onClick = { vm.confirmAndCompare(saveTemplate) }, enabled = read.rows.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().testTag("vision-confirm")) {
                        Text(if (vm.confirmed) "مقایسهٔ دوباره با برنامه" else "تأیید جدول و مقایسه با برنامه")
                    }
                    if (read.uncertainCount > 0 && !vm.confirmed) Text("${read.uncertainCount} مورد نامطمئن (زرد) را پیش از تأیید بررسی کنید.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        vm.comparison?.let { cmp ->
            item { ComparisonHeader(cmp) }
            items(cmp.items, key = { "cmp-${it.group}-${it.row?.index}-${it.app?.id}" }) { item ->
                ComparisonCard(item,
                    onInsert = { type, km -> vm.insertFromReport(requireNotNull(item.row), type, km) { notice = it } },
                    onApplyKm = { km -> vm.applyKm(requireNotNull(item.app).id, km) { notice = it } })
            }
        }
        if (vm.diagnosticLines.isNotEmpty() || vm.diagnostics != null) item {
            DiagnosticsCard(vm.diagnosticLines, busy = vm.busy, exporting = vm.exporting,
                onSave = { vm.exportDiagnostics(share = false) {} },
                onShare = {
                    vm.exportDiagnostics(share = true) { uri ->
                        val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching { context.startActivity(Intent.createChooser(send, "ارسال فایل گزارش عیب‌یابی").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { notice = "برنامه‌ای برای اشتراک‌گذاری پیدا نشد." }
                    }
                },
                onCopy = {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("KhodroYar vision log", vm.diagnosticText()))
                    notice = "متن گزارش کپی شد."
                })
        }
        item { PrivacyFooter() }
    }
}

/** 7.0.4: hybrid read (default; digits without the model), the 7.0.3 column read or the 7.0.2 band read — kept to compare in the diagnostic report. */
/** 7.0.6: how much the reading memory holds, with a confirmed «پاک کردن». */
@Composable
private fun ReadingMemoryLine(entries: Int, confirmed: Int, onClear: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().testTag("vision-memory"), verticalAlignment = Alignment.CenterVertically) {
        Text("حافظهٔ خواندن: $entries عنوان و واژه ($confirmed تأییدشده) · بدون مدل خوانده می‌شوند",
            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ ask = true }, Modifier.testTag("vision-memory-clear")) { Text("پاک کردن") }
    }
    if (ask) AlertDialog(onDismissRequest = { ask = false },
        title = { Text("پاک کردن حافظهٔ خواندن") },
        text = { Text("عنوان‌ها و واژه‌هایی که از برگه‌های قبلی یاد گرفته شده‌اند پاک می‌شوند و برگهٔ بعدی دوباره با مدل خوانده می‌شود.") },
        confirmButton = { TextButton({ ask = false; onClear() }, Modifier.testTag("vision-memory-clear-confirm")) { Text("پاک کردن") } },
        dismissButton = { TextButton({ ask = false }) { Text("انصراف") } })
}

@Composable
private fun ReadModeChooser(mode: ReportVisionPipeline.ReadMode, onChange: (ReportVisionPipeline.ReadMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("روش خواندن", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReportVisionPipeline.ReadMode.entries.forEach { m ->
                FilterChip(selected = mode == m, onClick = { onChange(m) }, label = { Text(m.labelFa) },
                    modifier = Modifier.testTag("vision-mode-${m.name.lowercase()}"))
            }
        }
    }
}

/**
 * 7.0.3 «گزارش عیب‌یابی»: every step of the current/last read, live. The full record (with every image the model saw,
 * prompts, raw answers and token probabilities) becomes ONE zip only when the user taps «ذخیره» or «ارسال».
 */
@Composable
private fun DiagnosticsCard(lines: List<String>, busy: Boolean, exporting: Boolean, onSave: () -> Unit, onShare: () -> Unit, onCopy: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth().testTag("vision-diagnostics")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.BugReport, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("گزارش عیب‌یابی", fontWeight = FontWeight.Bold)
                    Text("${lines.size} رویداد" + if (busy) " · در حال ثبت…" else "", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton({ expanded = !expanded }, Modifier.testTag("vision-diagnostics-toggle")) { Text(if (expanded) "بستن" else "همه") }
            }
            val shown = if (expanded) lines.takeLast(600) else lines.takeLast(6)
            val scroll = rememberScrollState()
            LaunchedEffect(lines.size, expanded) { scroll.scrollTo(scroll.maxValue) }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(Modifier.fillMaxWidth().heightIn(max = if (expanded) 420.dp else 160.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                    .verticalScroll(scroll).padding(8.dp).testTag("vision-diagnostics-log")) {
                    shown.forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = if (" ERROR " in line) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onSave, enabled = !busy && !exporting, modifier = Modifier.weight(1f).testTag("vision-diagnostics-save")) { Text("ذخیرهٔ فایل") }
                OutlinedButton(onShare, enabled = !busy && !exporting, modifier = Modifier.weight(1f).testTag("vision-diagnostics-share")) { Text("ارسال فایل") }
                OutlinedButton(onCopy, enabled = lines.isNotEmpty(), modifier = Modifier.testTag("vision-diagnostics-copy")) { Text("کپی") }
            }
            if (exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("فایل شامل همهٔ مراحل، تصویر دقیق هر تکه‌ای که به مدل داده شد، دستورها، پاسخ خام مدل با احتمال هر توکن و جدول نهایی است. " +
                "فقط روی گوشی نگه داشته می‌شود تا خودتان «ذخیره» یا «ارسال» را بزنید (محل ذخیره: ${VisionDiagnosticsExport.placeLabel()}).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ModelCard(state: VisionModelManager.State, onDownload: () -> Unit, onPause: () -> Unit, onDelete: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth().testTag("vision-model-card")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Memory, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("مدل آفلاین ${VisionModelManifest.MODEL_NAME}", fontWeight = FontWeight.Bold)
                    Text("Q4_K_M + mmproj Q8_0 · مجوز ${VisionModelManifest.LICENSE} · ${VisionFormat.size(VisionModelManifest.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            when (state) {
                is VisionModelManager.State.Unsupported -> Text(state.reason, Modifier.testTag("vision-model-unsupported"), color = MaterialTheme.colorScheme.error)
                is VisionModelManager.State.NotDownloaded -> {
                    Text("وضعیت: دانلود نشده. حجم دانلود ${VisionFormat.size(state.missingBytes)}؛ فضای آزاد ${VisionFormat.size(state.freeBytes)}." +
                        if (state.partialBytes > 0) " (${VisionFormat.size(state.partialBytes)} از قبل دانلود شده)" else "",
                        Modifier.testTag("vision-model-missing"))
                    Text("فقط با زدن دکمه دانلود می‌شود؛ ترجیحاً با Wi-Fi. بعداً هر زمان قابل حذف است.", style = MaterialTheme.typography.bodySmall)
                    Button(onDownload, Modifier.fillMaxWidth().testTag("vision-model-download")) {
                        Icon(Icons.Outlined.Download, null); Spacer(Modifier.width(8.dp))
                        Text(if (state.partialBytes > 0) "ادامهٔ دانلود" else "دانلود مدل (${VisionFormat.size(state.missingBytes)})")
                    }
                }
                is VisionModelManager.State.Downloading -> {
                    Text("در حال دانلود فایل ${state.fileIndex + 1} از ${state.fileCount}: ${VisionFormat.size(state.overallDone)} از ${VisionFormat.size(state.overallTotal)}")
                    LinearProgressIndicator(progress = { (state.overallDone.toDouble() / state.overallTotal).toFloat() }, Modifier.fillMaxWidth().testTag("vision-model-progress"))
                    OutlinedButton(onPause, Modifier.fillMaxWidth().testTag("vision-model-pause")) { Text("توقف موقت") }
                }
                is VisionModelManager.State.Verifying -> {
                    Text("در حال بررسی درستی فایل (SHA-256)…"); LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is VisionModelManager.State.Paused -> {
                    Text("متوقف: ${VisionFormat.size(state.overallDone)} از ${VisionFormat.size(state.overallTotal)}. ${state.message}", Modifier.testTag("vision-model-paused"))
                    Button(onDownload, Modifier.fillMaxWidth().testTag("vision-model-resume")) { Text("ادامهٔ دانلود") }
                }
                is VisionModelManager.State.Failed -> {
                    Text(state.message, color = MaterialTheme.colorScheme.error)
                    Button(onDownload, Modifier.fillMaxWidth().testTag("vision-model-retry")) { Text("دانلود دوباره") }
                }
                is VisionModelManager.State.Ready -> {
                    Text("آماده · ${VisionFormat.size(state.bytesOnDisk)} روی گوشی · موتور ${VisionModelManifest.RUNTIME_VERSION}", Modifier.testTag("vision-model-ready"))
                }
            }
            if (state is VisionModelManager.State.Ready || state is VisionModelManager.State.Paused || state is VisionModelManager.State.Failed ||
                (state is VisionModelManager.State.NotDownloaded && state.partialBytes > 0)) {
                TextButton({ confirmDelete = true }, Modifier.testTag("vision-model-delete")) {
                    Icon(Icons.Outlined.DeleteOutline, null); Spacer(Modifier.width(6.dp)); Text("حذف فایل‌های مدل")
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("حذف مدل آفلاین؟") },
        text = { Text("فقط فایل‌های مدل پاک می‌شوند؛ سرویس‌ها، تنظیمات و سایر اطلاعات برنامه دست‌نخورده می‌مانند.") },
        confirmButton = { TextButton({ confirmDelete = false; onDelete() }, Modifier.testTag("vision-model-delete-confirm")) { Text("حذف") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("انصراف") } })
}

@Composable
private fun ImageCard(uri: Uri?, quarterTurns: Int, busy: Boolean, onRotate: () -> Unit, onGallery: () -> Unit, onCamera: () -> Unit, onRemove: () -> Unit) {
    val context = LocalContext.current
    var preview by remember(uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) {
        preview = uri?.let { u ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, b) }
                    var s = 1; while (maxOf(b.outWidth, b.outHeight) / (s * 2) >= 900) s *= 2
                    context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
                }.getOrNull()
            }
        }
    }
    ElevatedCard(Modifier.fillMaxWidth().testTag("vision-image-card")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("تصویر گزارش (یک صفحه)", fontWeight = FontWeight.Bold)
            // 7.0.1: the preview shows the photo exactly as it will be read (after the user's «چرخش» turns).
            val shown = remember(preview, quarterTurns) {
                preview?.let { p ->
                    if (quarterTurns % 4 == 0) p
                    else runCatching { Bitmap.createBitmap(p, 0, 0, p.width, p.height, android.graphics.Matrix().apply { postRotate(quarterTurns * 90f) }, true) }.getOrDefault(p)
                }
            }
            shown?.let { Image(it.asImageBitmap(), "پیش‌نمایش گزارش", Modifier.fillMaxWidth().heightIn(max = 320.dp).testTag("vision-preview"), contentScale = ContentScale.Fit) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onGallery, Modifier.weight(1f).testTag("vision-pick-gallery"), enabled = !busy) {
                    Icon(Icons.Outlined.PhotoLibrary, null); Spacer(Modifier.width(6.dp)); Text(if (uri == null) "گالری" else "تعویض", maxLines = 1)
                }
                OutlinedButton(onCamera, Modifier.weight(1f).testTag("vision-pick-camera"), enabled = !busy) {
                    Icon(Icons.Outlined.PhotoCamera, null); Spacer(Modifier.width(6.dp)); Text("دوربین", maxLines = 1)
                }
                if (uri != null) IconButton(onRotate, Modifier.testTag("vision-image-rotate"), enabled = !busy) { Icon(Icons.Outlined.RotateRight, "چرخش ۹۰ درجه") }
                if (uri != null) IconButton(onRemove, Modifier.testTag("vision-image-remove"), enabled = !busy) { Icon(Icons.Outlined.DeleteOutline, "حذف تصویر") }
            }
        }
    }
}

@Composable
private fun MessageCard(text: String, onClose: () -> Unit) {
    Card(Modifier.fillMaxWidth().testTag("vision-message"), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
            IconButton(onClose) { Icon(Icons.Outlined.Close, "بستن") }
        }
    }
}

@Composable
private fun SummaryCard(read: ReportRead, notes: List<String>, stats: String) {
    ElevatedCard(Modifier.fillMaxWidth().testTag("vision-summary")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${read.rows.size} ردیف خوانده شد · ${read.uncertainCount} مورد نامطمئن", fontWeight = FontWeight.Bold, modifier = Modifier.testTag("vision-row-count"))
            // 7.0.2: the column titles actually used, so a wrong header (e.g. the page's title box) is visible at once.
            if (read.headers.any { it.isNotBlank() }) Text("ستون‌ها (راست به چپ): " + read.headers.joinToString(" · ") { it.ifBlank { "—" } },
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("vision-headers"))
            if (read.templateNote.isNotEmpty()) Text("قالب: ${read.templateNote}", style = MaterialTheme.typography.bodySmall)
            // 7.0.7: the sheet's «جمع» row is kept out of the trips; its sums check the columns (live while editing).
            if (read.totals.isNotEmpty()) TotalsLines(read.totalChecks)
            notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            if (stats.isNotEmpty()) Text(stats, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("روی هر خانه بزنید تا اصلاح شود. خانه‌های زرد نیاز به بررسی دارند؛ خانهٔ خالی خالی می‌ماند و هرگز صفر نمی‌شود.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * 7.0.7: «ردیف جمع برگه» — each printed sum against the sum of the rows. Columns whose printed sum and row sum are
 * both 0 (the hotel/food/toll columns of most months) are not listed unless they disagree.
 */
@Composable
private fun TotalsLines(checks: List<ReportTotals.Check>) {
    val shown = checks.filter { !it.matches || (ReportTotals.number(it.printed)?.signum() ?: 1) != 0 }
    val bad = checks.count { !it.matches }
    Column(Modifier.testTag("vision-totals"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("ردیف «جمع» برگه جزو ردیف‌ها حساب نشد؛ با جمع ردیف‌ها مقایسه شد:", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        shown.forEach { t ->
            val name = t.header.ifBlank { "ستون ${t.column + 1}" }
            val ok = t.matches
            Text(
                if (ok) "✓ $name: ${t.printed} (برابر جمع ردیف‌ها)"
                else "✗ $name: برگه ${t.printed} · جمع ردیف‌ها ${t.sum ?: "؟ (خانهٔ نامعتبر در ستون)"} — یکی از خانه‌های این ستون را بررسی کنید",
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("vision-total-${t.column}"),
            )
        }
        if (bad == 0 && shown.size < checks.size) Text("ستون‌های دیگر جمع: ۰ (برابر)", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RowCard(row: ReportRowRead, onEdit: (Int, String) -> Unit, onDelete: () -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) }
    OutlinedCard(Modifier.fillMaxWidth().testTag("vision-row-${row.index}")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ردیف ${row.index}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (row.needsReview) Icon(Icons.Outlined.ErrorOutline, "نیاز به بررسی", tint = MaterialTheme.colorScheme.error)
                IconButton(onDelete, Modifier.testTag("vision-row-delete-${row.index}")) { Icon(Icons.Outlined.DeleteOutline, "حذف ردیف") }
            }
            if (row.issue.isNotEmpty()) Text(row.issue, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            row.cells.forEachIndexed { c, cell ->
                val bg = if (cell.needsReview) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surface
                Row(Modifier.fillMaxWidth().background(bg, RoundedCornerShape(8.dp)).clickable { editing = c }
                    .padding(horizontal = 8.dp, vertical = 4.dp).testTag("vision-cell-${row.index}-$c"), verticalAlignment = Alignment.CenterVertically) {
                    Text(cell.header.ifBlank { cell.field.labelFa }, Modifier.weight(0.4f), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(when { !cell.readable -> "ناخوانا"; cell.value.isEmpty() -> "—"; else -> cell.value }, Modifier.weight(0.45f))
                    Text("${(cell.confidence * 100).toInt()}٪", Modifier.weight(0.15f), style = MaterialTheme.typography.labelSmall)
                }
                if (cell.issue.isNotEmpty()) Text(cell.issue, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
    editing?.let { c ->
        val cell = row.cells[c]
        var text by remember(c) { mutableStateOf(cell.value.ifEmpty { cell.raw }) }
        AlertDialog(onDismissRequest = { editing = null },
            title = { Text("اصلاح «${cell.header.ifBlank { cell.field.labelFa }}»") },
            text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().testTag("vision-cell-edit"), singleLine = true,
                supportingText = { Text("خالی بگذارید اگر خانه در گزارش خالی است.") }) },
            confirmButton = { TextButton({ onEdit(c, text); editing = null }, Modifier.testTag("vision-cell-save")) { Text("ذخیره") } },
            dismissButton = { TextButton({ editing = null }) { Text("انصراف") } })
    }
}

@Composable
private fun ComparisonHeader(cmp: VisionReportComparison.Result) {
    ElevatedCard(Modifier.fillMaxWidth().testTag("vision-compare-summary")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("مقایسه با برنامه (${cmp.start} تا ${cmp.end})", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VisionReportComparison.Group.entries.forEach { g ->
                    AssistChip(onClick = {}, label = { Text("${g.labelFa}: ${cmp.count(g)}") }, modifier = Modifier.testTag("vision-compare-${g.name}"))
                }
            }
            Text("هیچ چیزی خودکار حذف یا جایگزین نمی‌شود؛ افزودن یا اصلاح فقط با تأیید شما.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ComparisonCard(item: VisionReportComparison.Item, onInsert: (ServiceType, Double) -> Unit, onApplyKm: (Double) -> Unit) {
    var dialog by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.group.labelFa, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (item.suspicious) Text("مشکوک", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
            }
            item.row?.let { r -> Text("گزارش: ردیف ${r.index} · ${r.date} · ${r.value(ReportField.TIME)} · ${r.value(ReportField.KM)} کیلومتر · ${r.value(ReportField.ORIGIN)} ← ${r.value(ReportField.DESTINATION)}", style = MaterialTheme.typography.bodySmall) }
            item.app?.let { a -> Text("برنامه: ${a.date} · ${a.startTime} · ${PersianInput.display(java.math.BigDecimal.valueOf(a.km))} کیلومتر · ${a.label} · ${a.origin} ← ${a.destination}", style = MaterialTheme.typography.bodySmall) }
            item.reasons.forEach { Text("• $it", style = MaterialTheme.typography.labelSmall) }
            when (item.group) {
                VisionReportComparison.Group.REPORT_ONLY -> if (item.row != null && PersianInput.date(item.row.date) != null)
                    TextButton({ dialog = true }, Modifier.testTag("vision-insert-${item.row.index}")) { Text("افزودن به برنامه…") }
                VisionReportComparison.Group.CONFLICT -> if (item.row?.km != null && item.app != null)
                    TextButton({ dialog = true }, Modifier.testTag("vision-fix-${item.row.index}")) { Text("اصلاح کیلومتر در برنامه…") }
                else -> Unit
            }
        }
    }
    if (!dialog) return
    val row = item.row ?: return
    if (item.group == VisionReportComparison.Group.REPORT_ONLY) {
        var type by remember { mutableStateOf(VisionTypeGuess.guess(row.value(ReportField.SERVICE_TYPE))) }
        var kmText by remember { mutableStateOf(row.value(ReportField.KM)) }
        AlertDialog(onDismissRequest = { dialog = false }, title = { Text("افزودن سرویس از گزارش") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("تاریخ ${row.date} · ساعت ${row.value(ReportField.TIME).ifEmpty { "ثبت نشده" }} · ${row.value(ReportField.ORIGIN)} ← ${row.value(ReportField.DESTINATION)}")
                    OutlinedTextField(kmText, { kmText = it }, label = { Text("کیلومتر") }, singleLine = true, modifier = Modifier.testTag("vision-insert-km"))
                    Text("نوع سرویس:")
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(ServiceType.NIGHT, ServiceType.REQUEST, ServiceType.HOLIDAY, ServiceType.MISSION).forEach { t ->
                            FilterChip(t == type, { type = t }, label = { Text(t.label) })
                        }
                    }
                    Text("ساعت کار ثبت نمی‌شود (در گزارش نیست)؛ بعداً در جزئیات سرویس قابل اصلاح است.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                val km = PersianInput.decimal(kmText)?.toDouble()
                TextButton({ if (km != null) { dialog = false; onInsert(type, km) } }, enabled = km != null, modifier = Modifier.testTag("vision-insert-confirm")) { Text("ثبت") }
            },
            dismissButton = { TextButton({ dialog = false }) { Text("انصراف") } })
    } else {
        val km = row.km?.toDouble() ?: return
        AlertDialog(onDismissRequest = { dialog = false }, title = { Text("اصلاح کیلومتر؟") },
            text = { Text("کیلومتر این سرویس در برنامه از ${item.app?.km?.let { PersianInput.display(java.math.BigDecimal.valueOf(it)) }} به ${PersianInput.display(java.math.BigDecimal.valueOf(km))} (مطابق گزارش) تغییر می‌کند. سایر فیلدها دست نمی‌خورند.") },
            confirmButton = { TextButton({ dialog = false; onApplyKm(km) }, Modifier.testTag("vision-fix-confirm")) { Text("اصلاح") } },
            dismissButton = { TextButton({ dialog = false }) { Text("انصراف") } })
    }
}

@Composable
private fun PrivacyFooter() {
    Text("پردازش کاملاً روی گوشی انجام می‌شود؛ تصویر و محتوای گزارش به هیچ سروری فرستاده نمی‌شود. گزارش عیب‌یابی فقط روی گوشی " +
        "می‌ماند و تنها با زدن «ذخیرهٔ فایل» یا «ارسال فایل» از برنامه بیرون می‌رود. " +
        "مدل فقط هنگام خواندن در حافظه بارگذاری و بلافاصله آزاد می‌شود. دقت روی گوشی واقعی هنوز سنجیده نشده است.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("vision-privacy"))
}
