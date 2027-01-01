package com.khodroyar.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.backup.BackupFiles
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.vision.ReportRead
import com.khodroyar.app.vision.archive.ReportReadCodec
import com.khodroyar.app.vision.archive.ScanArchive
import com.khodroyar.app.vision.archive.ScanFile
import com.khodroyar.app.vision.archive.ScanRecord
import com.khodroyar.app.workreport.company.CompanyFormBuilder
import com.khodroyar.app.workreport.company.CompanyFormDocument
import com.khodroyar.app.workreport.company.CompanyFormPdf
import com.khodroyar.app.workreport.company.CompanyFormXlsx
import com.khodroyar.app.workreport.company.CompanyReportSource
import com.khodroyar.app.workreport.company.CompanyText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 8.0.0 «اسکن‌های قبلی»: the scan archive of the offline report reader — list, then one scan with everything kept. */
@Composable
fun ScanArchiveScreen(archive: ScanArchive, onClose: () -> Unit, onOpenInReader: (String) -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }
    BackHandler { if (selected != null) selected = null else onClose() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val id = selected
        if (id == null) ScanList(archive, version, onClose, onOpen = { selected = it })
        else ScanDetail(archive, id, onBack = { selected = null }, onOpenInReader = onOpenInReader,
            onDeleted = { selected = null; version++ })
    }
}

@Composable
private fun ArchiveTop(title: String, subtitle: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("scan-archive-back")) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "بازگشت") }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        actions()
    }
}

@Composable
private fun ScanList(archive: ScanArchive, version: Int, onClose: () -> Unit, onOpen: (String) -> Unit) {
    var scans by remember { mutableStateOf<List<ScanRecord>?>(null) }
    LaunchedEffect(version) { scans = withContext(Dispatchers.IO) { archive.list() } }
    Column(Modifier.fillMaxSize().testTag("scan-archive")) {
        ArchiveTop("اسکن‌های قبلی", scans?.let { CompanyText.fa("${it.size} برگه در بایگانی · بدون اسکن دوباره") }.orEmpty(), onClose)
        val list = scans
        when {
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                ShapeIcon(Icons.Outlined.Inventory2, tone = Tone.NEUTRAL, size = 64.dp)
                Spacer(Modifier.height(12.dp))
                Text("هنوز برگه‌ای بایگانی نشده", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("هر برگه‌ای که گزارش‌خوان بخواند، با تصویر اصلی و همهٔ داده‌ها این‌جا نگه داشته می‌شود.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(list, key = { it.id }) { rec -> ScanCard(archive, rec) { onOpen(rec.id) } }
            }
        }
    }
}

@Composable
private fun rememberThumb(archive: ScanArchive, id: String, role: ScanFile.Role?, max: Int = 360): Bitmap? {
    var bmp by remember(id, role) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(id, role) {
        bmp = withContext(Dispatchers.IO) {
            runCatching {
                val f = (role?.let { archive.file(id, it) }
                    ?: archive.file(id, ScanFile.Role.PREPARED) ?: archive.file(id, ScanFile.Role.PAGE) ?: archive.file(id, ScanFile.Role.ORIGINAL))
                    ?: return@runCatching null
                decodeSampled(f, max)
            }.getOrNull()
        }
    }
    return bmp
}

private fun decodeSampled(f: File, max: Int): Bitmap? {
    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.absolutePath, b)
    var s = 1; while (maxOf(b.outWidth, b.outHeight) / (s * 2) >= max) s *= 2
    return BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
}

private fun monthLabel(rec: ScanRecord): String = Jalali.parse(rec.firstDate)?.let { "${Jalali.monthName(it.month)} ${it.year}" }.orEmpty()

@Composable
private fun ScanCard(archive: ScanArchive, rec: ScanRecord, onClick: () -> Unit) {
    val thumb = rememberThumb(archive, rec.id, null, 240)
    PaperCard(modifier = Modifier.testTag("scan-item-${rec.id}"), contentPadding = PaddingValues(0.dp), onClick = onClick) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(width = 64.dp, height = 84.dp).clip(RoundedCornerShape(10.dp)).background(Color.White)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                if (thumb != null) Image(thumb.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(Icons.Outlined.Description, null, tint = MaterialTheme.colorScheme.outline)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(rec.title.ifBlank { listOf("برگهٔ", monthLabel(rec).ifBlank { "بدون تاریخ" }).joinToString(" ") },
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(CompanyText.fa("اسکن ${rec.date} · ساعت ${rec.time}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TonePill(rec.status.label, tone = if (rec.status == ScanRecord.Status.CONFIRMED) Tone.POSITIVE else Tone.WARNING)
                    TonePill(CompanyText.fa("${rec.rows} ردیف"), tone = Tone.NEUTRAL)
                    if (rec.services.isNotEmpty()) TonePill(CompanyText.fa("${rec.services.size} ثبت"), tone = Tone.PRIMARY)
                }
            }
        }
    }
}

@Composable
private fun ScanDetail(archive: ScanArchive, id: String, onBack: () -> Unit, onOpenInReader: (String) -> Unit, onDeleted: () -> Unit) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var rec by remember(id) { mutableStateOf<ScanRecord?>(null) }
    var read by remember(id) { mutableStateOf<ReportRead?>(null) }
    var form by remember(id) { mutableStateOf<CompanyFormDocument?>(null) }
    var formPreview by remember(id) { mutableStateOf<Bitmap?>(null) }
    var viewer by remember { mutableStateOf<ScanFile.Role?>(null) }
    var askDelete by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        withContext(Dispatchers.IO) {
            val r = archive.get(id); val data = archive.read(id)
            rec = r; read = data
            if (r != null && data != null) {
                val profile = CompanyReportSource.profile(SettingsStore.get(context).current)
                val doc = CompanyFormBuilder.fromScan(data.headers, ReportReadCodec.table(data), profile, r.date, "اسکن ${r.date} ${r.time}")
                form = doc
                formPreview = runCatching { CompanyFormPdf.renderPage(context, doc, 0, 1.4f) }.getOrNull()
            }
        }
    }
    val r = rec
    Column(Modifier.fillMaxSize().testTag("scan-detail")) {
        ArchiveTop(r?.let { it.title.ifBlank { "برگهٔ " + monthLabel(it).ifBlank { "بدون تاریخ" } } } ?: "…",
            r?.let { CompanyText.fa("اسکن ${it.date} · ${it.time} · ${it.status.label}") }.orEmpty(), onBack) {
            IconButton(onClick = { askDelete = true }, enabled = r != null, modifier = Modifier.testTag("scan-delete")) { Icon(Icons.Outlined.DeleteOutline, "حذف از بایگانی") }
        }
        if (r == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { onOpenInReader(id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("scan-open-reader"),
                shape = RoundedCornerShape(20.dp)) {
                Icon(Icons.Outlined.DocumentScanner, null); Spacer(Modifier.width(8.dp)); Text("باز کردن در گزارش‌خوان (بدون اسکن دوباره)", fontWeight = FontWeight.Bold)
            }

            /* ------------------------------------------------------------- images */
            SectionHead(Icons.Outlined.PhotoLibrary, "تصاویر برگه")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                r.files.forEach { f ->
                    val thumb = rememberThumb(archive, id, f.role, 300)
                    Column(Modifier.weight(1f).clickable { viewer = f.role }.testTag("scan-image-${f.role.key}"), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(0.72f).clip(RoundedCornerShape(12.dp)).background(Color.White)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                            if (thumb != null) Image(thumb.asImageBitmap(), f.role.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else CircularProgressIndicator(Modifier.size(20.dp))
                        }
                        Text(when (f.role) { ScanFile.Role.ORIGINAL -> "اصلی"; ScanFile.Role.PAGE -> "اسکن‌شده"; ScanFile.Role.PREPARED -> "آماده‌شده" },
                            style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            val originalRole = r.files.firstOrNull { it.role == ScanFile.Role.ORIGINAL }?.role
            if (originalRole != null) ImageActions(archive, id, r, originalRole, "تصویر اصلی")

            /* ------------------------------------------------------------- data */
            val data = read
            SectionHead(Icons.Outlined.TableRows, CompanyText.fa("داده‌های استخراج‌شده (${r.rows} ردیف × ${r.columns} ستون)"))
            if (data != null) ScanDataTable(data)

            /* ------------------------------------------------------------- generated form */
            SectionHead(Icons.Outlined.TableChart, "فرم ساخته‌شده")
            Box(Modifier.fillMaxWidth().aspectRatio(595f / 842f).clip(RoundedCornerShape(12.dp)).background(Color.White)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)).testTag("scan-form-preview"), contentAlignment = Alignment.Center) {
                formPreview?.let { Image(it.asImageBitmap(), "فرم ساخته‌شده", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: CircularProgressIndicator()
            }
            Text("همان جدول برگه (با اصلاح‌های شما) در قالب فرم شرکت؛ سربرگ از پروفایل.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            FormActions(form)

            /* ------------------------------------------------------------- links */
            if (r.services.isNotEmpty()) {
                SectionHead(Icons.Outlined.Link, CompanyText.fa("سرویس‌های ثبت‌شده از این برگه (${r.services.size})"))
                SurfaceCard {
                    r.services.sortedBy { it.row }.forEach { l ->
                        Text(CompanyText.fa("ردیف ${l.row} → سرویس ${l.date}"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }

            /* ------------------------------------------------------------- details */
            SurfaceCard(Modifier.testTag("scan-details")) {
                Row(Modifier.fillMaxWidth().clickable { showDetails = !showDetails }, verticalAlignment = Alignment.CenterVertically) {
                    Text("جزئیات اسکن و پردازش", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Icon(if (showDetails) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                }
                if (showDetails) {
                    Spacer(Modifier.height(6.dp))
                    DetailLine("زمان اسکن", "${r.date} ${r.time}")
                    if (r.confirmedAt > 0) DetailLine("وضعیت", r.status.label)
                    DetailLine("منبع", r.source)
                    DetailLine("روش خواندن", r.mode)
                    DetailLine("مدت خواندن", "${r.elapsedMs / 1000} ثانیه")
                    DetailLine("مدل / موتور", "${r.model} / ${r.runtime}")
                    DetailLine("فراخوانی مدل", "${r.modelCalls}" + if (!r.modelLoaded) " (مدل لازم نشد)" else "")
                    DetailLine("جدول", (if (r.ruled) "خط‌دار" else "بدون خط") + if (r.gridRows > 0) " · ${r.gridRows}×${r.gridColumns}" else "")
                    if (r.template.isNotBlank()) DetailLine("قالب", r.template)
                    DetailLine("چرخش کاربر", "${r.quarterTurns * 90}°")
                    DetailLine("خانهٔ نامطمئن / اصلاح‌شده", "${r.uncertain} / ${r.edited}")
                    DetailLine("بازهٔ تاریخ برگه", listOf(r.firstDate, r.lastDate).filter { it.isNotBlank() }.distinct().joinToString(" تا ").ifBlank { "—" })
                    r.files.forEach { f -> DetailLine(f.role.label, "${com.khodroyar.app.vision.VisionFormat.size(f.size)} · SHA-256 ${f.sha256.take(12)}…") }
                    r.notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    val shown = viewer
    if (shown != null && r != null) ImageViewer(archive, id, r, shown) { viewer = null }
    if (askDelete) AlertDialog(onDismissRequest = { askDelete = false },
        title = { Text("حذف این برگه از بایگانی؟") },
        text = { Text("تصاویر و داده‌های این اسکن پاک می‌شوند. سرویس‌هایی که از آن ثبت کرده‌اید دست نمی‌خورند.") },
        confirmButton = { TextButton({ askDelete = false; scope.launch { withContext(Dispatchers.IO) { archive.delete(id) }; toast.show("از بایگانی حذف شد"); onDeleted() } },
            Modifier.testTag("scan-delete-confirm")) { Text("حذف") } },
        dismissButton = { TextButton({ askDelete = false }) { Text("انصراف") } })
}

@Composable
private fun SectionHead(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(150.dp))
        Text(CompanyText.fa(value.ifBlank { "—" }), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

/** Every cell as it stands (value; tap shows the raw answer and confidence). Colours follow the reader's review. */
@Composable
private fun ScanDataTable(read: ReportRead) {
    var info by remember { mutableStateOf<String?>(null) }
    val scheme = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, scheme.outlineVariant, RoundedCornerShape(12.dp))
        .horizontalScroll(scroll).testTag("scan-data-table")) {
        Row(Modifier.background(scheme.secondaryContainer)) {
            Cell("#", 34, bold = true)
            read.headers.forEach { Cell(it.ifBlank { "—" }, 86, bold = true) }
        }
        read.rows.forEach { row ->
            Row {
                Cell(CompanyText.fa(row.index.toString()), 34, bold = true)
                read.headers.indices.forEach { i ->
                    val c = row.cells.getOrNull(i)
                    val bg = when {
                        c == null -> Color.Transparent
                        !c.readable -> ReaderColors.unread.copy(alpha = 0.18f)
                        c.edited -> Color(0xFF7C4DFF).copy(alpha = 0.14f)
                        c.needsReview -> ReaderColors.uncertain.copy(alpha = 0.18f)
                        else -> Color.Transparent
                    }
                    Cell(if (c == null) "" else if (!c.readable) "؟" else CompanyText.fa(c.value), 86, bg = bg) {
                        if (c != null) info = "ستون «${c.header}» · ردیف ${row.index}\nمقدار: ${c.value.ifEmpty { "(خالی)" }}\nپاسخ خام: ${c.raw.ifEmpty { "(خالی)" }}\n" +
                            "اطمینان: ${(c.confidence * 100).toInt()}٪" + (if (c.issue.isNotEmpty()) "\nمشکل: ${c.issue}" else "") + (if (c.edited) "\nاصلاح‌شده توسط شما" else "")
                    }
                }
            }
        }
    }
    info?.let { text -> AlertDialog(onDismissRequest = { info = null }, confirmButton = { TextButton({ info = null }) { Text("باشه") } },
        text = { Text(CompanyText.fa(text)) }) }
}

@Composable
private fun Cell(text: String, width: Int, bold: Boolean = false, bg: Color = Color.Transparent, onClick: (() -> Unit)? = null) {
    Box(Modifier.width(width.dp).heightIn(min = 34.dp).background(bg).border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(4.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private fun exportCopy(context: android.content.Context, src: File, name: String): File {
    val f = File(context.cacheDir, "exports/$name"); f.parentFile?.mkdirs(); src.copyTo(f, overwrite = true); return f
}

@Composable
private fun ImageActions(archive: ScanArchive, id: String, rec: ScanRecord, role: ScanFile.Role, label: String) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val file = rec.files.firstOrNull { it.role == role } ?: return
    val ext = file.name.substringAfterLast('.')
    val name = "اسکن-${rec.date.replace('/', '-')}-${rec.time.replace(":", "")}-${role.key}.$ext"
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ScanArchive.mimeFor(file.name))) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching {
                val src = archive.file(id, role) ?: error("missing")
                context.contentResolver.openOutputStream(uri, "wt")?.use { out -> src.inputStream().use { it.copyTo(out) } } != null
            }.getOrDefault(false) }
            toast.show(if (ok) "$label ذخیره شد (همان فایل، بدون تغییر)" else "ذخیره انجام نشد")
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { runCatching { saver.launch(name) } }, modifier = Modifier.weight(1f).testTag("scan-save-${role.key}")) {
            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("ذخیرهٔ $label", maxLines = 1)
        }
        OutlinedButton(onClick = {
            scope.launch {
                runCatching {
                    val f = withContext(Dispatchers.IO) { exportCopy(context, archive.file(id, role) ?: error("missing"), name) }
                    BackupFiles.shareFile(context, f, ScanArchive.mimeFor(f.name), "اشتراک $label")
                }.onFailure { toast.show("اشتراک انجام نشد") }
            }
        }, modifier = Modifier.weight(1f).testTag("scan-share-${role.key}")) {
            Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("اشتراک", maxLines = 1)
        }
    }
}

@Composable
private fun FormActions(form: CompanyFormDocument?) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    suspend fun build(pdf: Boolean): File? = form?.let { doc ->
        withContext(Dispatchers.IO) {
            val f = File(context.cacheDir, "exports/${CompanyFormPdf.fileStem(doc)}-اسکن.${if (pdf) "pdf" else "xlsx"}")
            f.parentFile?.mkdirs()
            if (pdf) CompanyFormPdf.write(context, doc, f) else f.outputStream().buffered().use { CompanyFormXlsx.write(doc, it) }
            f
        }
    }
    var pendingPdf by remember { mutableStateOf(true) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = runCatching { val f = build(pendingPdf) ?: error("no form")
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")?.use { out -> f.inputStream().use { it.copyTo(out) } } != null } }.getOrDefault(false)
            toast.show(if (ok) "فرم ذخیره شد" else "ذخیرهٔ فرم انجام نشد")
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { scope.launch { runCatching { build(true)?.let { BackupFiles.shareFile(context, it, "application/pdf", "اشتراک PDF فرم") } }
            .onFailure { toast.show("ساخت PDF انجام نشد") } } }, enabled = form != null, modifier = Modifier.weight(1f).testTag("scan-form-pdf"),
            shape = RoundedCornerShape(50)) { Icon(Icons.Outlined.PictureAsPdf, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("PDF فرم", maxLines = 1) }
        FilledTonalButton(onClick = { scope.launch { runCatching { build(false)?.let { BackupFiles.shareFile(context, it, BackupFiles.mimeFor(it), "اشتراک Excel فرم") } }
            .onFailure { toast.show("ساخت Excel انجام نشد") } } }, enabled = form != null, modifier = Modifier.weight(1f).testTag("scan-form-excel"),
            shape = RoundedCornerShape(50)) { Icon(Icons.Outlined.GridOn, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Excel فرم", maxLines = 1) }
    }
    TextButton(onClick = { pendingPdf = true; form?.let { runCatching { saver.launch(CompanyFormPdf.fileStem(it) + "-اسکن.pdf") } } }, enabled = form != null,
        modifier = Modifier.testTag("scan-form-save-pdf")) { Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("ذخیرهٔ PDF فرم روی دستگاه") }
}

@Composable
private fun ImageViewer(archive: ScanArchive, id: String, rec: ScanRecord, role: ScanFile.Role, onDismiss: () -> Unit) {
    val full = rememberThumb(archive, id, role, 2000)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val state = rememberTransformableState { zoom, pan, _ -> scale = (scale * zoom).coerceIn(1f, 6f); offset += pan }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Column(Modifier.fillMaxSize().testTag("scan-image-viewer")) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "بستن", tint = Color.White) }
                    Text(role.label, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                }
                Box(Modifier.weight(1f).fillMaxWidth().transformable(state), contentAlignment = Alignment.Center) {
                    if (full != null) Image(full.asImageBitmap(), role.label, Modifier.fillMaxSize()
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y), contentScale = ContentScale.Fit)
                    else CircularProgressIndicator(color = Color.White)
                }
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Box(Modifier.padding(12.dp)) { ImageActions(archive, id, rec, role, when (role) { ScanFile.Role.ORIGINAL -> "تصویر اصلی"; ScanFile.Role.PAGE -> "برگهٔ اسکن‌شده"; else -> "صفحهٔ آماده‌شده" }) }
                }
            }
        }
    }
}
