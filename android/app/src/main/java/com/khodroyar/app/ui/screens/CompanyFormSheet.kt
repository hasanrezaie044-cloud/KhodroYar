package com.khodroyar.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.backup.BackupFiles
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.workreport.company.CompanyColumn
import com.khodroyar.app.workreport.company.CompanyFormDocument
import com.khodroyar.app.workreport.company.CompanyFormLayout
import com.khodroyar.app.workreport.company.CompanyFormPdf
import com.khodroyar.app.workreport.company.CompanyFormXlsx
import com.khodroyar.app.workreport.company.CompanyReportSource
import com.khodroyar.app.workreport.company.CompanyText
import com.khodroyar.app.workreport.company.PayrollEntry
import com.khodroyar.app.workreport.company.PayrollField
import com.khodroyar.app.workreport.company.PayrollFinance
import com.khodroyar.app.workreport.company.PayrollSheet
import com.khodroyar.app.workreport.company.PayrollSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 8.0.0 Reports › «فرم شرکت»: the monthly «صورت حساب کارکرد» in the company's own layout, built from the registered
 * services of one whole Jalali month. Shows a live preview (drawn by the same layout as the PDF), the header values
 * taken from the profile, the payroll lines (typed or «از مالی») and exports PDF / Excel.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CompanyFormSheet(
    repository: AppRepository,
    initialYear: Int,
    initialMonth: Int,
    onDismiss: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val source = remember { CompanyReportSource(context, repository) }
    val settings by repository.settings.collectAsState(initial = repository.currentSettings)
    var year by remember { mutableIntStateOf(initialYear) }
    var month by remember { mutableIntStateOf(initialMonth.coerceIn(1, 12)) }
    var sheet by remember { mutableStateOf(PayrollSheet(CompanyReportSource.monthKey(year, month))) }
    var doc by remember { mutableStateOf<CompanyFormDocument?>(null) }
    var suggestions by remember { mutableStateOf<List<PayrollFinance.Suggestion>>(emptyList()) }
    var preview by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var previewPage by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var payrollOpen by remember { mutableStateOf(false) }

    // Month changed → load its payroll lines.
    LaunchedEffect(year, month) {
        sheet = withContext(Dispatchers.IO) { source.payroll(year, month) }
        previewPage = 0
    }
    // Any input changed → rebuild the statement and its preview.
    LaunchedEffect(year, month, sheet, settings) {
        val built = source.build(year, month, sheet)
        doc = built
        suggestions = source.suggestions(year, month, built)
        preview = withContext(Dispatchers.Default) {
            runCatching { CompanyFormPdf.renderPage(context, built, previewPage.coerceAtMost(CompanyFormLayout(built).pageCount - 1), 1.6f) }.getOrNull()
        }
    }
    LaunchedEffect(previewPage) {
        val d = doc ?: return@LaunchedEffect
        preview = withContext(Dispatchers.Default) { runCatching { CompanyFormPdf.renderPage(context, d, previewPage, 1.6f) }.getOrNull() }
    }

    fun updateSheet(next: PayrollSheet) {
        sheet = next
        scope.launch(Dispatchers.IO) { source.savePayroll(next) }
    }

    suspend fun file(pdf: Boolean): File = withContext(Dispatchers.IO) {
        val d = doc ?: source.build(year, month, sheet)
        val f = File(context.cacheDir, "exports/${CompanyFormPdf.fileStem(d)}.${if (pdf) "pdf" else "xlsx"}")
        f.parentFile?.mkdirs()
        if (pdf) CompanyFormPdf.write(context, d, f) else f.outputStream().buffered().use { CompanyFormXlsx.write(d, it) }
        f
    }
    fun share(pdf: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { val f = file(pdf); BackupFiles.shareFile(context, f, BackupFiles.mimeFor(f), if (pdf) "اشتراک فرم شرکت (PDF)" else "اشتراک فرم شرکت (Excel)") }
                .onSuccess { toast.show(if (pdf) "PDF فرم شرکت آماده شد" else "Excel فرم شرکت آماده شد") }
                .onFailure { toast.show("ساخت فایل فرم شرکت انجام نشد") }
            busy = false
        }
    }
    var pendingPdf by remember { mutableStateOf(true) }
    fun saveTo(uri: android.net.Uri?) {
        if (uri == null) { toast.show("ذخیره لغو شد"); return }
        scope.launch {
            val ok = runCatching {
                val f = file(pendingPdf)
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")?.use { out -> f.inputStream().use { it.copyTo(out) } } != null }
            }.getOrDefault(false)
            toast.show(if (ok) "فایل فرم شرکت روی دستگاه ذخیره شد" else "ذخیره فایل انجام نشد")
        }
    }
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { saveTo(it) }
    val saveXlsx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { saveTo(it) }
    fun save(pdf: Boolean) {
        pendingPdf = pdf
        val stem = doc?.let { CompanyFormPdf.fileStem(it) } ?: "company-form"
        runCatching { if (pdf) savePdf.launch("$stem.pdf") else saveXlsx.launch("$stem.xlsx") }
    }

    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 24.dp).testTag("company-form-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShapeIcon(Icons.Outlined.TableChart, tone = Tone.PRIMARY, size = 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("صورت حساب کارکرد", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("قالب فرم شرکت · یک ماه کامل شمسی", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("company-form-close")) { Icon(Icons.Outlined.Close, "بستن") }
            }

            /* ------------------------------------------------------------------ month */
            MonthPicker(year, month, onYear = { year = it }, onMonth = { month = it })
            val d = doc
            val (from, to) = Jalali.monthRange(year, month)
            Text(CompanyText.fa("بازه: ${from} تا ${to} (${Jalali.monthLength(year, month)} روز)"), style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurfaceVariant, modifier = Modifier.testTag("company-form-range"))

            /* ------------------------------------------------------------- summary */
            if (d != null) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("سرویس", CompanyText.fa(d.rows.size.toString()), Modifier.weight(1f))
                    StatTile("کیلومتر", CompanyText.fa(CompanyText.plain(d.total(CompanyColumn.KM))), Modifier.weight(1f))
                    StatTile("ساعت", CompanyText.fa(CompanyText.plain(d.total(CompanyColumn.HOURS))), Modifier.weight(1f))
                    StatTile("صفحه", CompanyText.fa(CompanyFormLayout(d).pageCount.toString()), Modifier.weight(1f))
                }
                if (d.rows.isEmpty()) NoteLine(Icons.Outlined.Info, "در این ماه سرویسی ثبت نشده؛ فرم خالی ساخته می‌شود.", Tone.WARNING)
                if (d.excluded > 0) NoteLine(Icons.Outlined.Info, CompanyText.fa("${d.excluded} رکورد مرخصی / حقوق ثابت سفر نیست و در جدول نمی‌آید."), Tone.NEUTRAL)
                if (d.unpricedTolls > 0) NoteLine(Icons.Outlined.Warning, CompanyText.fa("${d.unpricedTolls} سرویس عوارضی دارد ولی نرخ عوارضی سالش ثبت نشده؛ خانهٔ «عوارض برزگراه» خالی می‌ماند."), Tone.WARNING)
            }

            /* ------------------------------------------------------------- profile */
            val profile = CompanyReportSource.profile(settings)
            SurfaceCard(Modifier.testTag("company-form-profile")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("سربرگ فرم (از پروفایل)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onOpenProfile, modifier = Modifier.testTag("company-form-edit-profile")) { Text("ویرایش پروفایل") }
                }
                HeaderLine("شرکت", profile.companyName)
                HeaderLine("صورت حساب", profile.driverName)
                HeaderLine("کد راننده", CompanyText.fa(profile.driverCode))
                HeaderLine("شماره خودرو", CompanyText.fa(profile.plate))
                val missing = profile.missing()
                if (missing.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    NoteLine(Icons.Outlined.Badge, "خالی چاپ می‌شود: ${missing.joinToString("، ")} — در پروفایل کامل کنید.", Tone.WARNING)
                }
            }

            /* ------------------------------------------------------------- preview */
            Text("پیش‌نمایش (همان PDF)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Box(Modifier.fillMaxWidth().aspectRatio(CompanyFormLayout.PAGE_W / CompanyFormLayout.PAGE_H).clip(RoundedCornerShape(10.dp))
                .border(1.dp, scheme.outlineVariant, RoundedCornerShape(10.dp)).background(Color.White).testTag("company-form-preview"),
                contentAlignment = Alignment.Center) {
                val bmp = preview
                if (bmp != null) Image(bmp.asImageBitmap(), "پیش‌نمایش فرم شرکت", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else CircularProgressIndicator()
            }
            val pages = d?.let { CompanyFormLayout(it).pageCount } ?: 1
            if (pages > 1) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                IconButton(onClick = { if (previewPage > 0) previewPage-- }, enabled = previewPage > 0) { Icon(Icons.Outlined.ChevronRight, "صفحهٔ قبل") }
                Text(CompanyText.fa("صفحهٔ ${previewPage + 1} از $pages"))
                IconButton(onClick = { if (previewPage < pages - 1) previewPage++ }, enabled = previewPage < pages - 1) { Icon(Icons.Outlined.ChevronLeft, "صفحهٔ بعد") }
            }

            /* ------------------------------------------------------------- payroll */
            SurfaceCard(Modifier.testTag("company-form-payroll")) {
                Row(Modifier.fillMaxWidth().clickable { payrollOpen = !payrollOpen }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("حقوق و کسور (پایین فرم)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(CompanyText.fa("${sheet.entries.size} مورد وارد شده · جمع‌ها خودکار حساب می‌شوند"), style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant)
                    }
                    Icon(if (payrollOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                }
                if (payrollOpen) {
                    Spacer(Modifier.height(8.dp))
                    Text("هر سطر را دستی بنویسید یا «از مالی» بزنید؛ مبلغی که وارد نشود در فرم خالی می‌ماند. مبالغ با همان واحد برنامه (تومان) چاپ می‌شوند.",
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    val byField = suggestions.associateBy { it.field }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = {
                            var next = sheet
                            suggestions.forEach { s -> next = next.with(s.field, PayrollEntry(s.amount, s.source, s.detail)) }
                            updateSheet(next)
                            toast.show(CompanyText.fa("${suggestions.size} سطر از مالی پر شد"))
                        }, enabled = suggestions.isNotEmpty(), modifier = Modifier.testTag("company-form-fill-finance")) {
                            Icon(Icons.Outlined.AccountBalanceWallet, null); Spacer(Modifier.width(6.dp)); Text("پر کردن از مالی")
                        }
                        OutlinedButton(onClick = { updateSheet(PayrollSheet(sheet.month)) }, enabled = !sheet.isEmpty) { Text("پاک کردن") }
                    }
                    Spacer(Modifier.height(8.dp))
                    PayrollField.entries.forEach { f ->
                        PayrollRow(f, sheet, byField[f], onChange = { entry -> updateSheet(sheet.with(f, entry)) })
                    }
                }
            }

            /* ------------------------------------------------------------- mapping */
            SurfaceCard {
                Text("ستون‌های بدون معادل در برنامه", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("• هتل: فیلدی ندارد؛ اگر در توضیحات سرویس «هتل: مبلغ» باشد (ثبت از گزارش‌خوان) همان، وگرنه ۰.\n" +
                    "• سری: فیلدی ندارد؛ خالی می‌ماند.\n• شماره درخواست: ستون افزوده، از «شماره درخواست» سرویس.\n" +
                    "• عوارض برزگراه: تعداد عوارضی × نرخ عوارضی همان سال · عوارض: عوارضی مأموریت · غذا: هزینه غذا.",
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }

            /* ------------------------------------------------------------- export */
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { share(true) }, enabled = d != null && !busy, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("company-form-pdf"),
                    shape = RoundedCornerShape(50)) { Icon(Icons.Outlined.PictureAsPdf, null); Spacer(Modifier.width(6.dp)); Text("اشتراک PDF", maxLines = 1) }
                FilledTonalButton(onClick = { share(false) }, enabled = d != null && !busy, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("company-form-excel"),
                    shape = RoundedCornerShape(50)) { Icon(Icons.Outlined.GridOn, null); Spacer(Modifier.width(6.dp)); Text("اشتراک Excel", maxLines = 1) }
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { save(true) }, enabled = d != null, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("company-form-save-pdf"),
                    shape = RoundedCornerShape(50)) { Icon(Icons.Outlined.Download, null); Spacer(Modifier.width(6.dp)); Text("ذخیره PDF", maxLines = 1) }
                OutlinedButton(onClick = { save(false) }, enabled = d != null, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("company-form-save-excel"),
                    shape = RoundedCornerShape(50)) { Icon(Icons.Outlined.Download, null); Spacer(Modifier.width(6.dp)); Text("ذخیره Excel", maxLines = 1) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthPicker(year: Int, month: Int, onYear: (Int) -> Unit, onMonth: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ماه گزارش", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { onYear(year - 1) }, modifier = Modifier.testTag("company-form-year-prev")) { Icon(Icons.Outlined.ChevronRight, "سال قبل") }
            Text(CompanyText.fa(year.toString()), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("company-form-year"))
            IconButton(onClick = { onYear(year + 1) }, modifier = Modifier.testTag("company-form-year-next")) { Icon(Icons.Outlined.ChevronLeft, "سال بعد") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 4) {
            (1..12).forEach { m ->
                FilterChip(selected = m == month, onClick = { onMonth(m) }, label = { Text(Jalali.monthName(m), Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                    modifier = Modifier.weight(1f).testTag("company-form-month-$m"))
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier) {
    Surface(modifier.fillMaxHeight(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)) {
        Column(Modifier.padding(vertical = 10.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HeaderLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text("$label:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            color = if (value.isBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun NoteLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, tone: Tone) {
    val pair = toneColors(tone)
    Surface(shape = RoundedCornerShape(12.dp), color = pair.container, contentColor = pair.content, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PayrollRow(f: PayrollField, sheet: PayrollSheet, suggestion: PayrollFinance.Suggestion?, onChange: (PayrollEntry?) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    if (!f.editable) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("payroll-${f.key}"), verticalAlignment = Alignment.CenterVertically) {
            Text(f.label, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(sheet.amount(f)?.let { CompanyText.fa(CompanyText.grouped(it)) } ?: "—", fontWeight = FontWeight.Bold, color = scheme.primary)
        }
        return
    }
    val entry = sheet.entries[f]
    var text by remember(f, entry) { mutableStateOf(entry?.amount?.toString().orEmpty()) }
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("payroll-${f.key}")) {
        MoneyField(f.label, text, { v ->
            text = v
            onChange(v.toLongOrNull()?.let { PayrollEntry(it, PayrollSource.MANUAL) })
        }, suffix = entry?.let { e -> e.source.label + if (e.detail.isNotBlank()) " · ${e.detail}" else "" } ?: "")
        if (suggestion != null && suggestion.amount != entry?.amount) {
            AssistChip(onClick = { onChange(PayrollEntry(suggestion.amount, suggestion.source, suggestion.detail)) },
                label = { Text(CompanyText.fa("${suggestion.source.label}: ${CompanyText.grouped(suggestion.amount)}") + " — " + suggestion.detail, maxLines = 1) },
                leadingIcon = { Icon(Icons.Outlined.AutoFixHigh, null, Modifier.size(16.dp)) },
                modifier = Modifier.testTag("payroll-suggest-${f.key}"))
        }
    }
}
