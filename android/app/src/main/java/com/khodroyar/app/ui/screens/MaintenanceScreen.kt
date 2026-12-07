package com.khodroyar.app.ui.screens

import com.khodroyar.app.core.records.RecordKey
import com.khodroyar.app.core.records.RecordKind
import com.khodroyar.app.core.records.RecordDetails
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.analytics.Analytics
import com.khodroyar.app.core.finance.MaintenanceType
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.CarType
import com.khodroyar.app.core.rates.RatesByYear
import com.khodroyar.app.data.db.MaintenanceEntity
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import kotlinx.coroutines.launch

/** Maintenance + mileage based oil-change tracker. */
@Composable
fun MaintenanceScreen(
    repository: AppRepository,
    /** Opened from a calendar day: go straight to the entry form with this date. */
    quickDate: String? = null,
    onQuickDone: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val year = remember { Jalali.currentYear() }
    val records by repository.maintenances().collectAsState(initial = emptyList())
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)
    val ratesByYear by repository.ratesByYear.collectAsState(initial = RatesByYear.empty())
    val serviceRevision by remember { repository.maintenanceInputsChanged() }.collectAsState(initial = 0)
    val vehicleKm = settings.vehicleCurrentKm
    var editingVehicleKm by remember { mutableStateOf(false) }
    var vehicleKmText by remember(vehicleKm) {
        mutableStateOf(if (vehicleKm > 0) vehicleKm.trimNumber().digitsOnly() else "")
    }
    val rates = remember(ratesByYear, year) { ratesByYear.forYear(year) }

    // Due status: remaining = nextReplacementKm - vehicleCurrentKm
    val trackedItems by produceState(
        initialValue = emptyList<Pair<MaintenanceType, Analytics.ServiceDue>>(),
        records, serviceRevision, rates, settings,
    ) {
        val types = listOf(
            MaintenanceType.OIL_CHANGE to rates.oilChangeKmInterval,
            MaintenanceType.TIMING_BELT to rates.timingBeltKmInterval,
            MaintenanceType.SPARK_PLUG to rates.sparkPlugKmInterval,
            MaintenanceType.BRAKE_PAD to rates.brakePadKmInterval,
            MaintenanceType.FUEL_FILTER to rates.fuelFilterKmInterval,
        )
        value = types.map { (mt, interval) ->
            mt to repository.maintenanceDue(
                typeWire = mt.wire,
                label = mt.label,
                interval = interval,
                currentOdometer = settings.vehicleCurrentKm,
                nextKmOverride = settings.nextKmFor(mt.wire),
                baseCurrentKm = settings.currentKmFor(mt.wire),
            )
        }
    }

    var selectedYear by remember { mutableStateOf(year) }
    // 5.9.0: no per-module search; history is a month booklet (global search still finds records).
    val yearCost by remember(selectedYear) { repository.maintenanceCost("$selectedYear/") }.collectAsState(initial = 0.0)

    val today = remember { Jalali.todayString() }
    val pace by remember(today) { repository.drivingPace(today) }.collectAsState(initial = null)
    var recordingType by remember { mutableStateOf<MaintenanceType?>(null) }
    var showForm by remember { mutableStateOf(quickDate != null) }
    var editing by remember { mutableStateOf<MaintenanceEntity?>(null) }
    var details by remember { mutableStateOf<RecordKey?>(null) }
    var editingTracked by remember { mutableStateOf<MaintenanceType?>(null) }

    if (showForm) {
        MaintenanceForm(repository, settings, rates, records, initialDate = quickDate, initialType = recordingType) {
            showForm = false
            if (quickDate != null) onQuickDone()
        }
        return
    }
    if (editing != null) {
        MaintenanceForm(repository, settings, rates, records, existing = editing) { editing = null }
        return
    }
    if (editingTracked != null) {
        val mt = editingTracked!!
        TrackedServiceKmEditor(
            type = mt,
            intervalKm = Analytics.intervalFor(mt.wire, rates),
            settings = settings,
            due = trackedItems.firstOrNull { it.first == mt }?.second,
            onClose = { editingTracked = null },
            onSave = { current, next ->
                scope.launch {
                    repository.updateSettings { it.withTrackedKm(mt.wire, current, next) }
                    toast.show("${mt.label}: کیلومتر ذخیره شد")
                    editingTracked = null
                }
            },
        )
        return
    }

    // Board 18 data: the selected year's monthly costs, record count, and which records carry a receipt.
    val monthRows by remember(selectedYear) { repository.maintenanceMonths(selectedYear) }.collectAsState(initial = emptyList())
    val monthValues = remember(monthRows) {
        (1..12).map { m -> monthRows.firstOrNull { it.month.takeLast(2).toIntOrNull() == m }?.total ?: 0.0 }
    }
    val yearCount = monthRows.sumOf { it.count }
    val activeMonths = monthValues.count { it > 0 }
    var chartMonth by remember(selectedYear) { mutableStateOf<Int?>(null) }
    val withReceipt by remember { repository.recordsWithAttachments(RecordKind.MAINTENANCE.attachmentType ?: "maintenance") }
        .collectAsState(initial = emptyList())
    val years = remember(records, year, selectedYear) {
        (records.mapNotNull { Jalali.parse(it.date)?.year } + year + selectedYear).distinct().sortedDescending()
    }
    val recent = remember(records) { records.sortedWith(compareByDescending<MaintenanceEntity> { it.date }.thenByDescending { it.timestamp }).take(5) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("maintenance-list"),
            contentPadding = PaddingValues(
                start = AppDimens.screenPadding,
                end = AppDimens.screenPadding,
                top = 4.dp,
                bottom = 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(AppDimens.gap),
        ) {
            /* ------------------------------------------- vehicle  |  odometer  |  records */
            item(key = "maintenance-vehicle") {
                val vehicle = settings.vehicleName.ifBlank { rates.defaultCarType.label }
                Row(Modifier.fillMaxWidth().clickable { editingVehicleKm = true }.padding(horizontal = 4.dp, vertical = 2.dp)
                    .testTag("maintenance-vehicle-km"), verticalAlignment = Alignment.CenterVertically) {
                    Text(listOf(vehicle, "${money(settings.vehicleCurrentKm)} کیلومتر", "${money(yearCount)} رکورد در $selectedYear")
                        .joinToString("  |  "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Outlined.Edit, tr("ویرایش کیلومتر فعلی", "Edit odometer"), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            /* ------------------------------------------------------ periodic services */
            item(key = "maintenance-periodic") {
                val overdueCount = trackedItems.count { (t, due) -> due.isOverdue && isConfigured(settings, t, due) }
                // 5.9.1: collapsed by default and the user's last choice is remembered, so the
                // section never re-opens by itself on every visit.
                val (periodicOpen, setPeriodicOpen) = rememberPersistedFlag(PersistedUiState.MAINTENANCE_PERIODIC_EXPANDED, false)
                val periodicState = if (periodicOpen) tr("باز", "Expanded") else tr("بسته", "Collapsed")
                PaperCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                    CollapsibleSectionTitle(
                        title = "سرویس‌های دوره‌ای",
                        englishTitle = "Periodic services",
                        action = if (overdueCount > 0) "${money(overdueCount)} مورد گذشته" else "${money(trackedItems.size)} مورد",
                        icon = Icons.Outlined.EventRepeat,
                        expanded = periodicOpen,
                        onToggle = { setPeriodicOpen(!periodicOpen) },
                        modifier = Modifier.testTag("maintenance-periodic-toggle").semantics { stateDescription = periodicState },
                    )
                    if (periodicOpen) Column(Modifier.testTag("maintenance-periodic-content")) {
                        trackedItems.forEachIndexed { index, (itemType, due) ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            MaintenanceForecastCard(itemType, due, pace, today,
                                configured = isConfigured(settings, itemType, due),
                                onRecord = { recordingType = itemType; showForm = true },
                                onSettings = { editingTracked = itemType })
                        }
                    }
                }
            }
            /* ------------------------------------------------ year cost  |  average  |  count */
            item(key = "maintenance-stats") {
                Row(Modifier.fillMaxWidth().testTag("maintenance-stats"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MaintenanceStat("هزینهٔ $selectedYear", amount(yearCost), Modifier.weight(1.3f).testTag("maintenance-year-cost"))
                    MaintenanceStat("میانگین ماه فعال", amount(if (activeMonths > 0) yearCost / activeMonths else 0.0), Modifier.weight(1.3f))
                    MaintenanceStat("رکورد", money(yearCount), Modifier.weight(0.8f))
                }
            }
            /* ------------------------------------------------------- monthly chart */
            item(key = "maintenance-chart") {
                PaperCard(Modifier.testTag("maintenance-chart"), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("هزینه به تفکیک ماه", style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        YearPicker(selectedYear, years, tag = "maintenance-year") { selectedYear = it }
                    }
                    MonthBars(
                        values = monthValues, selected = chartMonth, onSelect = { chartMonth = it },
                        tooltip = chartMonth?.let { m -> "${Jalali.monthName(m)}  |  ${amount(monthValues[m - 1])}" },
                        modifier = Modifier.padding(top = 6.dp),
                        description = "هزینهٔ تعمیرات هر ماه در $selectedYear",
                    )
                }
            }
            /* ------------------------------------------------------- recent repairs */
            item(key = "maintenance-recent") {
                if (recent.isNotEmpty()) PaperCard(Modifier.testTag("maintenance-recent"), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    recent.forEachIndexed { index, item ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        RecentRepairRow(item, hasReceipt = item.attachmentPath.isNotBlank() || item.id in withReceipt) {
                            details = RecordKey(RecordKind.MAINTENANCE, item.id)
                        }
                    }
                }
            }
            /* ------------------------------------------------------ year booklet */
            item(key = "maintenance-history-title") { SectionRow("سوابق سال $selectedYear") }
            item(key = "maintenance-history") {
                MonthBookBrowser(
                    kind = RecordKind.MAINTENANCE,
                    year = selectedYear,
                    onYearChange = { selectedYear = it },
                    months = repository::maintenanceMonths,
                    totalLabel = tr("هزینهٔ تعمیرات", "Maintenance cost"),
                    tagPrefix = "maintenance",
                ) { prefix ->
                    val monthRecords by remember(prefix) { repository.maintenances(prefix) }.collectAsState(initial = null)
                    val list = monthRecords
                    when {
                        list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        list.isEmpty() -> MonthEmpty(tr("در این ماه تعمیری ثبت نشده است.", "No maintenance this month."))
                        else -> list.forEach { item ->
                            RecordListRow(
                                kind = RecordKind.MAINTENANCE,
                                title = maintenanceTitle(item),
                                subtitle = listOf(RecordDetails.weekdayDate(item.date), if (item.km > 0) "کیلومتر ${money(item.km)}" else "")
                                    .filter { it.isNotBlank() }.joinToString(" · "),
                                amountText = amount(item.cost),
                                onClick = { details = RecordKey(RecordKind.MAINTENANCE, item.id) },
                                modifier = Modifier.testTag("maintenance-row-${item.id}"),
                            )
                        }
                    }
                }
            }
        }
        RoundFab(tr("ثبت تعمیر", "Add repair"), Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("maintenance-add")) { showForm = true }
    }

    details?.let { key ->
        val goneText = tr("این رکورد دیگر وجود ندارد", "This record no longer exists")
        RecordDetailsPage(
            repository = repository,
            key = key,
            onDismiss = { details = null },
            onEdit = {
                scope.launch {
                    val row = repository.maintenanceById(key.id)
                    if (row == null) toast.show(goneText)
                    else { details = null; editing = row }
                }
            },
        )
    }

    if (editingVehicleKm) {
        AlertDialog(
            onDismissRequest = { editingVehicleKm = false },
            title = { Text("کیلومتر فعلی خودرو") },
            text = {
                Column {
                    Spacer(Modifier.height(8.dp))
                    NumberField("کیلومتر فعلی", vehicleKmText, { vehicleKmText = it }, suffix = "کیلومتر")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = vehicleKmText.asDouble()
                    scope.launch {
                        repository.updateSettings { it.copy(vehicleCurrentKm = v) }
                        toast.show("کیلومتر فعلی ذخیره شد")
                        editingVehicleKm = false
                    }
                }) { Text("ذخیره") }
            },
            dismissButton = {
                TextButton(onClick = { editingVehicleKm = false }) { Text("انصراف") }
            },
        )
    }
}

private fun isConfigured(settings: AppSettings, type: MaintenanceType, due: Analytics.ServiceDue): Boolean =
    settings.nextKmFor(type.wire) > 0 || settings.currentKmFor(type.wire) > 0 || (due.lastKm ?: 0.0) > 0

private fun maintenanceTitle(item: MaintenanceEntity): String = MaintenanceType.fromWire(item.type).label.let {
    if (item.typeText.isNotBlank() && item.type == MaintenanceType.OTHER.wire) item.typeText else it
}

@Composable
private fun MaintenanceStat(label: String, value: String, modifier: Modifier) {
    PaperCard(modifier, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun RecentRepairRow(item: MaintenanceEntity, hasReceipt: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val date = Jalali.parse(item.date)
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp).testTag("maintenance-recent-${item.id}"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ShapeIcon(Icons.Outlined.Build, tone = Tone.WARNING, shape = ExpressiveShapes.Cookie6, size = 40.dp)
        Column(Modifier.weight(1f)) {
            Text(maintenanceTitle(item), style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(listOf(date?.let { "${money(it.day)} ${Jalali.monthName(it.month)}" } ?: item.date, if (item.km > 0) "${money(item.km)} کم" else "")
                    .filter { it.isNotBlank() }.joinToString("  |  "), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1)
                if (hasReceipt) {
                    Text("  |  ", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    Icon(Icons.Outlined.AttachFile, null, Modifier.size(14.dp), tint = scheme.onSurfaceVariant)
                    Text("رسید", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                        modifier = Modifier.testTag("maintenance-receipt-${item.id}"))
                }
            }
        }
        NegativeAmount(item.cost)
    }
}

@Composable
private fun MaintenanceForm(
    repository: AppRepository,
    settings: AppSettings,
    rates: com.khodroyar.app.core.rates.Rates,
    records: List<MaintenanceEntity>,
    existing: MaintenanceEntity? = null,
    initialDate: String? = null,
    initialType: MaintenanceType? = null,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    var date by remember { mutableStateOf(existing?.date ?: initialDate ?: Jalali.todayString()) }
    // New records start on oil change (the old default); fromWire(null) would fall
    // through to OTHER, which is only right for an existing record of unknown type.
    var type by remember {
        mutableStateOf(existing?.let { MaintenanceType.fromWire(it.type) } ?: initialType ?: MaintenanceType.OIL_CHANGE)
    }
    var typeText by remember { mutableStateOf(existing?.typeText ?: "") }
    var costText by remember { mutableStateOf(if (existing != null && existing.cost > 0) existing.cost.trimNumber().digitsOnly() else "") }
    // A record only drives the live "remaining km" of its item when it is the newest
    // record of that type. Saving an older one (an edit to last year's oil change, or a
    // back-dated entry) must leave today's tracking alone.
    val isTracked = type in MaintenanceType.TRACKED
    val newerSameType = records.any { it.type == type.wire && it.id != existing?.id && it.date > date }
    val affectsTracking = isTracked && (existing == null || existing.type == type.wire) && !newerSameType

    // Keyed on the chosen type, and read from THAT type's own settings: the fields used
    // to be filled from the oil values whatever type was picked, and saving wrote them
    // into the picked item's tracking.
    var currentKmText by remember(type) { mutableStateOf(
        when {
            existing != null && existing.type == type.wire && existing.km > 0 ->
                existing.km.trimNumber().digitsOnly()
            existing != null && existing.type == type.wire ->
                settings.currentKmFor(type.wire).takeIf { it > 0 }?.trimNumber()?.digitsOnly() ?: ""
            existing != null -> ""
            // New replacement: the car's odometer now.
            settings.vehicleCurrentKm > 0 -> settings.vehicleCurrentKm.trimNumber().digitsOnly()
            else -> settings.currentKmFor(type.wire).takeIf { it > 0 }?.trimNumber()?.digitsOnly() ?: ""
        }
    ) }
    // Blank for a new replacement (the old target would make it overdue at once); on
    // save it becomes current + the item's interval.
    var nextKmText by remember(type) { mutableStateOf(
        if (existing != null && existing.type == type.wire)
            settings.nextKmFor(type.wire).takeIf { it > 0 }?.trimNumber()?.digitsOnly() ?: ""
        else ""
    ) }
    var description by remember { mutableStateOf(existing?.description ?: "") }
    var replacementParts by remember { mutableStateOf(existing?.replacementParts ?: "") }
    var notes by remember { mutableStateOf(existing?.notes ?: "") }
    var attachmentPath by remember { mutableStateOf(existing?.attachmentPath ?: "") }
    val context = LocalContext.current
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val dir = java.io.File(context.filesDir, "attachments").apply { mkdirs() }
            val out = java.io.File(dir, "mnt_${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
            attachmentPath = out.absolutePath
            toast.show("پیوست ذخیره شد")
        } catch (_: Exception) {
            toast.show("ذخیره پیوست انجام نشد")
        }
    }
    var carType by remember { mutableStateOf(existing?.let { CarType.fromWire(it.carType) } ?: rates.defaultCarType) }

    fun save() {
        scope.launch {
            // Only a record that is the newest of its type touches tracking;
            // any other keeps its own km (or 0) and the live state is left alone.
            val current = if (affectsTracking) currentKmText.asDouble() else (existing?.km ?: 0.0)
            if (affectsTracking) {
                val resolvedNext = nextKmText.asDouble().takeIf { it > 0 }
                    ?: if (current > 0) current + Analytics.intervalFor(type.wire, rates) else 0.0
                repository.updateSettings { it.withTrackedKm(type.wire, current, resolvedNext) }
            }
            if (existing != null) {
                repository.updateMaintenance(
                    existing.copy(
                        date = date,
                        type = type.wire,
                        typeText = typeText.ifBlank { type.label },
                        cost = costText.asDouble(),
                        km = current,
                        carType = carType.wire,
                        description = description.trim(),
                        attachmentPath = attachmentPath,
                        replacementParts = replacementParts.trim(),
                        notes = notes.trim(),
                    )
                )
                toast.show("سابقه تعمیر ویرایش شد")
            } else {
                repository.addMaintenance(date, type.wire, typeText.ifBlank { type.label }, costText.asDouble(), current, carType.wire, description.trim(), attachmentPath, replacementParts.trim(), notes.trim())
                toast.show("سابقه تعمیر ثبت شد")
            }
            onClose()
        }
    }

    // 6.6.0 (round 11 boards 1–2): car segment on top, 3×3 type tiles, the km card with interval chips,
    // date chips, a big cost field with quick add, framed detail tiles, attachment tiles and a summary bar.
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).clearFocusOnTap().padding(horizontal = AppDimens.screenPadding)
            .padding(top = AppDimens.gutter, bottom = AppDimens.gutter).testTag("maintenance-form"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            R11CarSegment(carType, { carType = it }, tagPrefix = "maintenance-car")
            R11SectionLabel("نوع تعمیر", hint = "یکی را انتخاب کنید")
            MaintenanceType.entries.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { t ->
                        val (icon, tone) = maintenanceVisual(t)
                        R11ChoiceTile(t.label, icon, tone, t == type, Modifier.weight(1f).fillMaxHeight().testTag("maintenance-type-${t.wire}")) { type = t }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (type == MaintenanceType.OTHER) R11TextTile("عنوان تعمیر", typeText, { typeText = it })
            if (affectsTracking) {
                R11Card(Modifier.testTag("maintenance-km-card")) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ShapeIcon(Icons.Outlined.Speed, tone = Tone.WARNING, shape = ExpressiveShapes.Cookie9, size = 38.dp)
                        Column(Modifier.weight(1f)) {
                            Text("کیلومتر ${type.label}", style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                            Text("برای یادآور تعویض بعدی", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (type == MaintenanceType.OIL_CHANGE && settings.remindOilChange) TonePill("یادآور روشن", tone = Tone.WARNING, icon = Icons.Outlined.NotificationsActive)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        R11BigField("کیلومتر فعلی", currentKmText, { currentKmText = it.digitsOnly() }, Modifier.weight(1f), suffix = "کم", maxDigits = 9)
                        R11BigField("تعویض بعدی (موعد)", nextKmText, { nextKmText = it.digitsOnly() }, Modifier.weight(1f), suffix = "کم", maxDigits = 9)
                    }
                    val configured = Analytics.intervalFor(type.wire, rates)
                    val steps = (listOf(5000, 7500, 10000) + listOfNotNull(configured.takeIf { it > 0 })).distinct().sorted()
                    val cur = currentKmText.asDouble()
                    Spacer(Modifier.height(8.dp))
                    R11ChipRow("فاصله:") {
                        steps.forEach { step ->
                            val on = cur > 0 && nextKmText.asDouble() == cur + step
                            R11Chip(kmStepLabel(step), on, Modifier.testTag("maintenance-step-$step")) {
                                if (cur > 0) nextKmText = (cur + step).trimNumber().digitsOnly()
                            }
                        }
                    }
                }
            }
            R11SectionLabel("تاریخ", icon = Icons.Outlined.Event)
            R11DateChips(date, { date = it }, tagPrefix = "maintenance-date")
            R11SectionLabel("هزینه و جزئیات", icon = Icons.Outlined.Payments)
            R11BigField("هزینه", costText, { costText = it }, Modifier.testTag("maintenance-cost"))
            R11ChipRow {
                listOf(100_000L to "۱۰۰ هزار بیشتر", 500_000L to "۵۰۰ هزار بیشتر", 1_000_000L to "۱ میلیون بیشتر").forEach { (delta, label) ->
                    R11Chip(label, false) { costText = (costText.asDouble().toLong() + delta).toString() }
                }
            }
            R11TextTile("قطعات تعویض‌شده", replacementParts, { replacementParts = it }, singleLine = false)
            R11TextTile("توضیحات", description, { description = it }, singleLine = false)
            R11TextTile("یادداشت", notes, { notes = it }, placeholder = "اختیاری", singleLine = false)
            R11SectionLabel("پیوست", icon = Icons.Outlined.AttachFile)
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                R11Card(Modifier.weight(1f).fillMaxHeight().clickable { pickImage.launch("image/*") }.testTag("maintenance-attach"),
                    contentPadding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ShapeIcon(Icons.Outlined.AddPhotoAlternate, tone = Tone.PRIMARY, shape = ExpressiveShapes.Cookie9, size = 36.dp)
                        Column(Modifier.weight(1f)) {
                            Text(if (attachmentPath.isBlank()) "عکس رسید" else "تعویض پیوست", style = MaterialTheme.typography.bodyMedium,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
                            Text("انتخاب از گالری", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
                if (attachmentPath.isNotBlank()) {
                    val file = java.io.File(attachmentPath)
                    R11Card(Modifier.weight(1f).fillMaxHeight().testTag("maintenance-attachment-file"), contentPadding = PaddingValues(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ShapeIcon(Icons.Outlined.Image, tone = Tone.NEUTRAL, shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp), size = 36.dp)
                            Column(Modifier.weight(1f)) {
                                Text(file.name, style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${money((file.length() / 1024).coerceAtLeast(1))} کیلوبایت", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            IconButton(onClick = { attachmentPath = "" }, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.Close, "حذف پیوست") }
                        }
                    }
                } else Spacer(Modifier.weight(1f))
            }
            existing?.let { RecordAttachmentsPanel(repository, "maintenance", it.id) }
        }
        R11BottomBar(
            caption = listOf(type.label.takeIf { type != MaintenanceType.OTHER } ?: typeText.ifBlank { type.label }, carType.label).joinToString("  |  "),
            amountText = costText.asDouble().takeIf { it > 0 }?.let { money(it) },
            onCancel = onClose, onSave = { save() }, saveTag = "maintenance-save", cancelTag = "maintenance-cancel",
        )
    }
}

private fun kmStepLabel(step: Int): String = when {
    step % 1000 == 0 -> "${money(step / 1000)} هزار"
    else -> "${money(step / 1000.0)} هزار"
}

/** Icon and tone per maintenance type (board 1 tiles). */
internal fun maintenanceVisual(t: MaintenanceType): Pair<androidx.compose.ui.graphics.vector.ImageVector, Tone> = when (t) {
    MaintenanceType.OIL_CHANGE -> Icons.Outlined.OilBarrel to Tone.WARNING
    MaintenanceType.TIMING_BELT -> Icons.Outlined.Settings to Tone.PRIMARY
    MaintenanceType.SPARK_PLUG -> Icons.Outlined.Bolt to Tone.WARNING
    MaintenanceType.BRAKE_PAD -> Icons.Outlined.DiscFull to Tone.ERROR
    MaintenanceType.FUEL_FILTER -> Icons.Outlined.FilterAlt to Tone.POSITIVE
    MaintenanceType.REPAIR -> Icons.Outlined.Build to Tone.PRIMARY
    MaintenanceType.TIRE -> Icons.Outlined.TireRepair to Tone.POSITIVE
    MaintenanceType.WASH -> Icons.Outlined.LocalCarWash to Tone.SECONDARY
    MaintenanceType.OTHER -> Icons.Outlined.MoreHoriz to Tone.PRIMARY
}


@Composable
private fun TrackedServiceKmEditor(
    type: MaintenanceType,
    intervalKm: Int,
    settings: AppSettings,
    due: Analytics.ServiceDue?,
    onClose: () -> Unit,
    onSave: (current: Double, next: Double) -> Unit,
) {
    var currentText by remember {
        mutableStateOf(
            settings.currentKmFor(type.wire).takeIf { it > 0 }?.trimNumber()?.digitsOnly() ?: ""
        )
    }
    var nextText by remember {
        mutableStateOf(
            settings.nextKmFor(type.wire).takeIf { it > 0 }?.trimNumber()?.digitsOnly() ?: ""
        )
    }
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
            Text(type.label, style = MaterialTheme.typography.headlineSmall)
            FormSection("کیلومتر", Icons.Outlined.Speed) {
                NumberField("کیلومتر تعویض (آخرین)", currentText, { currentText = it }, suffix = "کیلومتر")
                Spacer(Modifier.height(AppDimens.gap))
                NumberField("کیلومتر تعویض بعدی", nextText, { nextText = it }, suffix = "کیلومتر")
                Spacer(Modifier.height(AppDimens.gap))
                if (intervalKm > 0) {
                    OutlinedButton(
                        onClick = {
                            val cur = currentText.asDouble()
                            if (cur > 0) nextText = (cur + intervalKm).trimNumber().digitsOnly()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("محاسبه بعدی از بازه (${money(intervalKm.toDouble())} کیلومتر)")
                    }
                }
            }
            if (due != null) {
                FormSection("وضعیت فعلی", Icons.Outlined.Info) {
                    InfoRow("رانده‌شده از سرویس‌ها", "${money(due.drivenKm)} کیلومتر")
                    InfoRow("کیلومتر مؤثر", "${money(due.currentKm)} کیلومتر")
                    InfoRow(
                        "باقی‌مانده",
                        due.remainingKm?.let { "${money(it)} کیلومتر" } ?: "—",
                        valueColor = if (due.isOverdue) MaterialTheme.colorScheme.error else null,
                    )
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shadowElevation = 8.dp) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = AppDimens.screenPadding, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onClose,
                    modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight),
                    shape = FieldShape,
                ) { Text(tr("انصراف", "Cancel")) }
                Button(
                    onClick = {
                        var cur = currentText.asDouble()
                        var next = nextText.asDouble()
                        if (next <= 0 && cur > 0 && intervalKm > 0) next = cur + intervalKm
                        onSave(cur, next)
                    },
                    modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight),
                    shape = FieldShape,
                ) { Text(tr("ذخیره", "Save")) }
            }
        }
    }
}

