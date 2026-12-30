package com.khodroyar.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.khodroyar.app.core.records.PersonnelLinks
import com.khodroyar.app.core.analytics.Analytics
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.holidays.WorkCalendar
import com.khodroyar.app.core.rates.CarType
import com.khodroyar.app.core.rates.IncomeCalculator
import com.khodroyar.app.core.rates.RatesByYear
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.rates.ServiceTypeDetector
import com.khodroyar.app.data.attachments.Attachments
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.prefs.ServicePreset
import com.khodroyar.app.data.prefs.ServicePresets
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.notifications.AutoServiceScheduler
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.heroBrush
import kotlinx.coroutines.launch

/**
 * Service registration — now a real full-screen form, not a modal sheet.
 *
 * The sheet was the source of the three complaints about this screen: a bottom sheet
 * re-measures when the IME appears (the page "moved"), its own scroll container fought
 * the keyboard so focused fields ended up underneath it, and a 95%-height sheet with
 * inline rows felt cramped. This screen instead:
 *
 *  * fills the window and scrolls normally, so Compose's automatic
 *    bring-into-view scrolls a focused field above the keyboard;
 *  * is inset with `imePadding()` by the shell, once, so nothing double-shifts;
 *  * groups fields into titled cards in the order the job is actually done;
 *  * keeps the running total pinned to the bottom, above the keyboard;
 *  * picks the service type and the vehicle with inline cards / a segmented control —
 *    no dialog, no dropdown, nothing that can cover a field.
 *
 * The business logic is untouched: the same [IncomeCalculator] breakdown drives the
 * live total and the saved amount, and the same repository calls persist it.
 */
@Composable
fun ServiceFormScreen(
    repository: AppRepository,
    initialDate: String,
    editing: ServiceEntity? = null,
    onDone: (() -> Unit)? = null,
    /** 1a header ✕: closes the form without saving (tab: back to home; overlay: back to where it came from). */
    onClose: (() -> Unit)? = null,
    /** Round 5: what the wizard already holds when «همه در یک صفحه» is tapped (never an edit by itself). */
    seed: ServiceEntity? = null,
    seedType: ServiceType? = null,
) {
    // In tab mode (onDone == null) a successful save clears the form for the next
    // entry; as an overlay it closes instead.
    var resetToken by remember { mutableStateOf(0) }
    key(resetToken, editing?.id) {
        ServiceFormBody(
            repository = repository,
            initialDate = initialDate,
            editing = editing,
            standalone = onDone == null,
            onFinished = { if (onDone != null) onDone() else resetToken++ },
            onClose = onClose,
            seed = seed,
            seedType = seedType,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServiceFormBody(
    repository: AppRepository,
    initialDate: String,
    editing: ServiceEntity?,
    standalone: Boolean,
    onFinished: () -> Unit,
    onClose: (() -> Unit)? = null,
    seed: ServiceEntity? = null,
    seedType: ServiceType? = null,
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val toast = LocalToast.current
    val ratesByYear by repository.ratesByYear.collectAsState(initial = RatesByYear.empty())
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)
    val allServices by repository.services().collectAsState(initial = emptyList())
    val lastService = remember(allServices, editing) {
        if (editing != null) null else allServices.firstOrNull()
    }

    val src = seed ?: editing
    var date by remember { mutableStateOf(src?.date ?: initialDate.ifBlank { Jalali.todayString() }) }
    val availableServiceTypes = remember(settings.isRental) {
        if (settings.isRental) ServiceType.entries.toList()
        else ServiceType.entries.filter { it !in ServiceType.RENTAL_TYPES }
    }
    // null = the type is detected from start time + request number; a value is the
    // user's manual choice. An existing record only counts as manual when detection
    // would not reproduce its type (mission, holiday, rental…), so editing never
    // silently rewrites it.
    var manualType by remember { mutableStateOf<ServiceType?>(if (seed != null) seedType else null) }
    // The user's own holidays arrive from the database a moment after the form opens. An
    // existing record is only classified (auto vs. manual) once they are here, so a saved
    // type is never flipped to "holiday" just because the list had not loaded yet.
    var manualHolidayDates by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(Unit) {
        repository.manualHolidays.collect { list -> manualHolidayDates = list.map { it.date }.toSet() }
    }
    var manualResolved by remember { mutableStateOf(editing == null || seed != null) }
    LaunchedEffect(manualHolidayDates != null) {
        val e = editing
        if (!manualResolved && e != null && manualHolidayDates != null) {
            manualType = ServiceTypeDetector.manualOverride(
                ServiceType.fromWire(e.type), e.startTime, e.requestNumber,
                WorkCalendar.isNonWorkingDay(e.date, manualHolidayDates.orEmpty()),
            )
            manualResolved = true
        }
    }
    // Keep a manual choice valid when rental is toggled off
    LaunchedEffect(availableServiceTypes) {
        if (manualType != null && manualType !in availableServiceTypes) manualType = null
    }
    var carType by remember { mutableStateOf(CarType.fromWire(src?.carType)) }
    var km by remember { mutableStateOf(src?.km?.takeIf { seed == null || it != 0.0 }?.trimNumber() ?: "") }
    var hours by remember { mutableStateOf(src?.hours?.takeIf { seed == null || it != 0.0 }?.trimNumber() ?: "") }
    var startTime by remember { mutableStateOf(src?.startTime ?: "") }
    var endTime by remember { mutableStateOf(src?.endTime ?: "") }
    var origin by remember { mutableStateOf(src?.origin ?: "") }
    var destination by remember { mutableStateOf(src?.destination ?: "") }
    var passengers by remember { mutableStateOf(src?.passengers ?: "") }
    var personnelIds by remember { mutableStateOf(src?.personnelIds ?: "") }
    // A1: «توضیحات»; a wizard draft (seed) carries what was typed there.
    var description by remember { mutableStateOf(src?.description ?: "") }
    val people by repository.personnel().collectAsState(initial = emptyList())
    fun idsFor(text: String) = PersonnelLinks.idsForText(text, people.associate { it.id to it.name })
    var requestNumber by remember { mutableStateOf(src?.requestNumber?.requestNumberChars() ?: "") }
    // A holiday date (Thursday, Friday, official or manual) makes it a holiday service.
    val isHolidayDate = remember(date, manualHolidayDates) {
        WorkCalendar.isNonWorkingDay(date, manualHolidayDates.orEmpty())
    }
    val detectedType = remember(startTime, requestNumber, isHolidayDate) {
        ServiceTypeDetector.detect(startTime, requestNumber, isHolidayDate)
    }
    // Without a start time (on a working day) there is nothing to detect from; NIGHT is
    // the old default. While an existing record is still being classified it keeps its type.
    val type: ServiceType = manualType
        ?: if (!manualResolved) ServiceType.fromWire(editing?.type) else (detectedType ?: ServiceType.NIGHT)
    // A fixed service never has a request number.
    val effectiveRequest = requestNumber.trim()
    var tollCount by remember { mutableStateOf(src?.tollCount?.takeIf { it > 0 }?.toString() ?: "") }
    var missionFood by remember { mutableStateOf(src?.missionFood?.takeIf { seed == null || it != 0.0 }?.trimNumber() ?: "") }
    var missionToll by remember { mutableStateOf(src?.missionToll?.takeIf { seed == null || it != 0.0 }?.trimNumber() ?: "") }
    var missionFine by remember { mutableStateOf(src?.missionFine?.takeIf { seed == null || it != 0.0 }?.trimNumber() ?: "") }
    var confirmDelete by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    // Photo attachment. Picked images are copied into app storage straight away, so
    // every file picked during this visit is tracked: whatever is not the final choice
    // (replaced, removed, or the form abandoned) is deleted instead of piling up.
    val context = LocalContext.current
    var attachmentPath by remember { mutableStateOf(src?.attachmentPath ?: "") }
    // A photo handed over from the wizard belongs to this visit: dropped again if the form is abandoned.
    val sessionFiles = remember { mutableListOf<String>().apply { if (!seed?.attachmentPath.isNullOrBlank() && seed!!.attachmentPath != editing?.attachmentPath) add(seed.attachmentPath) } }
    val savedFlag = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) {
        onDispose { if (!savedFlag[0]) sessionFiles.forEach { Attachments.delete(context, it) } }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val path = Attachments.importImage(context, uri)
            if (path == null) toast.show("ذخیره عکس انجام نشد") else {
                sessionFiles.add(path)
                attachmentPath = path
            }
        }
    }

    // Default vehicle follows settings until the user picks another one.
    val year = com.khodroyar.app.core.text.PersianInput.date(date)?.take(4)?.toInt() ?: Jalali.currentYear()
    val rates = remember(ratesByYear, year) { ratesByYear.forYear(year) }
    LaunchedEffect(rates.defaultCarType) {
        if (editing == null && seed == null) carType = rates.defaultCarType
    }

    // Hours are intentionally manual for every service. Start/end are kept only
    // for time-bonus calculation; they never overwrite the user's Hours field.
    val suggestOrigin by repository.suggestions("origin").collectAsState(initial = emptyList())
    val suggestDestination by repository.suggestions("destination").collectAsState(initial = emptyList())
    val suggestPassengers by repository.suggestions("passengers").collectAsState(initial = emptyList())
    val suggestKm by repository.suggestions("km").collectAsState(initial = emptyList())
    val suggestHours by repository.suggestions("hours").collectAsState(initial = emptyList())
    val suggestToll by repository.suggestions("tollCount").collectAsState(initial = emptyList())

    val breakdown = remember(type, km, hours, startTime, endTime, tollCount, missionFood, missionToll, missionFine, rates) {
        IncomeCalculator.breakdown(
            serviceType = type,
            km = km.asDouble(),
            hours = hours.asDouble(),
            tollCount = tollCount.asInt(),
            missionFood = missionFood.asDouble(),
            missionToll = missionToll.asDouble(),
            missionFine = missionFine.asDouble(),
            startTime = startTime.ifBlank { null },
            endTime = endTime.ifBlank { null },
            rates = rates,
        )
    }

    fun save() {
        val canonicalDate = com.khodroyar.app.core.text.PersianInput.date(date)
        if (canonicalDate == null) { toast.show("تاریخ سرویس معتبر نیست"); return }
        if (saving) return
        saving = true
        scope.launch {
            try {
                if (editing == null) {
                    repository.addService(
                        date = canonicalDate, type = type, carType = carType.wire,
                        km = km.asDouble(), hours = hours.asDouble(), workHours = hours.asDouble(),
                        startTime = startTime, endTime = endTime,
                        origin = origin.trim(), destination = destination.trim(),
                        passengers = passengers.trim(), requestNumber = effectiveRequest,
                        tollCount = tollCount.asInt(),
                        missionFood = missionFood.asDouble(),
                        missionToll = missionToll.asDouble(),
                        missionFine = missionFine.asDouble(),
                        attachmentPath = attachmentPath, personnelIds = personnelIds, description = description,
                    )
                    toast.show("سرویس ثبت شد، ${money(breakdown.finalAmount)} تومان")
                } else {
                    repository.updateService(
                        editing.copy(
                            date = canonicalDate, type = type.wire, carType = carType.wire,
                            km = km.asDouble(), hours = hours.asDouble(), workHours = hours.asDouble(),
                            startTime = startTime, endTime = endTime,
                            origin = origin.trim(), destination = destination.trim(),
                            passengers = passengers.trim(), requestNumber = effectiveRequest,
                            tollCount = tollCount.asInt(),
                            missionFood = missionFood.asDouble(),
                            missionToll = missionToll.asDouble(),
                            missionFine = missionFine.asDouble(),
                            attachmentPath = attachmentPath, personnelIds = personnelIds, description = description.trim(),
                        )
                    )
                    toast.show("سرویس ویرایش شد، ${money(breakdown.finalAmount)} تومان")
                }
                // Saved: drop every picked file that did not become the final photo, and
                // the previous photo if it was replaced or removed.
                savedFlag[0] = true
                sessionFiles.filter { it != attachmentPath }.forEach { Attachments.delete(context, it) }
                if (editing != null && editing.attachmentPath != attachmentPath) {
                    Attachments.delete(context, editing.attachmentPath)
                }
                focus.clearFocus(force = true); keyboard?.hide(); onFinished()
            } catch (e: Exception) {
                toast.show("ثبت سرویس انجام نشد")
            } finally {
                saving = false
            }
        }
    }

    /* ------------------------------------------------------------------------------
     * 6.0.0 layout «1a» (approved): one-tap fills (last service, daily auto, presets),
     * visible type chips with auto-detection, compact two-column fields, route with swap,
     * an unlimited request number without helper text, and a sticky live estimate whose
     * formula expands into the full breakdown. Logic and saving are unchanged.
     * ------------------------------------------------------------------------------ */
    var toolsOpen by remember { mutableStateOf(false) }
    var breakdownOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val presets = remember(settings.servicePresetsJson) { ServicePresets.parse(settings.servicePresetsJson) }
    val yesterday = remember { Jalali.addDays(Jalali.todayString(), -1) }

    fun applyPreset(preset: ServicePreset) {
        origin = preset.origin
        destination = preset.destination
        passengers = preset.passengers
        personnelIds = idsFor(preset.passengers)
        km = if (preset.km > 0) preset.km.trimNumber() else km
        hours = if (preset.hours > 0) preset.hours.trimNumber() else hours
        startTime = preset.startTime.ifBlank { startTime }
        endTime = preset.endTime.ifBlank { endTime }
        if (preset.tollCount > 0) tollCount = preset.tollCount.toString()
        if (preset.type.isNotBlank()) {
            manualType = ServiceTypeDetector.manualOverride(
                ServiceType.fromWire(preset.type),
                preset.startTime.ifBlank { startTime }, requestNumber, isHolidayDate,
            )
        }
        if (preset.carType.isNotBlank()) carType = CarType.fromWire(preset.carType)
        toast.show("پریست «${preset.name}» اعمال شد")
    }

    fun applyAutoPreset() {
        origin = settings.autoServiceOrigin
        destination = settings.autoServiceDestination
        if (settings.autoServicePassengers.isNotBlank()) { passengers = settings.autoServicePassengers; personnelIds = idsFor(passengers) }
        km = if (settings.autoServiceKm > 0) settings.autoServiceKm.trimNumber() else km
        hours = if (settings.autoServiceHours > 0) settings.autoServiceHours.trimNumber() else hours
        startTime = settings.autoServiceStartTime
        endTime = settings.autoServiceEndTime
        tollCount = if (settings.autoServiceTollCount > 0) settings.autoServiceTollCount.toString() else tollCount
        if (settings.autoServiceType.isNotBlank()) {
            manualType = ServiceTypeDetector.manualOverride(
                ServiceType.fromWire(settings.autoServiceType),
                settings.autoServiceStartTime.ifBlank { startTime }, requestNumber, isHolidayDate,
            )
        }
        if (settings.autoServiceCarType.isNotBlank()) carType = CarType.fromWire(settings.autoServiceCarType)
        toast.show("فرم از ثبت خودکار پر شد")
    }

    /** «مثل دیروز»: copies the last saved service except its date and request number. */
    fun applyLast(last: ServiceEntity) {
        origin = last.origin
        destination = last.destination
        passengers = last.passengers
        personnelIds = last.personnelIds
        if (last.km > 0) km = last.km.trimNumber()
        if (last.hours > 0) hours = last.hours.trimNumber()
        startTime = last.startTime
        endTime = last.endTime
        tollCount = last.tollCount.takeIf { it > 0 }?.toString() ?: ""
        carType = CarType.fromWire(last.carType)
        manualType = ServiceTypeDetector.manualOverride(ServiceType.fromWire(last.type), last.startTime, requestNumber, isHolidayDate)
        toast.show("فرم از آخرین سرویس پر شد")
    }

    fun clearForm() {
        manualType = null; km = ""; hours = ""; startTime = ""; endTime = ""
        origin = ""; destination = ""; passengers = ""; personnelIds = ""; requestNumber = ""; tollCount = ""; description = ""
        missionFood = ""; missionToll = ""; missionFine = ""; attachmentPath = ""
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()).testTag("service-form-list")
                .clearFocusOnTap()
                .padding(horizontal = AppDimens.screenPadding)
                .padding(top = 8.dp, bottom = AppDimens.gutter),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            /* ------------------------------------------------------------ header */
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onClose != null) FilledTonalIconButton(onClick = onClose, modifier = Modifier.testTag("service-close"),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface)) {
                    Icon(Icons.Outlined.Close, tr("بستن فرم", "Close form"))
                }
                Column(Modifier.weight(1f)) {
                    Text(if (editing != null) tr("ویرایش سرویس", "Edit service") else tr("سرویس جدید", "New service"),
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp, lineHeight = 30.sp))
                    Text(if (editing != null) savedLabel(editing.timestamp) ?: "$date  |  ${type.label}" else "$date  |  ${type.label}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("service-menu")) {
                        Icon(Icons.Outlined.MoreVert, tr("گزینه‌های بیشتر", "More options"))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("ابزارهای ثبت") }, leadingIcon = { Icon(Icons.Outlined.Bolt, null) },
                            onClick = { menuOpen = false; toolsOpen = true })
                        DropdownMenuItem(text = { Text("پاک کردن فرم") }, leadingIcon = { Icon(Icons.Outlined.ClearAll, null) },
                            onClick = { menuOpen = false; clearForm() })
                        if (editing != null) DropdownMenuItem(
                            text = { Text(tr("حذف این سرویس", "Delete this service"), color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menuOpen = false; confirmDelete = true })
                    }
                }
            }

            /* ------------------------------------------------ one-tap fill chips */
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("service-quick-fill"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lastService?.let { last ->
                    AssistChip(onClick = { applyLast(last) }, modifier = Modifier.testTag("fill-last"),
                        label = { Text(if (last.date == yesterday) "مثل دیروز" else "مثل آخرین سرویس", fontWeight = FontWeight.SemiBold) },
                        leadingIcon = { Icon(Icons.Outlined.History, null, Modifier.size(18.dp)) },
                        shape = RoundedCornerShape(12.dp), border = null,
                        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                            labelColor = MaterialTheme.colorScheme.onPrimaryContainer, leadingIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer))
                }
                if (settings.autoServicePresetSaved) AssistChip(onClick = { applyAutoPreset() }, modifier = Modifier.testTag("fill-auto"),
                    label = { Text("ثابت روزانه") }, leadingIcon = { Icon(Icons.Outlined.BookmarkBorder, null, Modifier.size(18.dp)) },
                    shape = RoundedCornerShape(12.dp))
                presets.forEach { preset ->
                    AssistChip(onClick = { applyPreset(preset) }, label = { Text(preset.name, maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.BookmarkBorder, null, Modifier.size(18.dp)) }, shape = RoundedCornerShape(12.dp))
                }
                AssistChip(onClick = { toolsOpen = true }, modifier = Modifier.testTag("service-tools-open"),
                    label = { Text(if (presets.isEmpty()) "ساخت پریست" else "همهٔ پریست‌ها") },
                    leadingIcon = { Icon(Icons.Outlined.CollectionsBookmark, null, Modifier.size(18.dp)) }, shape = RoundedCornerShape(12.dp))
            }

            /* ------------------------------------------------------- service type */
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("نوع سرویس", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Surface(onClick = { manualType = null }, enabled = manualType != null, shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.testTag("service-type-auto")) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(14.dp))
                            Text(if (manualType == null) "تشخیص خودکار: ${type.label}" else "دستی: ${type.label}  |  بازگشت به خودکار",
                                style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
                HorizontalChipSelector(
                    options = availableServiceTypes,
                    selected = type,
                    label = { it.label },
                    // Tapping the type auto-detection already picked keeps it automatic.
                    onSelect = { picked -> manualType = if (manualType == null && picked == type) null else picked },
                    modifier = Modifier.testTag("service-type-chips"),
                )
            }

            /* ------------------------------------------- two-column tiles (board 03) */
            val today = remember { Jalali.todayString() }
            val dateYmd = Jalali.parse(date)
            val dateDisplay = dateYmd?.let {
                val dm = "${it.day} ${Jalali.monthName(it.month)}"
                when (date) { today -> "امروز، $dm"; yesterday -> "دیروز، $dm"; else -> "$dm ${it.year}" }
            } ?: date
            FieldPair(
                { JalaliDateField("تاریخ سرویس", date, { date = it }, Modifier.testTag("service-date"), look = FieldLook.TILE,
                    icon = Icons.Outlined.CalendarMonth, tileLabel = "تاریخ", display = dateDisplay,
                    supporting = dateYmd?.let { Jalali.weekdayName(it.year, it.month, it.day) }) },
                { CarTypeTile(carType) { carType = it } },
            )
            FieldPair(
                { TimeField("ساعت شروع", startTime, { startTime = it }, look = FieldLook.TILE, icon = Icons.Outlined.Schedule) },
                { TimeField("ساعت پایان", endTime, { endTime = it }, look = FieldLook.TILE, icon = Icons.Outlined.Schedule) },
            )
            val kmAverage = remember(allServices) {
                allServices.take(30).map { it.km }.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()
            }
            // 6.1.0: working hours are entered manually only — no value or suggestion is derived from start/end.
            // Suggestions are the driver's own previously typed values; decimals such as 7.5 or 8.25 are accepted.
            FieldPair(
                { SuggestField("ساعت کارکرد", hours, { hours = it }, suggestHours, numeric = true, look = FieldLook.TILE, icon = Icons.Outlined.Timer,
                    supporting = "دستی، مثلاً ۷٫۵",
                    onDeleteSuggestion = { item -> scope.launch { repository.deleteSuggestion("hours", item) } }) },
                { SuggestField("کیلومتر", km, { km = it }, suggestKm, numeric = true, look = FieldLook.TILE, icon = Icons.Outlined.Speed,
                    supporting = kmAverage?.let { "میانگین شما: ${money(it)}" },
                    onDeleteSuggestion = { item -> scope.launch { repository.deleteSuggestion("km", item) } }) },
            )
            FieldPair(
                { SuggestField("تعداد عوارضی", tollCount, { tollCount = it }, suggestToll, numeric = true, look = FieldLook.TILE, icon = Icons.Outlined.Toll,
                    onDeleteSuggestion = { item -> scope.launch { repository.deleteSuggestion("tollCount", item) } }) },
                { SuggestField("سرنشین", passengers, { passengers = it }, suggestPassengers, look = FieldLook.TILE, icon = Icons.Outlined.PersonOutline,
                    onDeleteSuggestion = { item -> scope.launch { repository.deleteSuggestion("passengers", item) } }) },
            )
            PersonnelChips(people, personnelIds, passengers, onChange = { ids, text -> personnelIds = ids; passengers = text },
                modifier = Modifier.fillMaxWidth())

            /* ------------------------------------------------- route with swap */
            FormTile(contentPadding = PaddingValues(0.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SuggestField("مبدأ", origin, { origin = it }, suggestOrigin, look = FieldLook.BARE, icon = Icons.Outlined.TripOrigin,
                            onDeleteSuggestion = { item -> scope.launch { repository.deleteSuggestion("origin", item) } })
                        HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        SuggestField("مقصد", destination, { destination = it }, suggestDestination, look = FieldLook.BARE, icon = Icons.Outlined.Place,
                            onDeleteSuggestion = { item -> scope.launch { repository.deleteSuggestion("destination", item) } })
                    }
                    FilledTonalIconButton(onClick = { val o = origin; origin = destination; destination = o },
                        modifier = Modifier.padding(end = 10.dp).testTag("route-swap"),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface)) {
                        Icon(Icons.Outlined.SwapVert, tr("جابه‌جایی مبدأ و مقصد", "Swap origin and destination"))
                    }
                }
            }

            /* ------------------------------- request number: unlimited, no helper text */
            RequestNumberField(
                label = "شماره درخواست",
                value = requestNumber,
                onValue = { requestNumber = it },
                imeAction = ImeAction.Done,
                look = FieldLook.TILE,
                icon = Icons.Outlined.ConfirmationNumber,
            )

            /* ------------------------------------------- A1: free-text «توضیحات» */
            ServiceDescriptionField(description, { description = it })

            /* --------------------------------------------- mission-only items */
            if (type == ServiceType.MISSION) {
                FormSection("اقلام مأموریت", Icons.Outlined.Work, collapsible = false) {
                    MoneyField("هزینه غذا", missionFood, { missionFood = it })
                    Spacer(Modifier.height(AppDimens.gap))
                    MoneyField("عوارضی مأموریت", missionToll, { missionToll = it })
                    Spacer(Modifier.height(AppDimens.gap))
                    MoneyField("جریمه مأموریت", missionFine, { missionFine = it }, imeAction = ImeAction.Done)
                }
            }

            /* ------------------------------------- photo attachment + recording tools */
            val toolsTile: @Composable () -> Unit = {
                FormTile(onClick = { toolsOpen = true }, modifier = Modifier.testTag("service-tools-row")) {
                    TileLabel("ابزارهای ثبت", Icons.Outlined.Bolt)
                    Text("پریست و خودکار", style = TileValueStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    Text("ثبت خودکار روزانه: " + if (settings.autoServiceEnabled) "روشن" else "خاموش",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            if (attachmentPath.isNotBlank()) {
                FormTile {
                    TileLabel("پیوست عکس", Icons.Outlined.PhotoCamera)
                    Spacer(Modifier.height(8.dp))
                    AttachmentPreviewOpenable(attachmentPath, onOpenFailed = { toast.show("نمایش عکس ممکن نشد") })
                    Spacer(Modifier.height(AppDimens.gap))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pickImage.launch("image/*") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = FieldShape) { Text("تعویض عکس", maxLines = 2) }
                        OutlinedButton(onClick = { attachmentPath = "" }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = FieldShape) { Text("حذف پیوست", color = MaterialTheme.colorScheme.error, maxLines = 2) }
                    }
                }
                toolsTile()
            } else {
                FieldPair(
                    {
                        FormTile(onClick = { pickImage.launch("image/*") }, modifier = Modifier.testTag("service-attach")) {
                            TileLabel("پیوست عکس", Icons.Outlined.PhotoCamera)
                            Text("افزودن رسید", style = TileValueStyle, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
                            Text("انتخاب از گالری", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    },
                    { toolsTile() },
                )
            }
        }

        /* Sticky live estimate (board 03): amount, formula (tap = full breakdown), clear/cancel and the big Save pill. */
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = AppDimens.screenPadding, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AnimatedVisibility(visible = breakdownOpen) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()).testTag("service-breakdown")) {
                        LiveBreakdown(breakdown)
                    }
                }
                val kmValue = km.asDouble()
                val hoursValue = hours.asDouble()
                val tolls = tollCount.asInt()
                val formula = listOfNotNull(
                    "${money(kmValue)} کم × ${amount(breakdown.kmRate)}".takeIf { kmValue > 0 },
                    "${money(hoursValue)} ساعت".takeIf { hoursValue > 0 },
                    "${money(tolls)} عوارض".takeIf { tolls > 0 },
                    "اقلام مأموریت".takeIf { type == ServiceType.MISSION && breakdown.extrasAmount != 0.0 },
                ).joinToString(" + ").ifBlank { "کیلومتر و ساعت را وارد کنید" }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .clickable(onClickLabel = if (breakdownOpen) "بستن جزئیات محاسبه" else "نمایش جزئیات محاسبه") { breakdownOpen = !breakdownOpen }
                            .padding(vertical = 2.dp).testTag("service-estimate"),
                    ) {
                        Text("برآورد درآمد این سرویس", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1)
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(amount(breakdown.finalAmount), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, lineHeight = 30.sp),
                                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Text("تومان", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 4.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(formula, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Icon(if (breakdownOpen) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronLeft, null,
                                Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    val cancelLabel = if (standalone) "پاک کردن فرم" else "انصراف"
                    OutlinedIconButton(onClick = { focus.clearFocus(force = true); keyboard?.hide(); onFinished() }, enabled = !saving,
                        modifier = Modifier.size(52.dp).testTag("service-cancel"),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Icon(if (standalone) Icons.Outlined.ClearAll else Icons.Outlined.Close, cancelLabel)
                    }
                    Button(onClick = { save() }, enabled = !saving, shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        modifier = Modifier.heightIn(min = 56.dp).testTag("service-save")) {
                        Icon(Icons.Outlined.Check, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                        Text(if (editing != null) "ذخیره تغییرات" else "ذخیره", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }
            }
        }
    }

    /* Board 05 «پریست‌ها و ثبت خودکار» sheet: named presets (≤ 8) and the daily auto-entry. */
    if (toolsOpen) {
        val saveAuto: (Boolean?) -> Unit = { enable ->
            repository.updateSettings {
                it.copy(
                    autoServicePresetSaved = true,
                    autoServiceEnabled = enable ?: it.autoServiceEnabled,
                    autoServiceOrigin = origin.trim(), autoServiceDestination = destination.trim(),
                    autoServicePassengers = passengers.trim(),
                    autoServiceKm = km.asDouble(), autoServiceHours = hours.asDouble(),
                    autoServiceStartTime = startTime, autoServiceEndTime = endTime,
                    autoServiceTollCount = tollCount.asInt(),
                    autoServiceType = type.wire, autoServiceCarType = carType.wire,
                )
            }
        }
        ModalBottomSheet(
            onDismissRequest = { toolsOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("service-tools-sheet")
                    .padding(horizontal = AppDimens.screenPadding).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text("پریست‌ها و ثبت خودکار", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("فرم‌های آماده برای ثبت با یک لمس", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FilledTonalIconButton(onClick = { toolsOpen = false }, modifier = Modifier.testTag("service-tools-close"),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)) {
                        Icon(Icons.Outlined.Close, "بستن")
                    }
                }
                Spacer(Modifier.height(4.dp))
                presets.forEach { preset ->
                    PaperCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ShapeIcon(Icons.Outlined.Bookmark, tone = Tone.PRIMARY,
                                shape = ExpressiveShapes.Cookie9, size = 38.dp)
                            Column(Modifier.weight(1f)) {
                                Text(preset.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(presetLine(preset), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(onClick = { applyPreset(preset); toolsOpen = false }, shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.heightIn(min = 40.dp).testTag("preset-apply-${preset.id}")) {
                                Text("اعمال", fontWeight = FontWeight.Bold)
                            }
                            IconButton(onClick = {
                                val next = presets.filter { it.id != preset.id }
                                repository.updateSettings { it.copy(servicePresetsJson = ServicePresets.encode(next)) }
                                toast.show("پریست «${preset.name}» حذف شد")
                            }) { Icon(Icons.Outlined.DeleteOutline, "حذف ${preset.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                if (presets.size < 8) {
                    var presetName by remember { mutableStateOf("") }
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        TextField(
                            value = presetName, onValueChange = { presetName = it },
                            modifier = Modifier.weight(1f).testTag("preset-name"), singleLine = true,
                            placeholder = { Text("نام پریست جدید…", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Outlined.Edit, null, Modifier.size(20.dp)) },
                            shape = RoundedCornerShape(50),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                            ),
                        )
                        Button(
                            onClick = {
                                val name = presetName.trim()
                                if (name.isEmpty()) { toast.show("نام پریست را وارد کنید"); return@Button }
                                val item = ServicePreset(
                                    id = java.util.UUID.randomUUID().toString(), name = name,
                                    type = type.wire, carType = carType.wire,
                                    origin = origin.trim(), destination = destination.trim(), passengers = passengers.trim(),
                                    km = km.asDouble(), hours = hours.asDouble(), startTime = startTime, endTime = endTime,
                                    tollCount = tollCount.asInt(),
                                )
                                repository.updateSettings { it.copy(servicePresetsJson = ServicePresets.encode(presets + item)) }
                                presetName = ""
                                toast.show("پریست ذخیره شد")
                            },
                            modifier = Modifier.fillMaxHeight().heightIn(min = 52.dp).testTag("preset-save"),
                            shape = RoundedCornerShape(50),
                        ) {
                            Icon(Icons.Outlined.BookmarkAdd, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
                            Text("ذخیرهٔ فرم فعلی", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
                Text("ثبت خودکار روزانه", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
                PaperCard(contentPadding = PaddingValues(0.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ShapeIcon(Icons.Outlined.EventRepeat, tone = Tone.POSITIVE, shape = ExpressiveShapes.Cookie6, size = 38.dp)
                        Column(Modifier.weight(1f)) {
                            Text("ثبت خودکار روزانه", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(if (settings.autoServiceEnabled) "هر روز کاری، سرویس زیر خودکار ثبت می‌شود  |  ${AutoServiceScheduler.runTimeLabel()}"
                                else "خاموش؛ با روشن کردن، فرم فعلی هر روز کاری ثبت می‌شود",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = settings.autoServiceEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) { saveAuto(true); toast.show("ثبت خودکار روزانه فعال شد") }
                                else { repository.updateSettings { it.copy(autoServiceEnabled = false) }; toast.show("ثبت خودکار روزانه غیرفعال شد") }
                            },
                            modifier = Modifier.testTag("auto-service-switch"),
                            thumbContent = if (settings.autoServiceEnabled) { { Icon(Icons.Outlined.Check, null, Modifier.size(SwitchDefaults.IconSize)) } } else null,
                        )
                    }
                    if (settings.autoServicePresetSaved) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            InfoRow("مسیر", listOf(settings.autoServiceOrigin, settings.autoServiceDestination)
                                .filter { it.isNotBlank() }.joinToString(" ← ").ifBlank { "—" })
                            InfoRow("کیلومتر / ساعت", "${settings.autoServiceKm.trimNumber()} / ${settings.autoServiceHours.trimNumber()}")
                            InfoRow("سرنشین", settings.autoServicePassengers.ifBlank { "—" })
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { applyAutoPreset(); toolsOpen = false }, enabled = settings.autoServicePresetSaved,
                        modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("auto-service-fill"), shape = RoundedCornerShape(50)) {
                        Icon(Icons.Outlined.Bolt, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
                        Text("پر کردن از خودکار", maxLines = 1)
                    }
                    OutlinedButton(onClick = { saveAuto(null); toast.show("برای ثبت خودکار ذخیره شد") },
                        modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("auto-service-save"), shape = RoundedCornerShape(50)) {
                        Icon(Icons.Outlined.Save, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
                        Text("ذخیرهٔ فرم برای خودکار", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    if (confirmDelete && editing != null) {
        ConfirmDialog(
            title = "حذف سرویس",
            message = "سرویس ${editing.date} با مبلغ ${money(editing.income)} تومان حذف شود؟",
            confirmLabel = "حذف",
            destructive = true,
            onConfirm = {
                scope.launch {
                    repository.deleteService(editing.id)
                    toast.show("سرویس حذف شد")
                    confirmDelete = false
                    onFinished()
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** Titled card. Every form in the app is built from these, which is what makes them match. */
@Composable
fun FormSection(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    // Registration forms are always open: an entry form that has to be unfolded first
    // was pure friction. Only *lists* of saved records collapse (see `Collapsible`).
    collapsible: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember(title) { mutableStateOf(true) }
    SurfaceCard {
        Row(Modifier.fillMaxWidth().clip(FieldShape).clickable(enabled = collapsible) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, size = 36.dp)
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
            if (collapsible) Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                if (expanded) "بستن" else "باز کردن", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!collapsible || expanded) {
            Spacer(Modifier.height(18.dp))
            content()
        }
    }
}

/** Shows exactly how the number was reached, so the amount is never a black box. */
@Composable
private fun LiveBreakdown(breakdown: IncomeCalculator.Breakdown) {
    Column {
        InfoRow("نرخ کیلومتر", "${money(breakdown.kmRate)} تومان")
        if (breakdown.kmPercent != 0.0) {
            InfoRow("افزایش کیلومتری (بر مبنای ساعت شروع)", "${breakdown.kmPercent}٪")
        }
        InfoRow("مبلغ کیلومتر", "${money(breakdown.kmAmount)} تومان")
        val h = breakdown.hourly
        if (h.normalHours > 0) {
            InfoRow("ساعت عادی", "${Analytics.formatHours(h.normalHours)} ساعت، ${money(h.normalAmount)}")
        }
        if (h.nightHours > 0) {
            InfoRow("ساعت شب (${breakdown.nightPercent}٪)", "${Analytics.formatHours(h.nightHours)} ساعت، ${money(h.nightAmount)}")
        }
        if (h.saharHours > 0) {
            InfoRow("ساعت سحر (${breakdown.saharPercent}٪)", "${Analytics.formatHours(h.saharHours)} ساعت، ${money(h.saharAmount)}")
        }
        if (breakdown.extrasAmount != 0.0) {
            InfoRow("عوارضی و اقلام مأموریت", "${money(breakdown.extrasAmount)} تومان")
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        InfoRow(
            "درآمد این سرویس",
            "${money(breakdown.finalAmount)} تومان",
            emphasis = true,
            valueColor = MaterialTheme.colorScheme.primary,
        )
    }
}

/** "12.0" -> "12" so an edited record does not gain noise in its text fields. */
fun Double.trimNumber(): String =
    if (this == Math.floor(this) && !this.isInfinite()) this.toLong().toString() else this.toString()

/** Two fields side by side (the «1a» tile grid); each half takes the same width. */
@Composable
private fun FieldPair(start: @Composable () -> Unit, end: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.weight(1f)) { start() }
        Box(Modifier.weight(1f)) { end() }
    }
}


/** Board 03 «خودرو» tile: the vehicle in big type, the alternatives underneath; tap to pick. */
@Composable
private fun CarTypeTile(selected: CarType, onSelect: (CarType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FormTile(onClick = { open = true }, modifier = Modifier.testTag("service-car-type")
            .semantics(mergeDescendants = true) { contentDescription = "خودرو: ${selected.label}" }) {
            TileLabel("خودرو", Icons.Outlined.DirectionsCar)
            Text(selected.label, style = TileValueStyle, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
            Text(CarType.entries.joinToString(" / ") { it.label }, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            CarType.entries.forEach { car ->
                DropdownMenuItem(text = { Text(car.label) }, onClick = { onSelect(car); open = false },
                    trailingIcon = if (car == selected) { { Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)) } } else null)
            }
        }
    }
}


/** «ثبت‌شده: ۱۱ آذر، ۱۷:۰۵» from the stored UTC instant, in the phone's time zone. */
private fun savedLabel(timestamp: String): String? = runCatching {
    val local = java.time.Instant.parse(timestamp).atZone(java.time.ZoneId.systemDefault())
    val j = Jalali.fromGregorian(local.year, local.monthValue, local.dayOfMonth)
    "ثبت‌شده: ${j.day} ${Jalali.monthName(j.month)}، %02d:%02d".format(java.util.Locale.US, local.hour, local.minute)
}.getOrNull()


/** Board 05 preset line: «ذوب‌آهن ← اصفهان  |  ۰۷:۰۰–۱۷:۰۰  |  ۱۶۰ کم». */
private fun presetLine(preset: ServicePreset): String = listOfNotNull(
    listOf(preset.origin, preset.destination).filter { it.isNotBlank() }.joinToString(" ← ").ifBlank { null },
    if (preset.startTime.isNotBlank() && preset.endTime.isNotBlank()) "${preset.startTime}–${preset.endTime}" else null,
    if (preset.km > 0) "${money(preset.km)} کم" else null,
    if (preset.tollCount > 0) "${money(preset.tollCount)} عوارضی" else null,
).joinToString("  |  ").ifBlank { "—" }
