package com.khodroyar.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.text.PersianInput
import com.khodroyar.app.vision.ReportField
import com.khodroyar.app.vision.ReportRead
import com.khodroyar.app.vision.ReportRowRead
import com.khodroyar.app.vision.ReportServiceDraft
import com.khodroyar.app.vision.VisionReportComparison
import com.khodroyar.app.vision.VisionReportViewModel

/** Board 08 «مقایسه با برنامه» · board 09 «فرم کامل افزودن سرویس» · board 10 «ثبت یک‌جای کل فرم» (7.3.0). */

private fun fmtNum(v: Double): String = PersianInput.display(java.math.BigDecimal.valueOf(v))

private val TYPE_CHOICES = listOf(ServiceType.REQUEST, ServiceType.NIGHT, ServiceType.HOLIDAY, ServiceType.MISSION, ServiceType.FIXED, ServiceType.AVAILABLE)

@Composable
internal fun CompareStage(vm: VisionReportViewModel, cmp: VisionReportComparison.Result, read: ReportRead, onNotice: (String) -> Unit,
    footer: @Composable () -> Unit) {
    val order = listOf(VisionReportComparison.Group.CONFLICT, VisionReportComparison.Group.REPORT_ONLY,
        VisionReportComparison.Group.APP_ONLY, VisionReportComparison.Group.BOTH)
    var tab by remember(cmp) { mutableStateOf(order.firstOrNull { cmp.count(it) > 0 } ?: VisionReportComparison.Group.BOTH) }
    var adding by remember { mutableStateOf<ReportRowRead?>(null) }
    var bulk by remember { mutableStateOf(false) }
    var fixing by remember { mutableStateOf<VisionReportComparison.Item?>(null) }
    LazyColumn(Modifier.fillMaxSize().testTag("vision-compare"), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("vision-compare-summary")) {
                Column(Modifier.weight(1f)) {
                    Text("مقایسه با برنامه", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("${cmp.start} تا ${cmp.end}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(vm::recompare, Modifier.testTag("vision-compare-refresh")) { Icon(Icons.Outlined.Refresh, "مقایسهٔ دوباره") }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(VisionReportComparison.Group.BOTH, VisionReportComparison.Group.REPORT_ONLY, VisionReportComparison.Group.APP_ONLY).forEach { g ->
                    val on = tab == g
                    Surface(onClick = { tab = g }, modifier = Modifier.weight(1f).testTag("vision-compare-${g.name}"), shape = RoundedCornerShape(18.dp),
                        color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)) {
                        Column(Modifier.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${cmp.count(g)}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            Text(g.labelFa, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
        }
        val reportOnly = cmp.items.count { it.group == VisionReportComparison.Group.REPORT_ONLY && it.row != null }
        if (reportOnly > 0 || vm.bulkUndoCount > 0) item {
            Surface(shape = RoundedCornerShape(22.dp), color = Color(0xFF1C1F4A), contentColor = Color.White, modifier = Modifier.fillMaxWidth().testTag("vision-bulk-banner")) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("ثبت یک‌جای کل فرم", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                            Text("$reportOnly ردیف جدید در گزارش؛ قبلش هر خانه را با هم ببین و ویرایش کن.", style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.75f))
                        }
                        Icon(Icons.Outlined.Layers, null, tint = Color(0xFF7FE3D2))
                    }
                    if (reportOnly > 0) Button({ bulk = true }, Modifier.fillMaxWidth().testTag("vision-bulk-open"), shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7FE3D2), contentColor = Color(0xFF0B1130))) {
                        Icon(Icons.Outlined.TableChart, null); Spacer(Modifier.width(8.dp)); Text("باز کردن پیش‌نویس ثبت گروهی", fontWeight = FontWeight.Bold)
                    }
                    if (vm.bulkUndoCount > 0) OutlinedButton({ vm.undoBulk(onNotice) }, Modifier.fillMaxWidth().testTag("vision-bulk-undo"), enabled = !vm.bulkBusy,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f))) {
                        Icon(Icons.Outlined.Undo, null, tint = Color.White); Spacer(Modifier.width(6.dp))
                        Text("بازگردانی ثبت گروهی (${vm.bulkUndoCount} سرویس)", color = Color.White)
                    }
                }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                order.forEach { g ->
                    FilterChip(tab == g, { tab = g }, label = { Text("${g.labelFa} ${cmp.count(g)}") },
                        modifier = Modifier.testTag("vision-compare-tab-${g.name}"))
                }
            }
        }
        val shown = cmp.items.filter { it.group == tab }
        if (shown.isEmpty()) item {
            Text("موردی در این دسته نیست.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center)
        }
        items(shown, key = { "cmp-${it.group}-${it.row?.index}-${it.app?.id}" }) { item ->
            when (item.group) {
                VisionReportComparison.Group.CONFLICT -> ConflictCard(item) { fixing = item }
                else -> CompareLine(item, onAdd = { adding = item.row })
            }
        }
        item {
            Text("هیچ چیزی خودکار حذف یا جایگزین نمی‌شود؛ افزودن یا اصلاح فقط با تأیید شما.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { footer() }
    }
    adding?.let { row ->
        ServiceFormSheet(vm, row, onDismiss = { adding = null }, onSave = { draft -> adding = null; vm.insertService(draft, onNotice) })
    }
    fixing?.let { item ->
        val row = item.row; val app = item.app
        val value = row?.km?.toDouble()
        if (row == null || app == null || value == null) LaunchedEffect(item) { fixing = null } else
        AlertDialog(onDismissRequest = { fixing = null }, title = { Text("اصلاح کیلومتر؟") },
            text = { Text("کیلومتر این سرویس در برنامه از ${fmtNum(app.km)} به ${fmtNum(value)} (مطابق گزارش) تغییر می‌کند. سایر فیلدها دست نمی‌خورند.") },
            confirmButton = { TextButton({ fixing = null; vm.applyKm(app.id, value, onNotice) }, Modifier.testTag("vision-fix-confirm")) { Text("اصلاح") } },
            dismissButton = { TextButton({ fixing = null }) { Text("انصراف") } })
    }
    if (bulk) BulkRegisterDialog(vm, read, cmp, onDismiss = { bulk = false }, onNotice = onNotice)
}

@Composable
private fun ConflictCard(item: VisionReportComparison.Item, onFix: () -> Unit) {
    val row = item.row; val app = item.app
    Surface(shape = RoundedCornerShape(20.dp), border = BorderStroke(1.5.dp, ReaderColors.unread.copy(alpha = 0.7f)),
        color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().testTag("vision-conflict-${row?.index}")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("مغایرت کیلومتر · ${row?.date ?: app?.date.orEmpty()}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (item.suspicious) Surface(shape = CircleShape, color = ReaderColors.unread.copy(alpha = 0.12f), contentColor = ReaderColors.unread) {
                    Text("مشکوک", Modifier.padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(10.dp)) {
                    Text("گزارش (ردیف ${row?.index ?: "—"})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(listOf(row?.value(ReportField.ORIGIN).orEmpty(), row?.value(ReportField.DESTINATION).orEmpty()).filter { it.isNotEmpty() }.joinToString(" ← ").ifEmpty { "—" },
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${row?.value(ReportField.KM)?.ifEmpty { "—" }} کیلومتر", color = ReaderColors.unread, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                }
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(10.dp)) {
                    Text("برنامه · ${app?.startTime?.ifEmpty { "—" }} · ${app?.label.orEmpty()}", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Text(listOf(app?.origin.orEmpty(), app?.destination.orEmpty()).filter { it.isNotEmpty() }.joinToString(" ← ").ifEmpty { "—" },
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${app?.km?.let { fmtNum(it) } ?: "—"} کیلومتر", color = ReaderColors.unread, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                }
            }
            item.reasons.forEach { Text("• $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (row?.km != null && app != null) FilledTonalButton(onFix, Modifier.testTag("vision-fix-${row.index}")) {
                Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("اصلاح کیلومتر در برنامه")
            }
        }
    }
}

@Composable
private fun CompareLine(item: VisionReportComparison.Item, onAdd: () -> Unit) {
    val row = item.row; val app = item.app
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (row != null) {
                    val route = listOf(row.value(ReportField.ORIGIN), row.value(ReportField.DESTINATION)).filter { it.isNotEmpty() }.joinToString(" ← ")
                    Text(listOf(route, row.value(ReportField.KM).takeIf { it.isNotEmpty() }?.let { "$it کیلومتر" }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "ردیف ${row.index}" },
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("ردیف ${row.index} · ${row.date}" + (app?.let { " · برنامه: ${it.startTime.ifEmpty { "—" }} ${it.label}" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (app != null) {
                    Text("${app.origin} ← ${app.destination} · ${fmtNum(app.km)} کیلومتر", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${app.date} · ${app.startTime.ifEmpty { "—" }} · ${app.label}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (item.suspicious) Text("مشکوک · " + item.reasons.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = ReaderColors.unread)
            }
            when {
                item.group == VisionReportComparison.Group.REPORT_ONLY && row != null && PersianInput.date(row.date) != null ->
                    FilledTonalButton(onAdd, Modifier.testTag("vision-insert-${row.index}"), contentPadding = PaddingValues(horizontal = 14.dp)) {
                        Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("افزودن")
                    }
                item.group == VisionReportComparison.Group.BOTH -> Icon(Icons.Outlined.CheckCircle, "در هر دو", tint = ReaderColors.checked)
                else -> Unit
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------- board 09

@Composable
private fun SheetField(label: String, value: String, original: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
    numeric: Boolean = false, tag: String? = null) {
    val fromSheet = original.isNotEmpty() && value == original
    val changed = original.isNotEmpty() && value != original
    OutlinedTextField(value, onChange, modifier.then(if (tag != null) Modifier.testTag(tag) else Modifier), singleLine = true,
        label = { Text(label, maxLines = 1) }, shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text),
        trailingIcon = when {
            fromSheet -> ({ Text("برگه", fontSize = 10.sp, color = ReaderColors.checked, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).background(ReaderColors.checked.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 2.dp)) })
            changed -> ({ Text("ویرایش شد", fontSize = 10.sp, color = ReaderColors.edited, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).background(ReaderColors.edited.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 2.dp)) })
            else -> null
        })
}

/** Holds the editable text of one draft (numbers stay text until saved, so a blank stays blank). */
private class DraftForm(d: ReportServiceDraft) {
    val original = d
    var date by mutableStateOf(d.date)
    var km by mutableStateOf(if (d.km > 0) fmtNum(d.km) else "")
    var origin by mutableStateOf(d.origin)
    var destination by mutableStateOf(d.destination)
    var start by mutableStateOf(d.startTime)
    var end by mutableStateOf(d.endTime)
    var type by mutableStateOf(d.type)
    var passengers by mutableStateOf(d.passengers)
    var personnel by mutableStateOf(com.khodroyar.app.core.records.PersonnelLinks.decode(d.personnelIds))
    var hours by mutableStateOf(if (d.hours > 0) fmtNum(d.hours) else "")
    var toll by mutableStateOf(if (d.toll > 0) fmtNum(d.toll) else "")
    var food by mutableStateOf(if (d.food > 0) fmtNum(d.food) else "")
    var fine by mutableStateOf(if (d.fine > 0) fmtNum(d.fine) else "")
    var tollCount by mutableStateOf(if (d.tollCount > 0) d.tollCount.toString() else "")
    var serial by mutableStateOf(d.requestNumber)
    var note by mutableStateOf(d.description)
    var attach by mutableStateOf(d.attachRowCrop)

    private fun n(s: String) = PersianInput.decimal(s)?.toDouble() ?: 0.0
    val valid: Boolean get() = PersianInput.date(date) != null && (km.isBlank() || PersianInput.decimal(km) != null)
    fun draft(): ReportServiceDraft = original.copy(
        date = PersianInput.date(date) ?: date, km = n(km), origin = origin.trim(), destination = destination.trim(),
        startTime = PersianInput.latin(start).trim(), endTime = PersianInput.latin(end).trim(), type = type,
        passengers = passengers.trim(), personnelIds = com.khodroyar.app.core.records.PersonnelLinks.encode(personnel),
        hours = n(hours), toll = n(toll), food = n(food), fine = n(fine), tollCount = PersianInput.count(tollCount) ?: 0,
        requestNumber = serial.trim(), description = note.trim(), attachRowCrop = attach)
}

/** The whole add-service form (board 09); used for one row (saves to the app) and inside the bulk draft (saves to the draft). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DraftEditor(vm: VisionReportViewModel, form: DraftForm, title: String, chip: String, confirmLabel: String, confirmTag: String,
    onCancel: () -> Unit, onConfirm: (ReportServiceDraft) -> Unit, extra: @Composable ColumnScope.() -> Unit = {}) {
    val people by vm.personnel.collectAsState(initial = emptyList())
    var more by remember { mutableStateOf(false) }
    var income by remember { mutableStateOf<Long?>(null) }
    val snapshot = form.draft()
    LaunchedEffect(snapshot) { income = if (form.valid) vm.estimateIncome(snapshot) else null }
    val o = form.original
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("مقادیر سبز از برگه خوانده شده‌اند؛ هر کدام را لمس کنید تا عوض شود.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                Text(chip, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetField("تاریخ", form.date, o.date, { form.date = it }, Modifier.weight(1.3f), tag = "vision-form-date")
            SheetField("کیلومتر", form.km, if (o.km > 0) fmtNum(o.km) else "", { form.km = it }, Modifier.weight(1f), numeric = true, tag = "vision-insert-km")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SheetField("مبدأ", form.origin, o.origin, { form.origin = it }, Modifier.weight(1f), tag = "vision-form-origin")
            IconButton({ val t = form.origin; form.origin = form.destination; form.destination = t }, Modifier.testTag("vision-form-swap")) {
                Icon(Icons.Outlined.SwapHoriz, "جابه‌جایی مبدأ و مقصد")
            }
            SheetField("مقصد", form.destination, o.destination, { form.destination = it }, Modifier.weight(1f), tag = "vision-form-destination")
        }
        Text("ساعت ورود و خروج", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SheetField("ورود", form.start, o.startTime, { form.start = it }, Modifier.weight(1f), tag = "vision-form-start")
            SheetField("خروج", form.end, o.endTime, { form.end = it }, Modifier.weight(1f), tag = "vision-form-end")
            val minutes = ReportServiceDraft.minutes(form.start, form.end)
            Surface(shape = RoundedCornerShape(14.dp), color = ReaderColors.checked.copy(alpha = 0.12f)) {
                Text(minutes?.let { "${it / 60} ساعت" + if (it % 60 != 0) " و ${it % 60} دقیقه" else "" } ?: "مدت —",
                    Modifier.padding(horizontal = 10.dp, vertical = 14.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("06:00", "06:30", "07:00", "07:30", "08:00").forEach { t ->
                FilterChip(form.start == t, { form.start = t }, label = { Text(t) })
            }
            AssistChip({ form.start = ""; form.end = "" }, label = { Text("نامشخص") })
            val sheetHours = PersianInput.decimal(form.hours)?.toDouble()
            if (sheetHours != null && sheetHours > 0 && ReportServiceDraft.minutes(form.start, form.start) != null) {
                AssistChip({
                    val m = ReportServiceDraft.minutes("00:00", form.start) ?: 0
                    val e = (m + (sheetHours * 60).toInt()) % (24 * 60)
                    form.end = "%02d:%02d".format(java.util.Locale.US, e / 60, e % 60)
                }, label = { Text("خروج = ورود + ${fmtNum(sheetHours)} ساعت (برگه)") }, modifier = Modifier.testTag("vision-form-end-from-hours"))
            }
        }
        Text("نوع سرویس", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TYPE_CHOICES.forEach { t -> FilterChip(form.type == t, { form.type = t }, label = { Text(t.label) }, modifier = Modifier.testTag("vision-form-type-${t.name}")) }
        }
        Text("سرنشین", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        OutlinedTextField(form.passengers, { form.passengers = it }, Modifier.fillMaxWidth().testTag("vision-form-passengers"), singleLine = true,
            shape = RoundedCornerShape(14.dp), placeholder = { Text("نام سرنشین") })
        if (people.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            people.take(12).forEach { p ->
                val on = p.id in form.personnel
                FilterChip(on, {
                    form.personnel = if (on) form.personnel - p.id else form.personnel + p.id
                    val names = form.passengers.split('،', ',').map { it.trim() }.filter { it.isNotEmpty() }
                    form.passengers = (if (on) names - p.name else (names + p.name).distinct()).joinToString("، ")
                }, label = { Text(p.name) }, leadingIcon = { Icon(Icons.Outlined.Person, null, Modifier.size(16.dp)) })
            }
        }
        Surface(onClick = { more = !more }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.fillMaxWidth().testTag("vision-form-more")) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("جزئیات بیشتر", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("عوارض، غذا، سری، توضیحات، پیوست", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(if (more) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
            }
        }
        if (more) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetField("ساعات در اختیار", form.hours, if (o.hours > 0) fmtNum(o.hours) else "", { form.hours = it }, Modifier.weight(1f), numeric = true)
                SheetField("تعداد عوارضی", form.tollCount, if (o.tollCount > 0) o.tollCount.toString() else "", { form.tollCount = it }, Modifier.weight(1f), numeric = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetField("عوارض", form.toll, if (o.toll > 0) fmtNum(o.toll) else "", { form.toll = it }, Modifier.weight(1f), numeric = true)
                SheetField("غذا", form.food, if (o.food > 0) fmtNum(o.food) else "", { form.food = it }, Modifier.weight(1f), numeric = true)
                SheetField("جریمه", form.fine, if (o.fine > 0) fmtNum(o.fine) else "", { form.fine = it }, Modifier.weight(1f), numeric = true)
            }
            SheetField("سری / شماره درخواست", form.serial, o.requestNumber, { form.serial = it }, Modifier.fillMaxWidth())
            OutlinedTextField(form.note, { form.note = it }, Modifier.fillMaxWidth(), label = { Text("توضیحات") }, shape = RoundedCornerShape(14.dp), minLines = 2)
            if (vm.pageBitmap != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { form.attach = !form.attach }) {
                Checkbox(form.attach, { form.attach = it }, Modifier.testTag("vision-form-attach"))
                Column {
                    Text("برش همان ردیف از برگه پیوست شود", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                    Text("قابل حذف از جزئیات سرویس", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        extra()
        Surface(shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = Color.Transparent) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Payments, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp))
                Text("درآمد این سرویس", modifier = Modifier.weight(1f))
                Text(income?.let { "%,d تومان".format(java.util.Locale.US, it) } ?: "—", fontWeight = FontWeight.Bold, modifier = Modifier.testTag("vision-form-income"))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onCancel, Modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(16.dp)) { Text("انصراف") }
            Button({ onConfirm(form.draft()) }, Modifier.weight(1f).heightIn(min = 52.dp).testTag(confirmTag), enabled = form.valid, shape = RoundedCornerShape(16.dp)) {
                Icon(Icons.Outlined.Check, null); Spacer(Modifier.width(6.dp)); Text(confirmLabel, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServiceFormSheet(vm: VisionReportViewModel, row: ReportRowRead, onDismiss: () -> Unit, onSave: (ReportServiceDraft) -> Unit) {
    val form = remember(row.index) { DraftForm(ReportServiceDraft.fromRow(row)) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("vision-insert-sheet")) {
        DraftEditor(vm, form, "افزودن سرویس از گزارش", "ردیف ${row.index}", "ثبت سرویس", "vision-insert-confirm", onDismiss, onSave)
    }
}

// ------------------------------------------------------------------------------------------------- board 10

private enum class BulkStep { START, DRAFT, REVIEW }
private enum class BulkFilter(val labelFa: String) { ALL("همه"), NEW("جدید"), IN_APP("در برنامه"), UNSURE("نامطمئن") }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BulkRegisterDialog(vm: VisionReportViewModel, read: ReportRead, cmp: VisionReportComparison.Result, onDismiss: () -> Unit, onNotice: (String) -> Unit) {
    val inApp = remember(cmp) {
        cmp.items.filter { it.group == VisionReportComparison.Group.BOTH || it.group == VisionReportComparison.Group.CONFLICT }.mapNotNull { it.row?.index }.toSet()
    }
    val dated = remember(read) { read.rows.filter { PersianInput.date(it.date) != null } }
    val drafts = remember(read) { mutableStateMapOf<Int, ReportServiceDraft>().apply { dated.forEach { put(it.index, ReportServiceDraft.fromRow(it)) } } }
    val editedRows = remember(read) { mutableStateListOf<Int>() }
    val chosen = remember(read, inApp) { mutableStateListOf<Int>().apply { addAll(dated.map { it.index }.filter { it !in inApp }) } }
    var step by remember { mutableStateOf(BulkStep.START) }
    var filter by remember { mutableStateOf(BulkFilter.ALL) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var group by remember { mutableStateOf(false) }
    // Step 1 defaults.
    var defStart by remember { mutableStateOf("") }
    var defEnd by remember { mutableStateOf("") }
    var defType by remember { mutableStateOf<ServiceType?>(null) }
    var defPassengers by remember { mutableStateOf("") }

    Dialog(onDismissRequest = { if (!vm.bulkBusy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("vision-bulk"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ when (step) { BulkStep.START -> onDismiss(); BulkStep.DRAFT -> step = BulkStep.START; BulkStep.REVIEW -> step = BulkStep.DRAFT } },
                        enabled = !vm.bulkBusy) { Icon(Icons.AutoMirrored.Outlined.ArrowForward, "بازگشت") }
                    Column(Modifier.weight(1f)) {
                        Text(when (step) { BulkStep.START -> "ثبت یک‌جای کارکرد"; BulkStep.DRAFT -> "پیش‌نویس ثبت گروهی"; BulkStep.REVIEW -> "بررسی نهایی" },
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(when (step) { BulkStep.START -> "همهٔ سرویس‌های یک فرم، با یک دکمه"; BulkStep.DRAFT -> "${cmp.start} تا ${cmp.end}"; BulkStep.REVIEW -> "هنوز چیزی ذخیره نشده" },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                when (step) {
                    BulkStep.START -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ReaderCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ReaderBadge(Icons.Outlined.DocumentScanner, MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("فرم اسکن‌شده", fontWeight = FontWeight.Bold)
                                    Text("${read.rows.size} ردیف · ${cmp.start} تا ${cmp.end}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.Outlined.CheckBox, null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Text("پیش‌فرض برای همهٔ ردیف‌ها · بعداً تک‌تک قابل تغییر", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(defStart, { defStart = it }, Modifier.weight(1f).testTag("vision-bulk-start"), label = { Text("ورود") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(defEnd, { defEnd = it }, Modifier.weight(1f).testTag("vision-bulk-end"), label = { Text("خروج") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        }
                        Text("نوع", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(defType == null, { defType = null }, label = { Text("خودکار") })
                            TYPE_CHOICES.forEach { t -> FilterChip(defType == t, { defType = t }, label = { Text(t.label) }) }
                        }
                        OutlinedTextField(defPassengers, { defPassengers = it }, Modifier.fillMaxWidth(), label = { Text("سرنشین") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BulkStat("${read.rows.size}", "ردیف برگه", Modifier.weight(1f))
                            BulkStat("${dated.count { it.index !in inApp }}", "جدید", Modifier.weight(1f), highlight = true)
                            BulkStat("${inApp.size}", "در برنامه هست", Modifier.weight(1f))
                        }
                        Button({
                            dated.forEach { r ->
                                val d = drafts[r.index] ?: return@forEach
                                drafts[r.index] = d.copy(
                                    startTime = d.startTime.ifEmpty { PersianInput.latin(defStart).trim() },
                                    endTime = d.endTime.ifEmpty { PersianInput.latin(defEnd).trim() },
                                    type = defType ?: d.type,
                                    passengers = d.passengers.ifEmpty { defPassengers.trim() })
                            }
                            step = BulkStep.DRAFT
                        }, Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("vision-bulk-draft"), shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Outlined.TableChart, null); Spacer(Modifier.width(8.dp)); Text("ساخت پیش‌نویس", fontWeight = FontWeight.Bold)
                        }
                    }
                    BulkStep.DRAFT -> {
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            BulkFilter.entries.forEach { f ->
                                val n = when (f) {
                                    BulkFilter.ALL -> dated.size; BulkFilter.NEW -> dated.count { it.index !in inApp }
                                    BulkFilter.IN_APP -> inApp.size; BulkFilter.UNSURE -> dated.count { it.needsReview }
                                }
                                FilterChip(filter == f, { filter = f }, label = { Text("${f.labelFa} $n") })
                            }
                        }
                        val rows = dated.filter { r ->
                            when (filter) { BulkFilter.ALL -> true; BulkFilter.NEW -> r.index !in inApp; BulkFilter.IN_APP -> r.index in inApp; BulkFilter.UNSURE -> r.needsReview }
                        }
                        val headers = listOf("ردیف", "تاریخ", "مسیر", "کم", "ورود", "خروج", "سرنشین")
                        val weights = listOf(0.7f, 1.3f, 2.4f, 0.8f, 1f, 1f, 1.3f)
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp).border(1.dp, ReaderColors.rule().copy(alpha = 0.5f), RoundedCornerShape(10.dp))) {
                            Row(Modifier.fillMaxWidth().background(ReaderColors.headerFill()).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Spacer(Modifier.width(40.dp))
                                headers.forEachIndexed { i, h -> Text(h, Modifier.weight(weights[i]), fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
                            }
                            LazyColumn(Modifier.fillMaxSize()) {
                                items(rows, key = { "bulk-${it.index}" }) { r ->
                                    val d = drafts[r.index] ?: return@items
                                    val dup = r.index in inApp
                                    val on = r.index in chosen
                                    val edited = r.index in editedRows
                                    Row(Modifier.fillMaxWidth().clickable { editing = r.index }
                                        .background(when { edited -> ReaderColors.edited.copy(alpha = 0.08f); dup -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f); else -> Color.Transparent })
                                        .padding(vertical = 2.dp).testTag("vision-bulk-row-${r.index}"), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(on, { v -> if (v) chosen.add(r.index) else chosen.remove(r.index) }, Modifier.size(40.dp))
                                        val cells = listOf("${r.index}", d.date.takeLast(5), listOf(d.origin, d.destination).filter { it.isNotEmpty() }.joinToString(" ← "),
                                            if (d.km > 0) fmtNum(d.km) else "", d.startTime.ifEmpty { "—" }, d.endTime.ifEmpty { "—" }, d.passengers.ifEmpty { "—" })
                                        cells.forEachIndexed { i, t ->
                                            val unsure = i == 3 && r.cell(ReportField.KM)?.needsReview == true
                                            Text(t, Modifier.weight(weights[i]).then(if (unsure) Modifier.background(ReaderColors.uncertain.copy(alpha = 0.3f)) else Modifier),
                                                fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                                                color = if (dup) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                    HorizontalDivider(color = ReaderColors.rule().copy(alpha = 0.25f))
                                }
                                item {
                                    Text("لمس هر ردیف = ویرایش · خاکستری = از قبل در برنامه هست (تیک نخورده) · زرد = نامطمئن",
                                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
                                }
                            }
                        }
                        val picked = chosen.mapNotNull { drafts[it] }
                        Surface(tonalElevation = 3.dp) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("${picked.size} انتخاب‌شده", fontWeight = FontWeight.Bold)
                                    Text("${fmtNum(picked.sumOf { it.km })} کیلومتر", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                FilledTonalButton({ group = true }, enabled = picked.isNotEmpty(), modifier = Modifier.testTag("vision-bulk-group")) {
                                    Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("گروهی")
                                }
                                Button({ step = BulkStep.REVIEW }, enabled = picked.isNotEmpty(), modifier = Modifier.testTag("vision-bulk-review")) {
                                    Text("بررسی و ثبت"); Spacer(Modifier.width(4.dp)); Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                    BulkStep.REVIEW -> {
                        val picked = chosen.sorted().mapNotNull { drafts[it] }
                        var total by remember(picked) { mutableStateOf<Long?>(null) }
                        LaunchedEffect(picked) { total = picked.sumOf { vm.estimateIncome(it) ?: 0L } }
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ReaderCard(tag = "vision-bulk-summary") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    ReaderBadge(Icons.Outlined.Layers, ReaderColors.checked); Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text("${picked.size} سرویس ثبت می‌شود", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                        Text("${cmp.start} تا ${cmp.end}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                val minutes = picked.sumOf { ReportServiceDraft.minutes(it.startTime, it.endTime) ?: 0 }
                                BulkSummaryLine("مجموع کیلومتر", fmtNum(picked.sumOf { it.km }))
                                BulkSummaryLine("مجموع ساعت در اختیار", if (minutes > 0) "${minutes / 60} ساعت" else fmtNum(picked.sumOf { it.hours }) + " ساعت")
                                BulkSummaryLine("نوع‌ها", picked.groupingBy { it.type.label }.eachCount().entries.joinToString(" / ") { "${it.key} ${it.value}" })
                                BulkSummaryLine("درآمد (نرخ‌های همان سال)", total?.let { "%,d تومان".format(java.util.Locale.US, it) } ?: "…")
                                BulkSummaryLine("ویرایش‌شده توسط شما", "${editedRows.count { it in chosen }} ردیف")
                            }
                            val skipped = inApp.size
                            if (skipped > 0) NoteCard(Icons.Outlined.Check, ReaderColors.checked, "$skipped ردیف از قبل در برنامه بود و دوباره ثبت نمی‌شود (تیک نخورده‌اند).")
                            val noTime = picked.count { it.startTime.isEmpty() || it.endTime.isEmpty() }
                            if (noTime > 0) NoteCard(Icons.Outlined.WarningAmber, ReaderColors.uncertain, "$noTime ردیف ساعت ورود/خروج ندارد؛ ساعت «نامشخص» ثبت می‌شود و بعداً قابل تکمیل است.")
                            NoteCard(Icons.Outlined.Undo, MaterialTheme.colorScheme.primary, "کل این ثبت گروهی با یک دکمه («بازگردانی ثبت گروهی») قابل برگشت است.")
                            Button({ vm.registerMany(picked) { msg -> onNotice(msg); onDismiss() } }, Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("vision-bulk-confirm"),
                                enabled = picked.isNotEmpty() && !vm.bulkBusy, shape = RoundedCornerShape(16.dp)) {
                                if (vm.bulkBusy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                else { Icon(Icons.Outlined.Check, null); Spacer(Modifier.width(8.dp)); Text("ثبت یک‌جای ${picked.size} سرویس", fontWeight = FontWeight.Bold) }
                            }
                            TextButton({ step = BulkStep.DRAFT }, Modifier.align(Alignment.CenterHorizontally)) { Text("برگشت به پیش‌نویس") }
                        }
                    }
                }
            }
        }
    }
    editing?.let { index ->
        val d = drafts[index]
        if (d == null) LaunchedEffect(index) { editing = null } else {
            val form = remember(index) { DraftForm(d) }
            var applyAll by remember(index) { mutableStateOf(false) }
            val others = chosen.count { it != index }
            ModalBottomSheet(onDismissRequest = { editing = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                DraftEditor(vm, form, "ویرایش ردیف $index", if (read.rows.firstOrNull { it.index == index }?.needsReview == true) "نامطمئن" else "ردیف $index",
                    "ذخیره در پیش‌نویس", "vision-bulk-save", onCancel = { editing = null }, onConfirm = { nd ->
                        drafts[index] = nd
                        if (index !in editedRows) editedRows.add(index)
                        if (applyAll) chosen.filter { it != index }.forEach { o ->
                            drafts[o]?.let { od -> drafts[o] = od.copy(startTime = nd.startTime, endTime = nd.endTime, passengers = nd.passengers, personnelIds = nd.personnelIds) }
                            if (o !in editedRows) editedRows.add(o)
                        }
                        editing = null
                    }) {
                    if (others > 0) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)).clickable { applyAll = !applyAll }) {
                        Checkbox(applyAll, { applyAll = it })
                        Text("ساعت و سرنشین برای $others ردیف انتخاب‌شدهٔ دیگر هم اعمال شود", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
    if (group) {
        var gStart by remember { mutableStateOf("") }
        var gEnd by remember { mutableStateOf("") }
        var gPassengers by remember { mutableStateOf("") }
        var gType by remember { mutableStateOf<ServiceType?>(null) }
        AlertDialog(onDismissRequest = { group = false }, title = { Text("ویرایش گروهی ${chosen.size} ردیف") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("فقط فیلدهایی که پر کنید روی ردیف‌های انتخاب‌شده اعمال می‌شود.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(gStart, { gStart = it }, Modifier.weight(1f), label = { Text("ورود") }, singleLine = true)
                        OutlinedTextField(gEnd, { gEnd = it }, Modifier.weight(1f), label = { Text("خروج") }, singleLine = true)
                    }
                    OutlinedTextField(gPassengers, { gPassengers = it }, Modifier.fillMaxWidth(), label = { Text("سرنشین") }, singleLine = true)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(gType == null, { gType = null }, label = { Text("بدون تغییر") })
                        TYPE_CHOICES.forEach { t -> FilterChip(gType == t, { gType = t }, label = { Text(t.label) }) }
                    }
                }
            },
            confirmButton = {
                TextButton({
                    chosen.forEach { i ->
                        drafts[i]?.let { d ->
                            drafts[i] = d.copy(
                                startTime = PersianInput.latin(gStart).trim().ifEmpty { d.startTime },
                                endTime = PersianInput.latin(gEnd).trim().ifEmpty { d.endTime },
                                passengers = gPassengers.trim().ifEmpty { d.passengers },
                                type = gType ?: d.type)
                        }
                        if (i !in editedRows) editedRows.add(i)
                    }
                    group = false
                }, Modifier.testTag("vision-bulk-group-apply")) { Text("اعمال") }
            },
            dismissButton = { TextButton({ group = false }) { Text("انصراف") } })
    }
}

@Composable
private fun BulkStat(value: String, label: String, modifier: Modifier, highlight: Boolean = false) {
    Surface(modifier, shape = RoundedCornerShape(16.dp),
        color = if (highlight) ReaderColors.checked.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)) {
        Column(Modifier.padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BulkSummaryLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}

@Composable
internal fun NoteCard(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, text: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tint.copy(alpha = 0.12f)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint); Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}
