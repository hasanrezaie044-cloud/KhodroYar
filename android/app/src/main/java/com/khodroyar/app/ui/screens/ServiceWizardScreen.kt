package com.khodroyar.app.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.analytics.Analytics
import com.khodroyar.app.core.holidays.WorkCalendar
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.CarType
import com.khodroyar.app.core.rates.IncomeCalculator
import com.khodroyar.app.core.rates.RatesByYear
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.rates.ServiceTypeDetector
import com.khodroyar.app.core.rates.TimeRates
import com.khodroyar.app.data.attachments.Attachments
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.prefs.ServicePreset
import com.khodroyar.app.data.prefs.ServicePresets
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.LocalDarkTheme
import kotlinx.coroutines.launch

/**
 * Service entry (round 5, approved «روش ۲ – گام‌به‌گام»): ＋, «ثبت سرویس» from a day and editing all open
 * the three-step wizard; «همه در یک صفحه» switches to the one-page form ([ServiceFormScreen]) and carries
 * what was already entered. Editing starts on step 3, where «حذف این سرویس» lives.
 */
@Composable
fun ServiceEntryScreen(
    repository: AppRepository,
    initialDate: String,
    editing: ServiceEntity? = null,
    onDone: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    /** Board 08 «ثبت مشابه»: pre-fills a NEW service from this one (never edits it). */
    template: ServiceEntity? = null,
) {
    var resetToken by remember { mutableStateOf(0) }
    var onePage by remember(editing?.id) { mutableStateOf<OnePageSeed?>(null) }
    val seed = onePage
    if (seed != null) key(resetToken) {
        // Tab mode stays on the one-page form after a save, but starts empty again.
        ServiceFormScreen(repository, initialDate, editing,
            onDone = { if (onDone != null) onDone() else { onePage = OnePageSeed(null, null); resetToken++ } },
            onClose = onClose, seed = seed.draft, seedType = seed.manualType)
    } else key(resetToken, editing?.id) {
        ServiceWizardBody(
            repository = repository,
            initialDate = initialDate,
            editing = editing,
            template = if (editing == null && resetToken == 0) template else null,
            onFinished = { if (onDone != null) onDone() else resetToken++ },
            onClose = onClose,
            onOnePage = { draft, manual -> onePage = OnePageSeed(draft, manual) },
        )
    }
}

/** What the wizard hands to the one-page form: the draft so far and the user's manual type choice. */
class OnePageSeed(val draft: ServiceEntity?, val manualType: ServiceType?)

private data class RouteOption(val origin: String, val destination: String, val km: Double, val tolls: Int, val lastLabel: String?, val count: Int)

/** Service type → icon and tone; shared by the wizard and the 6.1.0 Reports rows. */
internal val WizardTypes = listOf(
    Triple(ServiceType.MISSION, Icons.Outlined.Work, Tone.WARNING),
    Triple(ServiceType.FIXED, Icons.Outlined.Route, Tone.PRIMARY),
    Triple(ServiceType.NIGHT, Icons.Outlined.DarkMode, Tone.SECONDARY),
    Triple(ServiceType.REQUEST, Icons.Outlined.ConfirmationNumber, Tone.PRIMARY),
    Triple(ServiceType.HOLIDAY, Icons.Outlined.BeachAccess, Tone.ERROR),
    Triple(ServiceType.AVAILABLE, Icons.Outlined.HourglassTop, Tone.POSITIVE),
    Triple(ServiceType.FIXED_SALARY, Icons.Outlined.Payments, Tone.POSITIVE),
    Triple(ServiceType.LEAVE, Icons.Outlined.EventBusy, Tone.NEUTRAL),
)

private fun typeHint(type: ServiceType): String = when (type) {
    ServiceType.MISSION -> "بیرون از شهر"
    ServiceType.FIXED -> "مسیر روزانه"
    ServiceType.NIGHT -> "بعد از ساعت شب"
    ServiceType.REQUEST -> "با شماره درخواست"
    ServiceType.HOLIDAY -> "روز تعطیل"
    ServiceType.AVAILABLE -> "آماده‌باش"
    ServiceType.FIXED_SALARY -> "مبلغ ثابت روزانه"
    ServiceType.LEAVE -> "مبلغ مرخصی"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServiceWizardBody(
    repository: AppRepository,
    initialDate: String,
    editing: ServiceEntity?,
    template: ServiceEntity? = null,
    onFinished: () -> Unit,
    onClose: (() -> Unit)?,
    onOnePage: (ServiceEntity, ServiceType?) -> Unit,
) {
    // A template only seeds the fields; the record is always saved as a new row dated as chosen in step 1,
    // without the old request number, photo or delivery state.
    val src = editing ?: template
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val toast = LocalToast.current
    val context = LocalContext.current
    val ratesByYear by repository.ratesByYear.collectAsState(initial = RatesByYear.empty())
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)
    val allServices by repository.services().collectAsState(initial = emptyList())

    // Editing opens on step 3 (details, summary and «حذف این سرویس»).
    var step by rememberSaveable { mutableStateOf(if (editing != null) 3 else 1) }
    var date by remember { mutableStateOf(editing?.date ?: initialDate.ifBlank { Jalali.todayString() }) }
    val availableServiceTypes = remember(settings.isRental) {
        if (settings.isRental) ServiceType.entries.toList() else ServiceType.entries.filter { it !in ServiceType.RENTAL_TYPES }
    }
    // Same type model as the one-page form: null = detected from start time, holiday and request number.
    var manualType by remember { mutableStateOf<ServiceType?>(null) }
    var manualHolidayDates by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(Unit) { repository.manualHolidays.collect { list -> manualHolidayDates = list.map { it.date }.toSet() } }
    var manualResolved by remember { mutableStateOf(src == null) }
    LaunchedEffect(manualHolidayDates != null) {
        val e = src
        if (!manualResolved && e != null && manualHolidayDates != null) {
            manualType = ServiceTypeDetector.manualOverride(
                ServiceType.fromWire(e.type), e.startTime, e.requestNumber,
                WorkCalendar.isNonWorkingDay(e.date, manualHolidayDates.orEmpty()),
            )
            manualResolved = true
        }
    }
    LaunchedEffect(availableServiceTypes) { if (manualType != null && manualType !in availableServiceTypes) manualType = null }

    var carType by remember { mutableStateOf(CarType.fromWire(src?.carType)) }
    var km by remember { mutableStateOf(src?.km?.trimNumber() ?: "") }
    var hours by remember { mutableStateOf(src?.hours?.trimNumber() ?: "") }
    var startTime by remember { mutableStateOf(src?.startTime ?: "") }
    var endTime by remember { mutableStateOf(src?.endTime ?: "") }
    var origin by remember { mutableStateOf(src?.origin ?: "") }
    var destination by remember { mutableStateOf(src?.destination ?: "") }
    var passengers by remember { mutableStateOf(src?.passengers ?: "") }
    var personnelIds by remember { mutableStateOf(src?.personnelIds ?: "") }
    val people by repository.personnel().collectAsState(initial = emptyList())
    var requestNumber by remember { mutableStateOf(editing?.requestNumber?.requestNumberChars() ?: "") }
    var tollCount by remember { mutableStateOf(src?.tollCount?.takeIf { it > 0 }?.toString() ?: "") }
    var missionFood by remember { mutableStateOf(src?.missionFood?.trimNumber() ?: "") }
    var missionToll by remember { mutableStateOf(src?.missionToll?.trimNumber() ?: "") }
    var missionFine by remember { mutableStateOf(src?.missionFine?.trimNumber() ?: "") }
    var attachmentPath by remember { mutableStateOf(editing?.attachmentPath ?: "") }
    var confirmDelete by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val isHolidayDate = remember(date, manualHolidayDates) { WorkCalendar.isNonWorkingDay(date, manualHolidayDates.orEmpty()) }
    val detectedType = remember(startTime, requestNumber, isHolidayDate) { ServiceTypeDetector.detect(startTime, requestNumber, isHolidayDate) }
    val type: ServiceType = manualType
        ?: if (!manualResolved) ServiceType.fromWire(src?.type) else (detectedType ?: ServiceType.NIGHT)
    val effectiveRequest = if (type == ServiceType.FIXED) "" else requestNumber.trim()

    // 6.1.0: «ساعت کارکرد» is typed by the driver only. Start/end never fill, suggest or overwrite it, and an
    // edited record keeps exactly the value it was saved with. Start/end still drive type detection and the
    // night/dawn split inside IncomeCalculator, which scales those brackets to this manual value.

    // Photo: picked files are tracked and removed unless they become the saved photo (or move to the one-page form).
    val sessionFiles = remember { mutableListOf<String>() }
    val keepFlag = remember { arrayOf<String?>(null) }
    val savedFlag = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) {
        onDispose { if (!savedFlag[0]) sessionFiles.filter { it != keepFlag[0] }.forEach { Attachments.delete(context, it) } }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val path = Attachments.importImage(context, uri)
            if (path == null) toast.show("ذخیره عکس انجام نشد") else { sessionFiles.add(path); attachmentPath = path }
        }
    }

    val year = com.khodroyar.app.core.text.PersianInput.date(date)?.take(4)?.toInt() ?: Jalali.currentYear()
    val rates = remember(ratesByYear, year) { ratesByYear.forYear(year) }
    LaunchedEffect(rates.defaultCarType) { if (src == null) carType = rates.defaultCarType }

    val suggestOrigin by repository.suggestions("origin").collectAsState(initial = emptyList())
    val suggestDestination by repository.suggestions("destination").collectAsState(initial = emptyList())
    val suggestPassengers by repository.suggestions("passengers").collectAsState(initial = emptyList())
    val suggestKm by repository.suggestions("km").collectAsState(initial = emptyList())
    val suggestToll by repository.suggestions("tollCount").collectAsState(initial = emptyList())
    val suggestHours by repository.suggestions("hours").collectAsState(initial = emptyList())
    val presets = remember(settings.servicePresetsJson) { ServicePresets.parse(settings.servicePresetsJson) }

    val breakdown = remember(type, km, hours, startTime, endTime, tollCount, missionFood, missionToll, missionFine, rates) {
        IncomeCalculator.breakdown(
            serviceType = type, km = km.asDouble(), hours = hours.asDouble(), tollCount = tollCount.asInt(),
            missionFood = missionFood.asDouble(), missionToll = missionToll.asDouble(), missionFine = missionFine.asDouble(),
            startTime = startTime.ifBlank { null }, endTime = endTime.ifBlank { null }, rates = rates,
        )
    }

    fun draft(): ServiceEntity = ServiceEntity(
        id = editing?.id ?: "", date = date, type = type.wire, carType = carType.wire,
        km = km.asDouble(), hours = hours.asDouble(), workHours = hours.asDouble(), startTime = startTime, endTime = endTime,
        origin = origin, destination = destination, passengers = passengers, requestNumber = requestNumber, tollCount = tollCount.asInt(),
        missionFood = missionFood.asDouble(), missionToll = missionToll.asDouble(), missionFine = missionFine.asDouble(),
        income = breakdown.finalAmount, timestamp = editing?.timestamp ?: "", attachmentPath = attachmentPath,
        delivered = editing?.delivered ?: false, personnelIds = personnelIds,
    )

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
                        missionFood = missionFood.asDouble(), missionToll = missionToll.asDouble(), missionFine = missionFine.asDouble(),
                        attachmentPath = attachmentPath, personnelIds = personnelIds,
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
                            missionFood = missionFood.asDouble(), missionToll = missionToll.asDouble(), missionFine = missionFine.asDouble(),
                            attachmentPath = attachmentPath, personnelIds = personnelIds,
                        )
                    )
                    toast.show("سرویس ویرایش شد، ${money(breakdown.finalAmount)} تومان")
                }
                savedFlag[0] = true
                sessionFiles.filter { it != attachmentPath }.forEach { Attachments.delete(context, it) }
                if (editing != null && editing.attachmentPath != attachmentPath) Attachments.delete(context, editing.attachmentPath)
                focus.clearFocus(force = true); keyboard?.hide(); onFinished()
            } catch (e: Exception) {
                toast.show("ثبت سرویس انجام نشد")
            } finally {
                saving = false
            }
        }
    }

    BackHandler(enabled = step > 1) { step-- }

    val today = remember { Jalali.todayString() }
    val yesterday = remember { Jalali.addDays(Jalali.todayString(), -1) }
    val scheme = MaterialTheme.colorScheme

    // Dialog state
    var timeDialog by remember { mutableStateOf<Boolean?>(null) } // true = start, false = end
    var kmDialog by remember { mutableStateOf(false) }
    var tollDialog by remember { mutableStateOf(false) }
    var passengerDialog by remember { mutableStateOf(false) }
    var hoursDialog by remember { mutableStateOf(false) }
    var routeHistory by remember { mutableStateOf<String?>(null) } // "origin" | "destination"
    var presetDialog by remember { mutableStateOf(false) }
    var dateDialog by remember { mutableStateOf(false) }
    var customRoute by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).testTag("service-form-list")
                .clearFocusOnTap().padding(horizontal = AppDimens.screenPadding).padding(top = 8.dp, bottom = AppDimens.gutter),
        ) {
            /* ------------------------------------------------------------ header */
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val closeLabel = tr("بستن فرم", "Close form")
                val backLabel = tr("گام قبل", "Previous step")
                FilledTonalIconButton(
                    onClick = { if (step == 1) onClose?.invoke() else step-- },
                    enabled = step > 1 || onClose != null,
                    modifier = Modifier.size(52.dp).testTag(if (step == 1) "service-close" else "wizard-back-top"),
                    shape = RoundedCornerShape(16.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = scheme.surfaceContainerHigh, contentColor = scheme.onSurface),
                ) {
                    if (step == 1) Icon(Icons.Outlined.Close, closeLabel) else Icon(Icons.AutoMirrored.Outlined.ArrowBack, backLabel)
                }
                Column(Modifier.weight(1f)) {
                    Text("گام ${money(step)} از 3", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceVariant)
                    Text(
                        when (step) { 1 -> "کِی و چه نوع سرویسی؟"; 2 -> "مسیر و کارکرد"; else -> "جزئیات و تأیید" },
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, lineHeight = 26.sp), fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("wizard-title"),
                    )
                }
                if (step < 3) TextButton(onClick = {
                    keepFlag[0] = attachmentPath.takeIf { it.isNotBlank() }
                    onOnePage(draft(), manualType)
                }, modifier = Modifier.testTag("wizard-one-page"), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("همه در یک صفحه", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp).testTag("wizard-progress"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..3).forEach { k ->
                    Box(Modifier.weight(1f).height(6.dp).background(if (k <= step) scheme.primary else scheme.surfaceContainerHighest, RoundedCornerShape(3.dp)))
                }
            }
            Spacer(Modifier.height(12.dp))

            when (step) {
                /* ================================================= step 1: when and which type */
                1 -> {
                    val ymd = Jalali.parse(date)
                    fun dm(d: String) = Jalali.parse(d)?.let { "${it.day} ${Jalali.monthName(it.month)}" } ?: d
                    val other = date != today && date != yesterday
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DateChip(if (date == yesterday) "دیروز، ${dm(yesterday)}" else "دیروز", date == yesterday, null, Modifier.testTag("wizard-date-yesterday")) { date = yesterday }
                        DateChip(if (date == today) "امروز، ${dm(today)}" else "امروز", date == today, null, Modifier.testTag("wizard-date-today")) { date = today }
                        DateChip(
                            if (other) "${dm(date)} ${ymd?.year ?: ""}" else "تاریخ دیگر", other, Icons.Outlined.CalendarMonth,
                            Modifier.testTag("service-date").clearAndSetSemantics {
                                contentDescription = "تاریخ سرویس: $date"
                                role = Role.Button
                                onClick { dateDialog = true; true }
                            },
                        ) { dateDialog = true }
                    }
                    Spacer(Modifier.height(12.dp))
                    WizardHoursCard(
                        value = hours, onValue = { hours = it.decimalInput() },
                        fixedAmount = type in ServiceType.FIXED_AMOUNT_TYPES,
                        onAdd = { hoursDialog = true },
                    )
                    Row(Modifier.padding(top = 14.dp, bottom = 6.dp, start = 2.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("ساعت شروع و پایان", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("— اختیاری", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    }
                    // 6.5.0: a real time picker on tap (dial or keyboard), no ＋/− steppers. The span is informational only:
                    // «ساعت کارکرد» above stays manual and is never filled from start/end.
                    TimeRangeCard(startTime, endTime, onStart = { timeDialog = true }, onEnd = { timeDialog = false })
                    Text("نوع سرویس", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp, start = 2.dp))
                    val options = WizardTypes.filter { it.first in availableServiceTypes }
                    Column(Modifier.testTag("service-type-grid"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        options.chunked(3).forEach { rowItems ->
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                rowItems.forEach { (t, icon, tone) ->
                                    TypeOption(
                                        label = t.label, hint = typeHint(t), icon = icon, tone = tone,
                                        selected = t == type, suggested = detectedType == t,
                                        modifier = Modifier.weight(1f).fillMaxHeight().testTag("wizard-type-${t.wire}"),
                                    ) { manualType = if (manualType == null && t == type) null else t }
                                }
                                repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }

                /* ================================================= step 2: route and work */
                2 -> {
                    val routes = remember(allServices, editing) {
                        val list = allServices.filter { it.id != editing?.id && it.origin.isNotBlank() && it.destination.isNotBlank() }
                        val result = mutableListOf<RouteOption>()
                        list.firstOrNull()?.let { last ->
                            result += RouteOption(last.origin, last.destination, last.km, last.tollCount, ServiceType.fromWire(last.type).label, 0)
                        }
                        list.groupBy { it.origin to it.destination }.entries.sortedByDescending { it.value.size }
                            .filter { e -> result.none { it.origin == e.key.first && it.destination == e.key.second } }
                            .take(if (result.isEmpty()) 2 else 1)
                            .forEach { e -> val latest = e.value.first(); result += RouteOption(e.key.first, e.key.second, latest.km, latest.tollCount, null, e.value.size) }
                        result
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        routes.forEachIndexed { index, r ->
                            val on = origin == r.origin && destination == r.destination
                            val hint = if (r.lastLabel != null) listOfNotNull("آخرین ${r.lastLabel}", "${money(r.km)} کم".takeIf { r.km > 0 },
                                "${money(r.tolls)} عوارضی".takeIf { r.tolls > 0 }).joinToString("  |  ")
                            else listOfNotNull("${money(r.count)} بار", "${money(r.km)} کم".takeIf { r.km > 0 }).joinToString("  |  ")
                            OptionSurface(on, Modifier.fillMaxWidth().testTag("wizard-route-$index"), onClick = {
                                origin = r.origin; destination = r.destination
                                if (r.km > 0) km = r.km.trimNumber()
                                tollCount = r.tolls.takeIf { it > 0 }?.toString() ?: ""
                                customRoute = false
                            }) {
                                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (on) CheckDot() else ShapeIcon(Icons.Outlined.SwapCalls, tone = Tone.NEUTRAL, shape = ExpressiveShapes.Circle, size = 30.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text("${r.origin} ← ${r.destination}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(hint, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1)
                                    }
                                }
                            }
                        }
                        val routeKnown = routes.any { it.origin == origin && it.destination == destination }
                        if (customRoute || (!routeKnown && (origin.isNotBlank() || destination.isNotBlank()))) {
                            WizardCard(Modifier.fillMaxWidth().testTag("wizard-route-custom")) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.weight(1f)) {
                                                SuggestField("مبدأ", origin, { origin = it }, suggestOrigin, look = FieldLook.BARE, icon = Icons.Outlined.TripOrigin,
                                                    onDeleteSuggestion = { item -> scope.launch { repository.deleteSuggestion("origin", item) } })
                                            }
                                            AddPreviousButton("wizard-origin-add") { routeHistory = "origin" }
                                        }
                                        HorizontalDivider(Modifier.padding(start = 16.dp), color = scheme.outlineVariant)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.weight(1f)) {
                                                SuggestField("مقصد", destination, { destination = it }, suggestDestination, look = FieldLook.BARE, icon = Icons.Outlined.Place,
                                                    imeAction = ImeAction.Done,
                                                    onDeleteSuggestion = { item -> scope.launch { repository.deleteSuggestion("destination", item) } })
                                            }
                                            AddPreviousButton("wizard-destination-add") { routeHistory = "destination" }
                                        }
                                    }
                                    val swapLabel = tr("جابه‌جایی مبدأ و مقصد", "Swap origin and destination")
                                    FilledTonalIconButton(onClick = { val o = origin; origin = destination; destination = o },
                                        modifier = Modifier.padding(end = 10.dp).testTag("route-swap"),
                                        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = scheme.surfaceContainerHigh, contentColor = scheme.onSurface)) {
                                        Icon(Icons.Outlined.SwapVert, swapLabel)
                                    }
                                }
                            }
                        } else {
                            Surface(onClick = { customRoute = true }, shape = RoundedCornerShape(16.dp), color = scheme.surfaceContainerLowest,
                                border = BorderStroke(1.dp, scheme.outlineVariant), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("wizard-route-other")) {
                                Row(Modifier.padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(Icons.Outlined.EditLocationAlt, null, tint = scheme.primary)
                                    Text("مسیر دیگر: مبدأ و مقصد را بنویسید…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val kmChips = suggestKm.filter { it.asDouble() > 0 }.take(3)
                        StepperCard(
                            label = "کیلومتر", value = km.ifBlank { "0" }.let { money(it.asDouble()) }, valueSize = 30.sp,
                            onPlus = { km = (km.asDouble() + 10).trimNumber() },
                            onMinus = { km = (km.asDouble() - 10).coerceAtLeast(0.0).trimNumber() },
                            onValueClick = { kmDialog = true },
                            modifier = Modifier.weight(1f).fillMaxHeight().testTag("wizard-km"), valueDescription = "کیلومتر: ${km.ifBlank { "0" }}",
                        ) { QuickChips(kmChips, km) { km = it } }
                        val tollChips = suggestToll.take(3).ifEmpty { listOf("0", "2", "4") }
                        StepperCard(
                            label = "عوارضی", value = money(tollCount.asInt()), valueSize = 30.sp,
                            onPlus = { tollCount = (tollCount.asInt() + 1).toString() },
                            onMinus = { tollCount = (tollCount.asInt() - 1).coerceAtLeast(0).let { if (it == 0) "" else it.toString() } },
                            onValueClick = { tollDialog = true },
                            modifier = Modifier.weight(1f).fillMaxHeight().testTag("wizard-toll"), valueDescription = "عوارضی: ${tollCount.asInt()}",
                        ) { QuickChips(tollChips, tollCount.ifBlank { "0" }) { tollCount = if (it.asInt() == 0) "" else it } }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("خودرو", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 48.dp))
                        CarType.entries.forEach { car ->
                            val on = car == carType
                            Surface(onClick = { carType = car }, shape = RoundedCornerShape(50),
                                color = if (on) scheme.primary else scheme.surfaceContainerHigh,
                                contentColor = if (on) scheme.onPrimary else scheme.onSurface,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("wizard-car-${car.wire}")) {
                                Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                    if (on) { Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
                                    Text(car.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    WizardCard(Modifier.fillMaxWidth().testTag("wizard-passengers")) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Outlined.PersonOutline, null, tint = scheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text("سرنشین", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                                Text(passengers.ifBlank { "—" }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            AddPreviousButton("wizard-passengers-add") { passengerDialog = true }
                        }
                    }
                }

                /* ================================================= step 3: details and confirm */
                else -> {
                    if (type != ServiceType.FIXED) {
                        RequestNumberField(label = "شماره درخواست", value = requestNumber, onValue = { requestNumber = it },
                            imeAction = ImeAction.Done, look = FieldLook.TILE, icon = Icons.Outlined.ConfirmationNumber)
                        Spacer(Modifier.height(10.dp))
                    }
                    if (type == ServiceType.MISSION) {
                        val warm = toneColors(Tone.WARNING)
                        Surface(shape = RoundedCornerShape(if (LocalDarkTheme.current) 26.dp else 20.dp),
                            color = warm.container.copy(alpha = if (LocalDarkTheme.current) 0.55f else 0.35f).compositeOver(scheme.surface),
                            border = BorderStroke(1.dp, scheme.tertiary.copy(alpha = 0.45f)), modifier = Modifier.fillMaxWidth().testTag("wizard-mission")) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ShapeIcon(Icons.Outlined.Work, tone = Tone.WARNING, shape = ExpressiveShapes.Cookie6, size = 30.dp)
                                    Text("اقلام مأموریت", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("فقط برای مأموریت", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MiniMoney("هزینه غذا", missionFood, { missionFood = it }, Modifier.weight(1f))
                                    MiniMoney("عوارضی مأموریت", missionToll, { missionToll = it }, Modifier.weight(1f))
                                    MiniMoney("جریمه", missionFine, { missionFine = it }, Modifier.weight(1f))
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    val removeLabel = tr("حذف پیوست", "Remove attachment")
                    val removePhoto: (@Composable () -> Unit)? = if (attachmentPath.isNotBlank()) {
                        {
                            IconButton(onClick = { attachmentPath = "" }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Outlined.Close, removeLabel, Modifier.size(18.dp), tint = scheme.error)
                            }
                        }
                    } else null
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallActionTile(
                            icon = Icons.Outlined.AddPhotoAlternate,
                            title = if (attachmentPath.isBlank()) "پیوست عکس" else "عکس پیوست شد",
                            body = if (attachmentPath.isBlank()) "گالری یا دوربین" else "لمس برای تعویض",
                            modifier = Modifier.weight(1f).fillMaxHeight().testTag("service-attach"),
                            trailing = removePhoto,
                        ) { pickImage.launch("image/*") }
                        SmallActionTile(Icons.Outlined.BookmarkAdd, "ذخیره پریست", "برای دفعهٔ بعد",
                            Modifier.weight(1f).fillMaxHeight().testTag("wizard-save-preset")) {
                            if (presets.size >= 8) toast.show("حداکثر ۸ پریست ذخیره می‌شود") else presetDialog = true
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    PaperCard(Modifier.testTag("wizard-summary")) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.ReceiptLong, null, tint = scheme.primary)
                            Text("خلاصه و محاسبه", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            val d = Jalali.parse(date)?.let { "${it.day} ${Jalali.monthName(it.month)}" } ?: date
                            Text("${type.label}  |  ${carType.label}  |  $d", style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant, maxLines = 1)
                        }
                        Spacer(Modifier.height(6.dp))
                        if (type in ServiceType.FIXED_AMOUNT_TYPES) {
                            SummaryLine(type.label, amount(breakdown.finalAmount))
                        } else {
                            val kmV = km.asDouble(); val hV = hours.asDouble(); val tolls = tollCount.asInt()
                            val pct = if (breakdown.kmPercent != 0.0) " (+${money(breakdown.kmPercent)}٪)" else ""
                            SummaryLine("کیلومتر ${money(kmV)} × ${money(breakdown.kmRate)}$pct", amount(breakdown.kmAmount))
                            SummaryLine("ساعت کارکرد ${Analytics.formatHours(hV)} × ${money(breakdown.hourRate)}", amount(breakdown.hourly.totalAmount))
                            if (tolls > 0) SummaryLine("عوارضی ${money(tolls)} × ${money(rates.toll)}", amount(tolls * rates.toll))
                            if (type == ServiceType.MISSION) SummaryLine("اقلام مأموریت",
                                amount(missionFood.asDouble() + missionToll.asDouble() + missionFine.asDouble()))
                        }
                        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = scheme.outlineVariant)
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("جمع نهایی", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("${amount(breakdown.finalAmount)} تومان", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                                color = scheme.primary, modifier = Modifier.testTag("wizard-total"))
                        }
                    }
                    if (editing != null) {
                        Spacer(Modifier.height(10.dp))
                        val red = scheme.error
                        Surface(onClick = { confirmDelete = true }, shape = RoundedCornerShape(18.dp), color = Color.Transparent,
                            modifier = Modifier.fillMaxWidth().dashedBorder(red.copy(alpha = 0.55f), 18.dp).testTag("service-delete")) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.Delete, null, Modifier.size(20.dp), tint = red)
                                Text("حذف این سرویس", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = red,
                                    modifier = Modifier.weight(1f))
                                Text("فقط هنگام ویرایش  |  با تأیید", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        /* ---------------------------------------------- bottom estimate bar (all steps) */
        Surface(color = scheme.surfaceContainerLow, shadowElevation = 6.dp) {
            Column {
                HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))
                Row(Modifier.fillMaxWidth().padding(horizontal = AppDimens.screenPadding, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (step > 1) {
                        val backLabel = tr("گام قبل", "Previous step")
                        OutlinedButton(onClick = { step-- }, shape = RoundedCornerShape(20.dp), contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.size(width = 56.dp, height = 56.dp).testTag("wizard-back"),
                            border = BorderStroke(1.dp, scheme.outline)) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, backLabel)
                        }
                    }
                    if (step < 3) {
                        Column(Modifier.weight(1f).testTag("service-estimate")) {
                            Text("برآورد تا اینجا", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurfaceVariant, maxLines = 1)
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(amount(breakdown.finalAmount), style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 28.sp),
                                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                Text("تومان", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp))
                            }
                        }
                        Button(onClick = { focus.clearFocus(force = true); step++ }, shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(horizontal = 22.dp), modifier = Modifier.heightIn(min = 56.dp).testTag("wizard-next")) {
                            Text(if (step == 1) "بعدی: مسیر" else "بعدی: جزئیات", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(20.dp))
                        }
                    } else {
                        Button(onClick = { save() }, enabled = !saving, shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("service-save")) {
                            Icon(Icons.Outlined.Check, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                            Text("ذخیره سرویس", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    /* ------------------------------------------------------------------- dialogs */
    if (dateDialog) {
        JalaliDatePickerDialog(
            initial = date.ifBlank { Jalali.todayString() }, title = "تاریخ سرویس",
            isHoliday = { WorkCalendar.isNonWorkingDay(it, manualHolidayDates.orEmpty()) },
            onDismiss = { dateDialog = false }, onPick = { date = it; dateDialog = false },
        )
    }
    timeDialog?.let { isStart ->
        val value = if (isStart) startTime else endTime
        val minutes = TimeRates.timeToMinutes(value) ?: if (isStart) 7 * 60 else 17 * 60
        val state = rememberTimePickerState(initialHour = (minutes / 60).coerceIn(0, 23), initialMinute = (minutes % 60).coerceIn(0, 59), is24Hour = true)
        var keyboardMode by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { timeDialog = null },
            modifier = Modifier.testTag("time-dialog"),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (isStart) "ساعت شروع" else "ساعت پایان", Modifier.weight(1f))
                    IconButton(onClick = { keyboardMode = !keyboardMode }, modifier = Modifier.testTag("time-mode")) {
                        Icon(if (keyboardMode) Icons.Outlined.Schedule else Icons.Outlined.Keyboard,
                            if (keyboardMode) "انتخاب با ساعت" else "وارد کردن با صفحه‌کلید")
                    }
                }
            },
            // Clock digits are laid out left-to-right in both languages.
            text = {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (keyboardMode) TimeInput(state = state) else TimePicker(state = state)
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                val t = TimeRates.minutesToTime(state.hour * 60 + state.minute)
                if (isStart) startTime = t else endTime = t
                timeDialog = null
            }, modifier = Modifier.testTag("time-confirm")) { Text("تأیید") } },
            dismissButton = {
                Row {
                    if (value.isNotBlank()) TextButton(onClick = { if (isStart) startTime = "" else endTime = ""; timeDialog = null }) { Text("پاک کردن") }
                    TextButton(onClick = { timeDialog = null }) { Text("انصراف") }
                }
            },
        )
    }
    if (kmDialog) NumberDialog("کیلومتر", km, "کم", onDismiss = { kmDialog = false }) { km = it; kmDialog = false }
    if (tollDialog) NumberDialog("تعداد عوارضی", tollCount, "", onDismiss = { tollDialog = false }) {
        tollCount = it.asInt().takeIf { n -> n > 0 }?.toString() ?: ""; tollDialog = false
    }
    if (passengerDialog) {
        var text by remember { mutableStateOf(passengers) }
        var ids by remember { mutableStateOf(personnelIds) }
        AlertDialog(
            onDismissRequest = { passengerDialog = false },
            title = { Text("سرنشین") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SuggestField("سرنشین", text, { text = it }, suggestPassengers, imeAction = ImeAction.Done,
                        onDeleteSuggestion = { item -> scope.launch { repository.deleteSuggestion("passengers", item) } })
                    PersonnelChips(people, ids, text, onChange = { newIds, newText -> ids = newIds; text = newText })
                }
            },
            confirmButton = { TextButton(onClick = { passengers = text; personnelIds = ids; passengerDialog = false }) { Text("تأیید") } },
            dismissButton = { TextButton(onClick = { passengerDialog = false }) { Text("انصراف") } },
        )
    }
    if (hoursDialog) PreviousValuesDialog(
        title = "ساعت کارکرد", initial = hours, values = suggestHours, numeric = true, suffix = "ساعت",
        onDelete = { item -> scope.launch { repository.deleteSuggestion("hours", item) } },
        onDismiss = { hoursDialog = false },
    ) { hours = it.decimalInput(); hoursDialog = false }
    routeHistory?.let { field ->
        val isOrigin = field == "origin"
        PreviousValuesDialog(
            title = if (isOrigin) "مبدأ" else "مقصد", initial = if (isOrigin) origin else destination,
            values = if (isOrigin) suggestOrigin else suggestDestination, numeric = false, suffix = "",
            onDelete = { item -> scope.launch { repository.deleteSuggestion(field, item) } },
            onDismiss = { routeHistory = null },
        ) { if (isOrigin) origin = it.trim() else destination = it.trim(); routeHistory = null }
    }
    if (presetDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { presetDialog = false },
            title = { Text("ذخیره پریست") },
            text = { TextFieldR(label = "نام پریست", value = name, onValue = { name = it }) },
            confirmButton = { TextButton(onClick = {
                val n = name.trim()
                if (n.isEmpty()) { toast.show("نام پریست را وارد کنید"); return@TextButton }
                val item = ServicePreset(
                    id = java.util.UUID.randomUUID().toString(), name = n, type = type.wire, carType = carType.wire,
                    origin = origin.trim(), destination = destination.trim(), passengers = passengers.trim(),
                    km = km.asDouble(), hours = hours.asDouble(), startTime = startTime, endTime = endTime, tollCount = tollCount.asInt(),
                )
                repository.updateSettings { it.copy(servicePresetsJson = ServicePresets.encode(presets + item)) }
                toast.show("پریست ذخیره شد")
                presetDialog = false
            }) { Text("ذخیره") } },
            dismissButton = { TextButton(onClick = { presetDialog = false }) { Text("انصراف") } },
        )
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

/* ------------------------------------------------------------------- pieces */

@Composable
private fun WizardCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) { Column(content = content) }
}

/** Selectable card: 2dp primary frame and a light primary wash when selected. */
@Composable
private fun OptionSurface(selected: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val wash = scheme.primary.copy(alpha = if (LocalDarkTheme.current) 0.16f else 0.07f).compositeOver(scheme.surfaceContainerLowest)
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(20.dp),
        color = if (selected) wash else scheme.surfaceContainerLowest,
        border = if (selected) BorderStroke(2.dp, scheme.primary) else BorderStroke(1.dp, scheme.outlineVariant),
        content = content)
}

@Composable
private fun CheckDot(size: Dp = 26.dp) {
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Check, null, Modifier.size(size * 0.62f), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun DateChip(label: String, selected: Boolean, icon: ImageVector?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp), modifier = modifier.heightIn(min = 44.dp),
        color = if (selected) scheme.primary else Color.Transparent, contentColor = if (selected) scheme.onPrimary else scheme.onSurface,
        border = if (selected) null else BorderStroke(1.dp, scheme.outline)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)) else if (icon != null) Icon(icon, null, Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** Big value with round ＋ / − buttons (± 15 minutes, ± 10 km, ± 1 toll); tapping the value types it. */
@Composable
private fun StepperCard(
    label: String,
    value: String,
    valueSize: androidx.compose.ui.unit.TextUnit,
    onPlus: () -> Unit,
    onMinus: () -> Unit,
    onValueClick: () -> Unit,
    modifier: Modifier,
    valueDescription: String,
    footer: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    WizardCard(modifier) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundStep(Icons.Outlined.Add, "افزایش $label", onPlus)
                Surface(onClick = onValueClick, color = Color.Transparent, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).clearAndSetSemantics {
                        contentDescription = valueDescription; role = Role.Button; onClick { onValueClick(); true }
                    }) {
                    Text(value, style = MaterialTheme.typography.headlineMedium.copy(fontSize = valueSize, lineHeight = valueSize * 1.3f),
                        fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
                RoundStep(Icons.Outlined.Remove, "کاهش $label", onMinus)
            }
            footer()
        }
    }
}

@Composable
private fun RoundStep(icon: ImageVector, description: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(40.dp)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, Modifier.size(20.dp)) }
    }
}

@Composable
private fun QuickChips(values: List<String>, current: String, onPick: (String) -> Unit) {
    if (values.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        values.forEach { v ->
            val on = v.asDouble() == current.asDouble() && current.isNotBlank()
            Surface(onClick = { onPick(v) }, shape = RoundedCornerShape(50), color = if (on) scheme.primary else scheme.surfaceContainerHigh,
                contentColor = if (on) scheme.onPrimary else scheme.onSurfaceVariant) {
                Text(money(v.asDouble()), Modifier.padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun TypeOption(label: String, hint: String, icon: ImageVector, tone: Tone, selected: Boolean, suggested: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    OptionSurface(selected, modifier, onClick) {
        Box {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ShapeIcon(icon, tone = tone, shape = ExpressiveShapes.Cookie6, size = 36.dp)
                Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(hint, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 2)
                if (suggested) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(14.dp), tint = scheme.primary)
                    Text("پیشنهاد هوشمند", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = scheme.primary, maxLines = 1)
                }
            }
            if (selected) Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) { CheckDot(22.dp) }
        }
    }
}

@Composable
private fun SmallActionTile(icon: ImageVector, title: String, body: String, modifier: Modifier, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(18.dp), color = scheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, scheme.outlineVariant)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, tint = scheme.primary)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(body, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            trailing?.invoke()
        }
    }
}

@Composable
private fun SummaryLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Compact mission-item money tile (label + grouped digits), editable in place. */
@Composable
private fun MiniMoney(label: String, value: String, onValue: (String) -> Unit, modifier: Modifier) {
    val digits = value.digitsOnly()
    val formatted = groupDigits(digits)
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        TextField(
            value = TextFieldValue(formatted, TextRange(formatted.length)),
            onValueChange = { onValue(it.text.digitsOnly().take(15)) },
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            placeholder = { Text("0") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            colors = tileFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * R6 (6.1.0) manual working-hours field, 6.5.0 compact: the same one-line card as «سرنشین». The value is typed in
 * place (decimal: 7.5, 8.25) and «افزودن» opens the driver's previous values. Never linked to start/end.
 */
@Composable
private fun WizardHoursCard(value: String, onValue: (String) -> Unit, fixedAmount: Boolean, onAdd: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    WizardCard(Modifier.fillMaxWidth().testTag("wizard-hours-card")) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.Timer, null, tint = scheme.primary)
            Column(Modifier.weight(1f)) {
                Text("ساعت کارکرد", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                val big = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold, color = scheme.onSurface)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.text.BasicTextField(
                        value = value, onValueChange = onValue, singleLine = true, textStyle = big,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(scheme.primary),
                        modifier = Modifier.weight(1f).testTag("wizard-hours"),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (value.isEmpty()) Text("مثلاً ۸٫۵", style = big.copy(color = scheme.outline, fontWeight = FontWeight.Medium))
                                inner()
                            }
                        },
                    )
                    Text("ساعت", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                }
                if (fixedAmount) Text("برای این نوع، مبلغ ثابت است و ساعت در درآمد اثری ندارد.",
                    style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
            AddPreviousButton("wizard-hours-add", onAdd)
        }
    }
}

/** «افزودن»: the passenger-style button that opens the previously entered values of a field. */
@Composable
private fun AddPreviousButton(tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.heightIn(min = 40.dp).testTag(tag)) {
        Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
        Text("افزودن", maxLines = 1)
    }
}

/**
 * 6.5.0 «مقادیر واردشده»: a free-text field plus the field's previously saved values (most used first), each one
 * tap to fill and removable, as in the passenger picker.
 */
@Composable
private fun PreviousValuesDialog(
    title: String, initial: String, values: List<String>, numeric: Boolean, suffix: String,
    onDelete: (String) -> Unit, onDismiss: () -> Unit, onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val scheme = MaterialTheme.colorScheme
    val shown = values.filter { it.isNotBlank() }.distinct().take(12)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("previous-values-dialog"),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (numeric) NumberField(title, text, { text = it }, suffix = suffix, imeAction = ImeAction.Done)
                else TextFieldR(label = title, value = text, onValue = { text = it })
                Text(if (shown.isEmpty()) "هنوز مقداری ثبت نشده است." else "مقادیر واردشدهٔ قبلی", style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant)
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    shown.forEachIndexed { k, v ->
                        Surface(onClick = { onConfirm(v) }, shape = RoundedCornerShape(12.dp),
                            color = if (v == text) scheme.primaryContainer else scheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("previous-value-$k")) {
                            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.History, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                                Spacer(Modifier.width(8.dp))
                                Text(if (numeric && suffix.isNotBlank()) "$v $suffix" else v, Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                IconButton(onClick = { onDelete(v) }) { Icon(Icons.Outlined.Close, "حذف «$v» از پیشنهادها", Modifier.size(18.dp)) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, modifier = Modifier.testTag("previous-values-confirm")) { Text("تأیید") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
    )
}

/** Start → end as one card; each half opens the time picker. Shows the span when both are set. */
@Composable
private fun TimeRangeCard(start: String, end: String, onStart: () -> Unit, onEnd: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    WizardCard(Modifier.fillMaxWidth().testTag("wizard-time-range")) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TimeHalf("شروع", "ساعت شروع", start, Modifier.weight(1f).testTag("wizard-start"), onStart)
            Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(20.dp), tint = scheme.outline)
            TimeHalf("پایان", "ساعت پایان", end, Modifier.weight(1f).testTag("wizard-end"), onEnd)
        }
        val a = TimeRates.timeToMinutes(start)
        val b = TimeRates.timeToMinutes(end)
        if (a != null && b != null) {
            val span = ((b - a) + 1440) % 1440
            Text("بازه: ${money(span / 60)} ساعت${if (span % 60 > 0) " و ${money(span % 60)} دقیقه" else ""}" + if (b < a) " (تا روز بعد)" else "",
                style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp).testTag("wizard-time-span"))
        }
    }
}

@Composable
private fun TimeHalf(label: String, description: String, value: String, modifier: Modifier, onTap: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onTap, shape = RoundedCornerShape(14.dp), color = Color.Transparent,
        modifier = modifier.fillMaxHeight().clearAndSetSemantics {
            contentDescription = "$description: ${value.ifBlank { "—" }}"; role = Role.Button; onClick { onTap(); true }
        }) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Outlined.Schedule, null, Modifier.size(16.dp), tint = scheme.primary)
                Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceVariant)
            }
            Text(value.ifBlank { "--:--" }, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 28.sp, lineHeight = 36.sp),
                fontWeight = FontWeight.Bold, color = if (value.isBlank()) scheme.outline else scheme.onSurface, maxLines = 1)
        }
    }
}

@Composable
private fun NumberDialog(title: String, initial: String, suffix: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { NumberField(title, text, { text = it }, suffix = suffix, imeAction = ImeAction.Done) },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }) { Text("تأیید") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
    )
}

internal fun Modifier.dashedBorder(color: Color, radius: Dp): Modifier = drawBehind {
    val stroke = 1.2.dp.toPx()
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(radius.toPx()),
        style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
    )
}
