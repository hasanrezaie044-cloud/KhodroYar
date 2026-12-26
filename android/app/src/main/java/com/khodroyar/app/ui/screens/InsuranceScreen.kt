package com.khodroyar.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.khodroyar.app.core.records.DocumentCategory
import com.khodroyar.app.core.records.DocumentStatus
import com.khodroyar.app.core.records.RecordKey
import com.khodroyar.app.core.records.RecordKind
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.db.InsuranceEntity
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.data.repo.effectiveDocumentDates
import com.khodroyar.app.data.repo.syncDocumentDatesFromRecords
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import kotlinx.coroutines.launch

/**
 * Insurance & documents (6.0.0 round 5, board B-09).
 *
 * Header subtitle «N مدرک | M مورد نزدیک انقضا», the most urgent document as a ring card with «ثبت تمدید» and
 * «یادآوری», every other document as a card with its remaining-time bar, a «۱۲ ماه آینده» expiry timeline,
 * dashed «مدارک پیشنهادی» for missing common documents and the «ثبت مدرک» FAB. Every card body opens the
 * existing details page (there is no separate details button); the form and DAO calls are unchanged.
 */
@Composable
fun InsuranceScreen(repository: AppRepository, openForm: Boolean = false) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val insurance by repository.insurance.observeAll().collectAsState(initial = emptyList())
    var showForm by remember { mutableStateOf(openForm) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var newType by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf<RecordKey?>(null) }

    if (showForm) {
        InsuranceForm(repository, editingId, initialType = newType) { showForm = false; editingId = null; newType = null }
        return
    }

    val today = remember { Jalali.todayString() }
    // Most urgent first: expired, then soonest expiry, undated last.
    val sorted = remember(insurance, today) {
        insurance.sortedWith(compareBy<InsuranceEntity> { if (it.expiryDate.isBlank()) 1 else 0 }.thenBy { it.expiryDate })
    }
    val urgentCount = remember(sorted, today) {
        sorted.count { DocumentStatus.of(it.expiryDate, today).kind.let { k -> k == DocumentStatus.Kind.SOON || k == DocumentStatus.Kind.EXPIRED } }
    }
    val featured = remember(sorted, today) {
        sorted.firstOrNull { DocumentStatus.of(it.expiryDate, today).kind.let { k -> k == DocumentStatus.Kind.SOON || k == DocumentStatus.Kind.EXPIRED } }
    }
    val others = remember(sorted, featured) { sorted.filter { it.id != featured?.id } }
    val suggestions = remember(insurance) {
        listOf(
            Triple("معاینهٔ فنی", "معاینه فنی", Icons.Outlined.FactCheck),
            Triple("کارت خودرو", "کارت خودرو", Icons.Outlined.Badge),
            Triple("گواهینامه", "گواهینامه", Icons.Outlined.ContactPage),
        ).filter { (_, type, _) -> insurance.none { type.substringBefore(' ') in it.type } }
    }

    ToolHeader(subtitle = "${money(insurance.size)} مدرک  |  ${money(urgentCount)} مورد نزدیک انقضا")

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("insurance-booklets"),
            contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (insurance.isEmpty()) item(key = "empty") {
                EmptyState("بیمه یا مدرکی ثبت نشده", "", Icons.Outlined.Shield)
            }
            featured?.let { doc ->
                item(key = "featured-${doc.id}") {
                    val reminderOn = tr("یادآوری روشن شد", "Reminder on")
                    val reminderOff = tr("یادآوری خاموش شد", "Reminder off")
                    FeaturedDocumentCard(doc, today,
                        onOpen = { details = RecordKey(RecordKind.INSURANCE, doc.id) },
                        onRenew = { editingId = doc.id; showForm = true },
                        onReminder = {
                            scope.launch {
                                repository.insurance.insert(doc.copy(reminder = !doc.reminder))
                                toast.show(if (!doc.reminder) reminderOn else reminderOff)
                            }
                        })
                }
            }
            items(others, key = { it.id }) { doc ->
                DocumentCard(doc, today) { details = RecordKey(RecordKind.INSURANCE, doc.id) }
            }
            if (sorted.any { it.expiryDate.isNotBlank() }) item(key = "timeline") { ExpiryTimeline(sorted, today) }
            if (suggestions.isNotEmpty()) {
                item(key = "suggest-title") {
                    Text("مدارک پیشنهادی", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp, start = 4.dp))
                }
                item(key = "suggest") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        suggestions.forEach { (label, type, icon) ->
                            SuggestedDocument(label, icon, Modifier.weight(1f)) { editingId = null; newType = type; showForm = true }
                        }
                        repeat(3 - suggestions.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        RoundFab(tr("ثبت مدرک", "Add document"), Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("insurance-add")) {
            editingId = null; newType = null; showForm = true
        }
    }

    details?.let { key ->
        RecordDetailsPage(
            repository = repository,
            key = key,
            onDismiss = { details = null },
            onEdit = { details = null; editingId = key.id; showForm = true },
        )
    }
}

private fun dayMonthYear(date: String): String = Jalali.parse(date)?.let { "${it.day} ${Jalali.monthName(it.month)} ${it.year}" } ?: date

/** Most urgent document: status pill, title, expiry with weekday, a days-left ring, «ثبت تمدید» and «یادآوری». */
@Composable
private fun FeaturedDocumentCard(item: InsuranceEntity, today: String, onOpen: () -> Unit, onRenew: () -> Unit, onReminder: () -> Unit) {
    val status = remember(item.expiryDate, today) { DocumentStatus.of(item.expiryDate, today) }
    val expired = status.kind == DocumentStatus.Kind.EXPIRED
    val days = status.daysLeft ?: 0
    val accents = com.khodroyar.app.ui.theme.appAccents
    val warn = toneColors(Tone.WARNING)
    val ringColor = if (expired) MaterialTheme.colorScheme.error else accents.chart[2 % accents.chart.size]
    val openLabel = tr("باز کردن مدرک", "Open document")
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().testTag("insurance-booklet-${item.id}")
            .semantics { contentDescription = "${item.type}، ${status.label}، $openLabel" },
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, if (expired) MaterialTheme.colorScheme.error else warn.content.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                    Surface(shape = RoundedCornerShape(50), color = if (expired) MaterialTheme.colorScheme.errorContainer else warn.container,
                        contentColor = if (expired) MaterialTheme.colorScheme.onErrorContainer else warn.content) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(if (expired) Icons.Outlined.ErrorOutline else Icons.Outlined.Schedule, null, Modifier.size(16.dp))
                            Text(if (expired) "منقضی شده" else "نزدیک انقضا", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("insurance-status-${item.id}"))
                        }
                    }
                    Text(item.type.ifBlank { "مدرک" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                    val d = Jalali.parse(item.expiryDate)
                    Text("انقضا: ${d?.let { "${Jalali.weekdayName(it.year, it.month, it.day)} ${dayMonthYear(item.expiryDate)}" } ?: item.expiryDate}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.width(12.dp))
                val fraction = if (expired) 1f else (1f - days / 365f).coerceIn(0.05f, 1f)
                ProgressRing(fraction, size = 112.dp, stroke = 10.dp, color = ringColor) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(money(kotlin.math.abs(days)), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(if (expired) "روز گذشته" else "روز مانده", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onRenew, modifier = Modifier.weight(1.75f).heightIn(min = 52.dp).testTag("insurance-renew-${item.id}"),
                    shape = RoundedCornerShape(50)) {
                    Icon(Icons.Outlined.Autorenew, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                    Text("ثبت تمدید", fontWeight = FontWeight.Bold, maxLines = 1)
                }
                FilledTonalButton(onClick = onReminder, modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("insurance-reminder-${item.id}"),
                    shape = RoundedCornerShape(50), contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Icon(if (item.reminder) Icons.Outlined.NotificationsActive else Icons.Outlined.NotificationsOff, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("یادآوری", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

/** A document card: shape icon, title, issuer, status pill and the remaining-time bar. The whole card opens details. */
@Composable
private fun DocumentCard(item: InsuranceEntity, today: String, onOpen: () -> Unit) {
    val status = remember(item.expiryDate, today) { DocumentStatus.of(item.expiryDate, today) }
    val category = remember(item.type) { DocumentCategory.of(item.type) }
    val tone = when (status.kind) {
        DocumentStatus.Kind.EXPIRED -> Tone.ERROR
        DocumentStatus.Kind.SOON -> Tone.WARNING
        DocumentStatus.Kind.VALID -> Tone.POSITIVE
        DocumentStatus.Kind.NO_DATE -> Tone.NEUTRAL
    }
    val pill = when (status.kind) {
        DocumentStatus.Kind.EXPIRED -> "منقضی شده"
        DocumentStatus.Kind.SOON -> "نزدیک انقضا"
        DocumentStatus.Kind.VALID -> "معتبر"
        DocumentStatus.Kind.NO_DATE -> "بدون تاریخ"
    }
    val openLabel = tr("باز کردن مدرک", "Open document")
    PaperCard(
        Modifier.testTag("insurance-booklet-${item.id}").semantics { contentDescription = "${item.type}، ${status.label}، $openLabel" },
        contentPadding = PaddingValues(16.dp),
        onClick = onOpen,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapeIcon(when (category) {
                DocumentCategory.INSURANCE -> Icons.Outlined.VerifiedUser
                DocumentCategory.INSPECTION -> Icons.Outlined.FactCheck
                DocumentCategory.LICENSE -> Icons.Outlined.Badge
                DocumentCategory.OWNERSHIP -> Icons.Outlined.Description
                DocumentCategory.OTHER -> Icons.Outlined.Description
            }, tone = tone, shape = ExpressiveShapes.Cookie9, size = 48.dp)
            Column(Modifier.weight(1f)) {
                Text(item.type.ifBlank { "مدرک" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                val sub = listOf(item.company, item.policyNumber).filter { it.isNotBlank() }.joinToString("  |  ")
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val pair = toneColors(tone)
            Surface(shape = RoundedCornerShape(50), color = pair.container, contentColor = pair.content) {
                Text(pill, Modifier.padding(horizontal = 10.dp, vertical = 4.dp).testTag("insurance-status-${item.id}"),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        if (item.expiryDate.isNotBlank()) {
            val days = status.daysLeft ?: 0
            val remaining = (days / 365f).coerceIn(0f, 1f)
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50))) {
                if (remaining > 0f) Box(Modifier.fillMaxWidth(remaining.coerceAtLeast(0.03f)).fillMaxHeight()
                    .background(toneColors(tone).content, RoundedCornerShape(50)))
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(if (days >= 0) "${money(days)} روز مانده" else "${money(-days)} روز گذشته", Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text("تا ${dayMonthYear(item.expiryDate)}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

/** «۱۲ ماه آینده»: expiries in the next year on a month axis (current month at the start edge). */
@Composable
private fun ExpiryTimeline(docs: List<InsuranceEntity>, today: String) {
    val now = remember(today) { Jalali.parse(today) }
    val upcoming = remember(docs, today) {
        docs.mapNotNull { doc ->
            val days = if (doc.expiryDate.isBlank()) null else Jalali.daysBetween(today, doc.expiryDate)
            if (days == null || days < 0 || days > 365) null else doc to days
        }
    }
    PaperCard(Modifier.testTag("insurance-timeline"), contentPadding = PaddingValues(16.dp)) {
        Text("۱۲ ماه آینده", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(64.dp)) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp).fillMaxWidth().height(4.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50)))
            var lastBias = -2f
            var lifted = false
            upcoming.sortedBy { it.second }.forEach { (doc, days) ->
                val bias = (days / 365f * 2f - 1f).coerceIn(-0.95f, 0.95f)
                lifted = if (bias - lastBias < 0.3f) !lifted else false
                lastBias = bias
                val tone = if (days <= DocumentStatus.SOON_DAYS) Tone.WARNING else Tone.POSITIVE
                val pair = toneColors(tone)
                Column(Modifier.align(androidx.compose.ui.BiasAlignment(bias, 1f)), horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(shape = RoundedCornerShape(10.dp), color = pair.container, contentColor = pair.content,
                        modifier = Modifier.padding(bottom = if (lifted) 22.dp else 4.dp)) {
                        Text(shortDocName(doc.type), Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Box(Modifier.size(18.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape).padding(3.dp)
                        .background(pair.content, CircleShape))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            val start = now?.month ?: 1
            (0 until 12).forEach { i ->
                val m = (start - 1 + i) % 12 + 1
                Text(ShortMonths[m - 1], Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

private fun shortDocName(type: String): String = when {
    "بدنه" in type -> "بدنه"
    "ثالث" in type -> "ثالث"
    "معاینه" in type -> "معاینه"
    else -> type.trim().split(' ').firstOrNull().orEmpty().take(10).ifBlank { "مدرک" }
}

/** Dashed «افزودن» card for a common document that is not recorded yet; opens the normal form with the type filled. */
@Composable
private fun SuggestedDocument(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onAdd: () -> Unit) {
    val outline = MaterialTheme.colorScheme.outline
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onAdd)
            .drawBehind {
                drawRoundRect(outline.copy(alpha = 0.6f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(20.dp.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx(),
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()))))
            }
            .padding(vertical = 16.dp, horizontal = 6.dp).testTag("insurance-suggest-$label"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("افزودن", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Icon(Icons.Outlined.Add, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun InsuranceForm(repository: AppRepository, editingId: String?, initialType: String? = null, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val toast = LocalToast.current

    var type by remember { mutableStateOf(initialType ?: "بیمه شخص ثالث") }
    var expiryDate by remember { mutableStateOf("") }
    var costText by remember { mutableStateOf("") }
    var company by remember { mutableStateOf("") }
    var policyNumber by remember { mutableStateOf("") }
    var reminder by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(editingId == null) }

    LaunchedEffect(editingId) {
        if (editingId != null) {
            repository.insurance.byId(editingId)?.let { item ->
                type = item.type
                expiryDate = item.expiryDate
                costText = if (item.cost > 0) item.cost.toLong().toString() else ""
                company = item.company
                policyNumber = item.policyNumber
                reminder = item.reminder
            }
            loaded = true
        }
    }

    if (!loaded) return

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .clearFocusOnTap()
                .padding(horizontal = AppDimens.screenPadding)
                .padding(top = AppDimens.gutter, bottom = AppDimens.gutter),
            verticalArrangement = Arrangement.spacedBy(AppDimens.gutter),
        ) {
            FormSection("نوع بیمه یا مدرک", Icons.Outlined.Shield, collapsible = false) {
                TextFieldR("نوع", type, { type = it })
            }
            FormSection("تاریخ انقضا و یادآوری", Icons.Outlined.Event, collapsible = false) {
                JalaliDateField("تاریخ انقضا", expiryDate, { expiryDate = it })
                Spacer(Modifier.height(AppDimens.gap))
                SwitchRow(
                    "یادآوری پیش از انقضا", "",
                    reminder,
                ) { reminder = it }
            }
            FormSection("هزینه و مشخصات", Icons.Outlined.Description, collapsible = false) {
                MoneyField("هزینه", costText, { costText = it })
                Spacer(Modifier.height(AppDimens.gap))
                TextFieldR("شرکت بیمه", company, { company = it })
                Spacer(Modifier.height(AppDimens.gap))
                TextFieldR("شماره بیمه‌نامه", policyNumber, { policyNumber = it }, imeAction = ImeAction.Done)
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shadowElevation = 8.dp) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = AppDimens.screenPadding, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight), shape = FieldShape) {
                    Text(tr("انصراف", "Cancel"))
                }
                Button(
                    onClick = {
                        scope.launch {
                            val id = editingId ?: java.util.UUID.randomUUID().toString()
                            repository.insurance.insert(
                                InsuranceEntity(
                                    id = id,
                                    type = type.ifBlank { "بیمه" },
                                    expiryDate = expiryDate,
                                    cost = costText.asDouble(),
                                    company = company.trim(),
                                    policyNumber = policyNumber.trim(),
                                    reminder = reminder,
                                    timestamp = System.currentTimeMillis().toString(),
                                )
                            )
                            // A renewal here also moves the Settings reminder date forward (6.9.2).
                            runCatching { repository.syncDocumentDatesFromRecords() }
                                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                            runCatching {
                                com.khodroyar.app.notifications.ReminderScheduler.clearRenewedDocumentAlerts(context, repository.effectiveDocumentDates())
                            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                            toast.show(if (editingId != null) "رکورد به‌روزرسانی شد" else "رکورد ثبت شد")
                            onClose()
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight),
                    shape = FieldShape,
                ) { Text(tr("ذخیره", "Save")) }
            }
        }
    }
}
