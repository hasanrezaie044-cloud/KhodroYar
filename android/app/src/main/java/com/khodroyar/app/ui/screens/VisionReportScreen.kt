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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import com.khodroyar.app.ui.components.ToolHeader
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.text.PersianInput
import com.khodroyar.app.ui.components.rememberCameraGate
import com.khodroyar.app.vision.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Big round PART B — «گزارش‌خوان هوشمند آفلاین». A separate tool: it never touches the assistants. The model
 * is downloaded only on an explicit tap, loaded only while a page is being read and freed when the screen
 * is left. Every value can be reviewed/edited; app records change only after a confirmation dialog.
 *
 * 7.3.0 (final design package, direction A «نیلی مدرن»): four steps — تصویر (board 02) → خواندن with the laser over the
 * user's own sheet (04) → summary (05), the review in a table drawn like the paper form (06) and the confirm page (07)
 * → مقایسه with the app (08), the full add-service form (09) and «ثبت یک‌جای کل فرم» (10). The reading itself is unchanged.
 */
private enum class ResultView { SUMMARY, REVIEW, CONFIRM, COMPARE, REGISTER }

@Composable
fun VisionReportScreen(vm: VisionReportViewModel = viewModel()) {
    val context = LocalContext.current
    val modelState by VisionModelManager.state.collectAsState()
    var notice by remember { mutableStateOf("") }
    // 7.0.8: both the camera and a gallery picture open the in-app report scanner (CameraX, fully offline).
    var scanStart by remember { mutableStateOf<ScanStart?>(null) }
    var view by remember { mutableStateOf(ResultView.SUMMARY) }
    var reviewProblemsOnly by remember { mutableStateOf(false) }
    var reviewJump by remember { mutableStateOf(false) }
    var saveTemplate by remember { mutableStateOf(true) }
    var askDiscard by remember { mutableStateOf(false) }
    // 8.0.0 «اسکن‌های قبلی»: the scan archive over the reader.
    var archiveOpen by rememberSaveable { mutableStateOf(false) }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { scanStart = ScanStart.Picture(it) } }
    val cameraGate = rememberCameraGate { notice = "بدون اجازهٔ دوربین، اسکنر باز نمی‌شود؛ عکس را می‌توانید از «گالری» انتخاب کنید." }
    fun openCamera() = cameraGate { scanStart = ScanStart.Camera }
    fun openGallery() { runCatching { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }

    LaunchedEffect(Unit) {
        VisionModelManager.refresh(context); vm.refreshMemoryCount(); vm.refreshArchiveCount()
        // 7.3.0: «دوربین» / «گالری» on the reader banner in Tools open the scanner straight away.
        when (ReaderLaunch.take()) {
            ReaderLaunch.Start.CAMERA -> openCamera()
            ReaderLaunch.Start.GALLERY -> openGallery()
            ReaderLaunch.Start.ARCHIVE -> archiveOpen = true
            null -> Unit
        }
    }
    DisposableEffect(Unit) { onDispose { vm.release() } }
    LaunchedEffect(vm.result == null) { if (vm.result == null) view = ResultView.SUMMARY }

    scanStart?.let { start ->
        ReportScannerFlow(start, onRead = { uri ->
            scanStart = null
            vm.chooseImage(uri)
            if (modelState is VisionModelManager.State.Ready) vm.read()
            else notice = "صفحه آماده است؛ برای خواندن، ابتدا مدل را دانلود کنید."
        }, onDismiss = { scanStart = null })
    }

    if (archiveOpen) {
        ScanArchiveScreen(vm.archiveStore, onClose = { archiveOpen = false; vm.refreshArchiveCount() }, onOpenInReader = { id ->
            vm.openArchived(id) { ok -> if (ok) { archiveOpen = false; view = ResultView.SUMMARY; notice = "برگه از بایگانی باز شد؛ چیزی دوباره خوانده نشد." } }
        })
        return
    }
    ToolHeader("", actions = {
        IconButton(onClick = { if (!vm.busy) archiveOpen = true }, modifier = Modifier.testTag("vision-open-archive")) {
            Icon(Icons.Outlined.History, "اسکن‌های قبلی")
        }
    })

    val read = vm.result
    val step = when {
        vm.busy -> ReaderStep.READ
        read == null -> ReaderStep.IMAGE
        view == ResultView.COMPARE -> ReaderStep.COMPARE
        view == ResultView.REGISTER -> ReaderStep.REGISTER
        else -> ReaderStep.REVIEW
    }
    androidx.activity.compose.BackHandler(enabled = read != null && !vm.busy && view != ResultView.SUMMARY) {
        view = when (view) {
            ResultView.REGISTER -> ResultView.COMPARE
            ResultView.COMPARE -> ResultView.CONFIRM
            ResultView.CONFIRM -> ResultView.REVIEW
            else -> ResultView.SUMMARY
        }
    }
    val diagnostics: @Composable () -> Unit = {
        if (vm.diagnosticLines.isNotEmpty() || vm.diagnostics != null) {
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
    }
    val messages = listOf(notice, vm.message).filter { it.isNotEmpty() }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ReaderStepper(step, reachable = { s ->
            !vm.busy && when (s) {
                ReaderStep.IMAGE -> read != null
                ReaderStep.READ -> false
                ReaderStep.REVIEW -> read != null
                ReaderStep.COMPARE -> read != null && vm.confirmed && vm.comparison != null
                ReaderStep.REGISTER -> read != null && vm.confirmed && vm.comparison != null
            }
        }, onStep = { s ->
            when (s) {
                ReaderStep.IMAGE -> askDiscard = true
                ReaderStep.REVIEW -> view = ResultView.SUMMARY
                ReaderStep.COMPARE -> view = ResultView.COMPARE
                ReaderStep.REGISTER -> view = ResultView.REGISTER
                ReaderStep.READ -> Unit
            }
        }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        if (messages.isNotEmpty()) Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            MessageCard(messages.joinToString("\n")) { notice = ""; vm.clearMessage() }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                vm.busy -> {
                    val photo = rememberPreview(vm.image, vm.quarterTurns)
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("vision-report-screen"),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        LaserScanStage(vm.pageBitmap, photo, vm.gridSize, vm.progress, onCancel = vm::cancel)
                        diagnostics()
                    }
                }
                read == null -> ImageStage(vm, modelState, onCamera = ::openCamera, onGallery = ::openGallery,
                    onDownload = { VisionModelManager.start(context)?.let { notice = it } }, diagnostics = diagnostics,
                    onArchive = { archiveOpen = true })
                view == ResultView.SUMMARY -> SummaryStage(read, vm.notes, vm.lastStats, onReview = { problems, jump ->
                    reviewProblemsOnly = problems; reviewJump = jump; view = ResultView.REVIEW
                }, diagnostics = diagnostics)
                view == ResultView.REVIEW -> FormReview(read, vm.pageBitmap, problemsOnly = reviewProblemsOnly, start = reviewJump,
                    onEdit = vm::editCell, onAccept = vm::confirmCell, onConfirmRow = vm::confirmRow, onInsertBelow = vm::insertRowBelow,
                    onDeleteRow = vm::deleteRow, onUndo = vm::undo, onConfirmPage = { view = ResultView.CONFIRM },
                    modifier = Modifier.testTag("vision-report-screen"))
                view == ResultView.CONFIRM -> ConfirmStage(read, templateAvailable = vm.signature != null, saveTemplate = saveTemplate,
                    onSaveTemplate = { saveTemplate = it }, confirmed = vm.confirmed,
                    onReview = { reviewProblemsOnly = false; reviewJump = true; view = ResultView.REVIEW },
                    onConfirm = { vm.confirmAndCompare(saveTemplate); view = ResultView.COMPARE }, diagnostics = diagnostics)
                view == ResultView.REGISTER && vm.comparison != null ->
                    RegisterStage(vm, vm.comparison!!, read, onNotice = { notice = it }, onBackToCompare = { view = ResultView.COMPARE })
                else -> {
                    val cmp = vm.comparison
                    if (cmp != null) CompareStage(vm, cmp, read, onNotice = { notice = it }) {
                        // 7.7 merged design: step 5 «ثبت» follows the comparison.
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button({ view = ResultView.REGISTER }, Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("vision-go-register"),
                                shape = RoundedCornerShape(20.dp)) { Text("ادامه: ثبت سرویس‌ها", fontWeight = FontWeight.Bold) }
                            PrivacyFooter()
                        }
                    }
                    else Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        if (vm.message.isEmpty()) CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        TextButton({ view = ResultView.CONFIRM }) { Text("بازگشت به تأیید جدول") }
                    }
                }
            }
        }
    }
    if (askDiscard) AlertDialog(onDismissRequest = { askDiscard = false },
        title = { Text("خواندن برگهٔ دیگر؟") },
        text = { Text("نتیجهٔ این برگه و اصلاح‌های آن کنار گذاشته می‌شود؛ سرویس‌های ثبت‌شده در برنامه دست نمی‌خورند.") },
        confirmButton = { TextButton({ askDiscard = false; vm.chooseImage(null) }, Modifier.testTag("vision-discard-confirm")) { Text("برگهٔ دیگر") } },
        dismissButton = { TextButton({ askDiscard = false }) { Text("انصراف") } })
}

/** The picked page as a small bitmap (after the user's «چرخش» turns), decoded off the main thread. */
@Composable
private fun rememberPreview(uri: Uri?, quarterTurns: Int): Bitmap? {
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
    return remember(preview, quarterTurns) {
        preview?.let { p ->
            if (quarterTurns % 4 == 0) p
            else runCatching { Bitmap.createBitmap(p, 0, 0, p.width, p.height, android.graphics.Matrix().apply { postRotate(quarterTurns * 90f) }, true) }.getOrDefault(p)
        }
    }
}

/** Board 02: model status in one line, the picture with two big buttons, the read method as a segmented button, «خواندن» fixed below. */
@Composable
private fun ImageStage(vm: VisionReportViewModel, modelState: VisionModelManager.State, onCamera: () -> Unit, onGallery: () -> Unit,
    onDownload: () -> Unit, diagnostics: @Composable () -> Unit, onArchive: () -> Unit = {}) {
    val context = LocalContext.current
    val ready = modelState is VisionModelManager.State.Ready
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("vision-report-screen"), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { ModelCard(modelState, onDownload = onDownload, onPause = { VisionModelManager.pause() }, onDelete = { VisionModelManager.delete(context) }) }
            item { ImageCard(vm.image, vm.quarterTurns, busy = vm.busy, onRotate = vm::rotate, onGallery = onGallery, onCamera = onCamera, onRemove = { vm.chooseImage(null) }) }
            item { ReadModeChooser(vm.mode) { vm.mode = it } }
            if (vm.archiveCount > 0) item { ArchiveEntry(vm.archiveCount, onArchive) }
            if (vm.memoryEntries > 0) item { ReadingMemoryLine(vm.memoryEntries, vm.memoryConfirmed, vm::clearMemory) }
            item { diagnostics() }
            item { PrivacyFooter() }
        }
        Surface(tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Button(onClick = vm::read, enabled = ready && vm.image != null, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("vision-read"),
                    shape = RoundedCornerShape(20.dp)) {
                    Icon(Icons.Outlined.DocumentScanner, null); Spacer(Modifier.width(8.dp)); Text("خواندن گزارش (آفلاین)", fontWeight = FontWeight.Bold)
                }
                val why = when {
                    !ready -> "برای خواندن، ابتدا مدل را دانلود کنید."
                    vm.image == null -> "اول یک تصویر انتخاب کنید"
                    else -> ""
                }
                if (why.isNotEmpty()) Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp).testTag("vision-read-why"))
            }
        }
    }
}

/** Board 05: three big numbers, the confidence bar, a template warning with «بررسی ستون‌ها», the columns and quick filters. */
@Composable
private fun SummaryStage(read: ReportRead, notes: List<String>, stats: String, onReview: (problemsOnly: Boolean, jump: Boolean) -> Unit,
    diagnostics: @Composable () -> Unit) {
    val cells = read.rows.sumOf { it.cells.size }.coerceAtLeast(1)
    val unread = read.rows.sumOf { r -> r.cells.count { !it.readable } }
    val unsure = read.rows.sumOf { r -> r.cells.count { it.readable && it.needsReview } }
    val sure = (cells - unread - unsure).coerceAtLeast(0)
    val problemRows = read.rows.count { it.needsReview }
    var filter by remember { mutableStateOf(0) }
    var details by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("vision-report-screen"), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                ReaderCard(tag = "vision-summary") {
                    Row(Modifier.fillMaxWidth()) {
                        BigNumber("${read.rows.size}", "ردیف خوانده شد", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        BigNumber("${read.uncertainCount}", "خانهٔ نامطمئن", ReaderColors.uncertain, Modifier.weight(1f))
                        BigNumber("${read.elapsedMs / 1000}ث", "زمان خواندن", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                    }
                    Text("${read.rows.size} ردیف خوانده شد · ${read.uncertainCount} مورد نامطمئن", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("vision-row-count"))
                    Row(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
                        if (unread > 0) Box(Modifier.weight(unread.toFloat()).fillMaxHeight().background(ReaderColors.unread))
                        if (unsure > 0) Box(Modifier.weight(unsure.toFloat()).fillMaxHeight().background(ReaderColors.uncertain))
                        if (sure > 0) Box(Modifier.weight(sure.toFloat()).fillMaxHeight().background(ReaderColors.checked))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("● مطمئن ${sure * 100 / cells}٪", style = MaterialTheme.typography.labelSmall, color = ReaderColors.checked)
                        Text("● نامطمئن ${unsure * 100 / cells}٪", style = MaterialTheme.typography.labelSmall, color = ReaderColors.uncertain)
                        Text("● ناخوانا ${unread * 100 / cells}٪", style = MaterialTheme.typography.labelSmall, color = ReaderColors.unread)
                    }
                }
            }
            if (read.templateNote.isNotEmpty()) item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(ReaderColors.uncertain.copy(alpha = 0.16f)).padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.WarningAmber, null, tint = ReaderColors.uncertain); Spacer(Modifier.width(8.dp))
                        Text("قالب: ${read.templateNote}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text("پیش از تأیید، ستون‌ها را بررسی کنید.", style = MaterialTheme.typography.bodySmall)
                    TextButton({ onReview(false, false) }, Modifier.testTag("vision-check-columns")) { Text("بررسی ستون‌ها") }
                }
            }
            if (read.headers.any { it.isNotBlank() }) item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ستون‌ها (راست به چپ)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    // 7.0.2: the column titles actually used, so a wrong header (e.g. the page's title box) is visible at once.
                    FlowChips(read)
                    Text("ستون‌ها (راست به چپ): " + read.headers.joinToString(" · ") { it.ifBlank { "—" } },
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("vision-headers"))
                }
            }
            item {
                ReaderSegmented(listOf(0, 1, 2), filter, { when (it) { 0 -> "همه ${read.rows.size}"; 1 -> "نامطمئن ${read.uncertainCount}"; else -> "مشکل‌دار $problemRows" } },
                    { "vision-summary-filter-$it" }, { f -> filter = f; onReview(f == 2, f == 1) })
            }
            // 7.0.7: the sheet's «جمع» row is kept out of the trips; its sums check the columns (live while editing).
            if (read.totals.isNotEmpty()) item { ReaderCard { TotalsLines(read.totalChecks) } }
            item {
                ReaderCard(tag = "vision-run-details") {
                    Row(Modifier.fillMaxWidth().clickable { details = !details }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("جزئیات اجرا", fontWeight = FontWeight.Bold)
                            if (stats.isNotEmpty()) Text(stats, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (details) Int.MAX_VALUE else 2)
                        }
                        Icon(if (details) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                    }
                    if (details) {
                        if (read.templateNote.isNotEmpty()) Text("قالب: ${read.templateNote}", style = MaterialTheme.typography.bodySmall)
                        notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            item { diagnostics() }
        }
        Surface(tonalElevation = 2.dp) {
            Button({ onReview(false, read.uncertainCount > 0) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 54.dp)
                .testTag("vision-open-review"), shape = RoundedCornerShape(20.dp)) {
                Icon(Icons.Outlined.TableChart, null); Spacer(Modifier.width(8.dp)); Text("بازبینی در همان فرم", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowChips(read: ReportRead) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        read.headers.forEachIndexed { i, h ->
            val other = read.fields.getOrNull(i) == ReportField.OTHER && h.isBlank()
            Surface(shape = RoundedCornerShape(10.dp), color = if (other) ReaderColors.uncertain.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Text(h.ifBlank { read.fields.getOrNull(i)?.labelFa ?: "—" }, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun BigNumber(value: String, label: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Board 07: a checklist before comparing, the template switch, diagnostics in one card, the confirm button fixed below. */
@Composable
private fun ConfirmStage(read: ReportRead, templateAvailable: Boolean, saveTemplate: Boolean, onSaveTemplate: (Boolean) -> Unit, confirmed: Boolean,
    onReview: () -> Unit, onConfirm: () -> Unit, diagnostics: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("vision-report-screen"), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                ReaderCard(tag = "vision-confirm-checklist") {
                    Text("پیش از مقایسه با برنامه", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    CheckLine(Icons.Outlined.Check, ReaderColors.checked, "${read.rows.size} ردیف خوانده شد", null)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    if (read.uncertainCount > 0) {
                        CheckLine(Icons.Outlined.WarningAmber, ReaderColors.uncertain, "${read.uncertainCount} خانهٔ نامطمئن مانده", "بهتر است پیش از تأیید بررسی شوند") {
                            TextButton(onReview, Modifier.testTag("vision-confirm-review")) { Text("بررسی") }
                        }
                    } else CheckLine(Icons.Outlined.DoneAll, ReaderColors.checked, "همهٔ خانه‌ها بررسی شده‌اند", null)
                    val bad = read.totalChecks.count { !it.matches }
                    if (bad > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        CheckLine(Icons.Outlined.ErrorOutline, ReaderColors.unread, "جمع $bad ستون با ردیف «جمع» برگه نمی‌خواند", "یکی از خانه‌های آن ستون را بررسی کنید")
                    }
                    if (templateAvailable) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        CheckLine(Icons.Outlined.GridOn, MaterialTheme.colorScheme.primary, "ذخیرهٔ ساختار فرم به‌عنوان قالب", "خواندن بعدی سریع‌تر می‌شود") {
                            Switch(saveTemplate, onSaveTemplate, Modifier.testTag("vision-save-template"))
                        }
                    }
                }
            }
            item { diagnostics() }
            item { PrivacyFooter() }
        }
        Surface(tonalElevation = 2.dp) {
            Button(onConfirm, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 54.dp).testTag("vision-confirm"),
                enabled = read.rows.isNotEmpty(), shape = RoundedCornerShape(20.dp)) {
                Icon(Icons.Outlined.CompareArrows, null); Spacer(Modifier.width(8.dp))
                Text(if (confirmed) "مقایسهٔ دوباره با برنامه" else "تأیید جدول و مقایسه با برنامه", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun CheckLine(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: androidx.compose.ui.graphics.Color, title: String, sub: String?,
    trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ReaderBadge(icon, tint); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("روش خواندن", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        ReaderSegmented(ReportVisionPipeline.ReadMode.entries.toList(), mode, { m ->
            when (m) {
                ReportVisionPipeline.ReadMode.HYBRID -> "ترکیبی"
                ReportVisionPipeline.ReadMode.COLUMNS -> "ستونی"
                ReportVisionPipeline.ReadMode.BANDS -> "ردیفی"
            }
        }, { m -> "vision-mode-${m.name.lowercase()}" }, onChange)
        Text(when (mode) {
            ReportVisionPipeline.ReadMode.HYBRID -> "ترکیبی (پیشنهادی): ارقام بدون مدل، فقط عنوان‌ها و متن‌ها با مدل — سریع‌تر و دقیق‌تر"
            ReportVisionPipeline.ReadMode.COLUMNS -> "ستونی با مدل (۷.۰.۳): هر ستون جداگانه به مدل داده می‌شود"
            ReportVisionPipeline.ReadMode.BANDS -> "ردیفی (۷.۰.۲): هر چند ردیف یک‌جا به مدل داده می‌شود"
        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/** Board 02: the model in one line («مدل آفلاین آماده است» + «مدیریت»); download/progress only while it is needed. */
@Composable
private fun ModelCard(state: VisionModelManager.State, onDownload: () -> Unit, onPause: () -> Unit, onDelete: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    val primary = MaterialTheme.colorScheme.primary
    ReaderCard(tag = "vision-model-card") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ReaderBadge(Icons.Outlined.Memory, if (state is VisionModelManager.State.Ready) ReaderColors.checked else primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(when (state) {
                    is VisionModelManager.State.Ready -> "مدل آفلاین آماده است"
                    is VisionModelManager.State.Unsupported -> "مدل آفلاین روی این گوشی اجرا نمی‌شود"
                    is VisionModelManager.State.Downloading, is VisionModelManager.State.Verifying -> "در حال آماده‌سازی مدل آفلاین"
                    else -> "مدل آفلاین دانلود نشده"
                }, fontWeight = FontWeight.Bold)
                Text("Qwen3-VL-2B · Q4_K_M · ${VisionFormat.size(VisionModelManifest.totalBytes)}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton({ manage = !manage }, Modifier.testTag("vision-model-manage")) { Text(if (manage) "بستن" else "مدیریت") }
        }
        when (state) {
            is VisionModelManager.State.Unsupported -> Text(state.reason, Modifier.testTag("vision-model-unsupported"), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
            is VisionModelManager.State.NotDownloaded -> {
                Text("حجم دانلود ${VisionFormat.size(state.missingBytes)}؛ فضای آزاد ${VisionFormat.size(state.freeBytes)}." +
                    if (state.partialBytes > 0) " (${VisionFormat.size(state.partialBytes)} از قبل دانلود شده)" else "",
                    Modifier.testTag("vision-model-missing"), style = MaterialTheme.typography.bodySmall)
                Text("فقط با زدن دکمه دانلود می‌شود؛ ترجیحاً با Wi-Fi. بعداً هر زمان قابل حذف است.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onDownload, Modifier.fillMaxWidth().testTag("vision-model-download"), shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Outlined.Download, null); Spacer(Modifier.width(8.dp))
                    Text(if (state.partialBytes > 0) "ادامهٔ دانلود" else "دانلود مدل (${VisionFormat.size(state.missingBytes)})")
                }
            }
            is VisionModelManager.State.Downloading -> {
                Text("در حال دانلود فایل ${state.fileIndex + 1} از ${state.fileCount}: ${VisionFormat.size(state.overallDone)} از ${VisionFormat.size(state.overallTotal)}",
                    style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { (state.overallDone.toDouble() / state.overallTotal).toFloat() }, Modifier.fillMaxWidth().testTag("vision-model-progress"))
                OutlinedButton(onPause, Modifier.fillMaxWidth().testTag("vision-model-pause")) { Text("توقف موقت") }
            }
            is VisionModelManager.State.Verifying -> {
                Text("در حال بررسی درستی فایل (SHA-256)…", style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is VisionModelManager.State.Paused -> {
                Text("متوقف: ${VisionFormat.size(state.overallDone)} از ${VisionFormat.size(state.overallTotal)}. ${state.message}", Modifier.testTag("vision-model-paused"),
                    style = MaterialTheme.typography.bodySmall)
                Button(onDownload, Modifier.fillMaxWidth().testTag("vision-model-resume")) { Text("ادامهٔ دانلود") }
            }
            is VisionModelManager.State.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Button(onDownload, Modifier.fillMaxWidth().testTag("vision-model-retry")) { Text("دانلود دوباره") }
            }
            is VisionModelManager.State.Ready -> if (manage) Text("آماده · ${VisionFormat.size(state.bytesOnDisk)} روی گوشی · موتور ${VisionModelManifest.RUNTIME_VERSION}",
                Modifier.testTag("vision-model-ready"), style = MaterialTheme.typography.bodySmall)
        }
        if (manage) {
            Text("مدل ${VisionModelManifest.MODEL_NAME} · Q4_K_M + mmproj Q8_0 · مجوز ${VisionModelManifest.LICENSE}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/** Board 02: «تصویر گزارش» with a dashed empty frame (or the picked page) and two big buttons — دوربین and گالری. */
@Composable
private fun ImageCard(uri: Uri?, quarterTurns: Int, busy: Boolean, onRotate: () -> Unit, onGallery: () -> Unit, onCamera: () -> Unit, onRemove: () -> Unit) {
    val shown = rememberPreview(uri, quarterTurns)
    val outline = MaterialTheme.colorScheme.outlineVariant
    ReaderCard(tag = "vision-image-card") {
        Text("تصویر گزارش", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("یک صفحه · بهتر است کل برگه در کادر باشد", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 7.0.1: the preview shows the photo exactly as it will be read (after the user's «چرخش» turns).
        if (shown != null) {
            Box(Modifier.fillMaxWidth()) {
                Image(shown.asImageBitmap(), "پیش‌نمایش گزارش", Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(12.dp)).testTag("vision-preview"),
                    contentScale = ContentScale.Fit)
                Row(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                    FilledTonalIconButton(onRotate, Modifier.testTag("vision-image-rotate"), enabled = !busy) { Icon(Icons.Outlined.RotateRight, "چرخش ۹۰ درجه") }
                    FilledTonalIconButton(onRemove, Modifier.testTag("vision-image-remove"), enabled = !busy) { Icon(Icons.Outlined.DeleteOutline, "حذف تصویر") }
                }
            }
        } else if (uri == null) {
            Box(Modifier.fillMaxWidth().height(130.dp).drawBehind {
                drawRoundRect(outline, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f, 10f))),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()))
            }, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.DocumentScanner, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("هنوز تصویری انتخاب نشده", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onCamera, Modifier.weight(1f).heightIn(min = 52.dp).testTag("vision-pick-camera"), enabled = !busy, shape = RoundedCornerShape(16.dp)) {
                Icon(Icons.Outlined.PhotoCamera, null); Spacer(Modifier.width(6.dp)); Text("دوربین", maxLines = 1, fontWeight = FontWeight.Bold)
            }
            FilledTonalButton(onGallery, Modifier.weight(1f).heightIn(min = 52.dp).testTag("vision-pick-gallery"), enabled = !busy, shape = RoundedCornerShape(16.dp)) {
                Icon(Icons.Outlined.PhotoLibrary, null); Spacer(Modifier.width(6.dp)); Text(if (uri == null) "گالری" else "تعویض", maxLines = 1, fontWeight = FontWeight.Bold)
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
private fun PrivacyFooter() {
    Text("پردازش کاملاً روی گوشی انجام می‌شود؛ تصویر و محتوای گزارش به هیچ سروری فرستاده نمی‌شود. گزارش عیب‌یابی فقط روی گوشی " +
        "می‌ماند و تنها با زدن «ذخیرهٔ فایل» یا «ارسال فایل» از برنامه بیرون می‌رود. " +
        "مدل فقط هنگام خواندن در حافظه بارگذاری و بلافاصله آزاد می‌شود. دقت روی گوشی واقعی هنوز سنجیده نشده است.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("vision-privacy"))
}

/** 8.0.0: «اسکن‌های قبلی» on the image step — every earlier page, reopened without scanning again. */
@Composable
private fun ArchiveEntry(count: Int, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth().testTag("vision-archive-entry")) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.History, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("اسکن‌های قبلی", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                Text("$count برگه با تصویر اصلی، داده‌ها و فرم · بدون اسکن دوباره", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, null)
        }
    }
}
