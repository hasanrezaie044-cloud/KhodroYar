package com.khodroyar.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.text.PersianInput
import com.khodroyar.app.vision.ReportField
import com.khodroyar.app.vision.ReportRead
import com.khodroyar.app.vision.ReportRowRead
import com.khodroyar.app.vision.ReportServiceDraft
import com.khodroyar.app.vision.VisionReportComparison
import com.khodroyar.app.vision.VisionReportViewModel

/**
 * 8.0.0 step 5 «ثبت» (7.7 merged design): the sheet's new rows one by one — «۱ از ۳» — each with the «برگه» values,
 * the live «درآمد این سرویس» and the full add-service form, plus «ثبت یک‌جا» for all of them. Registered rows are
 * linked to the archived scan.
 */
@Composable
internal fun RegisterStage(vm: VisionReportViewModel, cmp: VisionReportComparison.Result, read: ReportRead, onNotice: (String) -> Unit,
    onBackToCompare: () -> Unit) {
    val rows = cmp.items.filter { it.group == VisionReportComparison.Group.REPORT_ONLY }.mapNotNull { it.row }.sortedBy { it.index }
    val pending = rows.filter { it.index !in vm.registeredRows }
    var at by remember(rows.size) { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf<ReportRowRead?>(null) }
    var bulk by remember { mutableStateOf(false) }
    val current = rows.getOrNull(at.coerceIn(0, (rows.size - 1).coerceAtLeast(0)))
    LazyColumn(Modifier.fillMaxSize().testTag("vision-register"), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("ثبت سرویس‌های جدید", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("${vm.registeredRows.size} ثبت‌شده · ${pending.size} مانده", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("vision-register-counts"))
                }
                if (rows.isNotEmpty()) Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text("${at + 1} از ${rows.size}", Modifier.padding(horizontal = 12.dp, vertical = 6.dp).testTag("vision-register-position"),
                        fontWeight = FontWeight.Bold)
                }
            }
        }
        if (current == null) item {
            ReaderCard(tag = "vision-register-empty") {
                Text("ردیف تازه‌ای برای ثبت نیست", fontWeight = FontWeight.Bold)
                Text("همهٔ ردیف‌های این برگه در برنامه هست یا ثبت شده.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onBackToCompare) { Text("بازگشت به مقایسه") }
            }
        } else item { RegisterCard(vm, current, registered = current.index in vm.registeredRows, onOpen = { adding = current }) }
        if (rows.size > 1) item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ at = (at - 1).coerceAtLeast(0) }, enabled = at > 0, modifier = Modifier.weight(1f).testTag("vision-register-prev")) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, null); Spacer(Modifier.width(6.dp)); Text("قبلی")
                }
                OutlinedButton({ at = (at + 1).coerceAtMost(rows.size - 1) }, enabled = at < rows.size - 1, modifier = Modifier.weight(1f).testTag("vision-register-next")) {
                    Text("بعدی"); Spacer(Modifier.width(6.dp)); Icon(Icons.AutoMirrored.Outlined.ArrowBack, null)
                }
            }
        }
        if (pending.size > 1) item {
            Button({ bulk = true }, Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("vision-register-bulk"), shape = RoundedCornerShape(20.dp)) {
                Icon(Icons.Outlined.Layers, null); Spacer(Modifier.width(8.dp)); Text("ثبت یک‌جای ${pending.size} ردیف", fontWeight = FontWeight.Bold)
            }
        }
        if (vm.bulkUndoCount > 0) item {
            OutlinedButton({ vm.undoBulk(onNotice) }, Modifier.fillMaxWidth().testTag("vision-register-undo"), enabled = !vm.bulkBusy) {
                Icon(Icons.Outlined.Undo, null); Spacer(Modifier.width(6.dp)); Text("بازگردانی ثبت گروهی (${vm.bulkUndoCount} سرویس)")
            }
        }
    }
    adding?.let { row ->
        ServiceFormSheet(vm, row, onDismiss = { adding = null }, onSave = { draft ->
            adding = null
            vm.insertService(draft) { msg -> onNotice(msg); if (at < rows.size - 1) at++ }
        })
    }
    if (bulk) BulkRegisterDialog(vm, read, cmp, onDismiss = { bulk = false }, onNotice = onNotice)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RegisterCard(vm: VisionReportViewModel, row: ReportRowRead, registered: Boolean, onOpen: () -> Unit) {
    val draft = remember(row) { ReportServiceDraft.fromRow(row) }
    var income by remember(row) { mutableStateOf<Long?>(null) }
    LaunchedEffect(row) { income = vm.estimateIncome(draft) }
    ReaderCard(tag = "vision-register-card") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ردیف ${row.index} · ${draft.date}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Surface(shape = RoundedCornerShape(50), color = Color(0xFF7FE3D2).copy(alpha = 0.3f)) {
                Text("برگه", Modifier.padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
        }
        val route = listOf(draft.origin, draft.destination).filter { it.isNotBlank() }.joinToString(" ← ")
        if (route.isNotEmpty()) Text(route, style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            fun n(v: Double) = PersianInput.display(java.math.BigDecimal.valueOf(v))
            AssistChip({}, label = { Text(draft.type.label) })
            if (draft.km > 0) AssistChip({}, label = { Text("${n(draft.km)} کیلومتر") })
            if (draft.hours > 0) AssistChip({}, label = { Text("${n(draft.hours)} ساعت") })
            if (draft.startTime.isNotBlank()) AssistChip({}, label = { Text("شروع ${draft.startTime}") })
            if (draft.requestNumber.isNotBlank()) AssistChip({}, label = { Text("سری ${draft.requestNumber}") })
            if (row.value(ReportField.DRIVER).isNotBlank()) AssistChip({}, label = { Text("راننده: ${row.value(ReportField.DRIVER)}") })
        }
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("درآمد این سرویس", modifier = Modifier.weight(1f))
                Text(income?.let { com.khodroyar.app.core.analytics.Analytics.formatNumber(it) + " تومان" } ?: "—", fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("vision-register-income"))
            }
        }
        if (registered) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.TaskAlt, null, tint = ReaderColors.checked); Spacer(Modifier.width(6.dp))
            Text("این ردیف ثبت شد و به اسکن پیوند خورد.", color = ReaderColors.checked, fontWeight = FontWeight.Bold)
        } else Button(onOpen, Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("vision-register-open"), shape = RoundedCornerShape(18.dp)) {
            Icon(Icons.Outlined.EditNote, null); Spacer(Modifier.width(8.dp)); Text("بازبینی و ثبت با فرم کامل", fontWeight = FontWeight.Bold)
        }
    }
}
