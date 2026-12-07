package com.khodroyar.app.ui.screens.entry

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalLayoutApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.holidays.WorkCalendar
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.RatesByYear
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.rates.ServiceTypeDetector
import com.khodroyar.app.core.rates.TimeRates
import com.khodroyar.app.core.service.KeypadInput
import com.khodroyar.app.core.service.LiveService
import com.khodroyar.app.core.service.MultiDayPlan
import com.khodroyar.app.core.service.ServiceDraft
import com.khodroyar.app.core.service.ServiceEntryMode
import com.khodroyar.app.core.service.ServiceTextParser
import com.khodroyar.app.core.text.PersianInput
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.prefs.ServicePreset
import com.khodroyar.app.data.prefs.ServicePresets
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.notifications.Notifications
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 6.7.0 (round 15): «روش ثبت» on the service page. The two existing screens ([ServiceEntryMode.WIZARD],
 * [ServiceEntryMode.ONE_PAGE]) come from [classic] unchanged; the seven approved methods live here. All of them
 * save through [AppRepository.addService] (same income, suggestions and odometer), never compute «ساعت کارکرد»
 * from start/end, and never touch the database schema.
 */
@Composable
fun ServiceEntryMethods(
    repository: AppRepository,
    initialDate: String,
    mode: ServiceEntryMode,
    onPick: (ServiceEntryMode) -> Unit,
    onDone: (() -> Unit)?,
    onClose: (() -> Unit)?,
    classic: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val live = remember(mode) { LiveServices.get(context) }
    var picker by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(0) }
    val isClassic = mode == ServiceEntryMode.WIZARD || mode == ServiceEntryMode.ONE_PAGE
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = AppDimens.screenPadding).padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("روش ثبت:", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            R11Chip(mode.label + "  ▾", selected = false, modifier = Modifier.testTag("entry-mode"), icon = modeIcon(mode)) { picker = true }
            Spacer(Modifier.weight(1f))
            if (!isClassic && onClose != null) IconButton(onClick = onClose, modifier = Modifier.testTag("entry-close")) {
                Icon(Icons.Outlined.Close, "بستن")
            }
        }
        if (live != null && mode != ServiceEntryMode.LIVE) Surface(
            onClick = { onPick(ServiceEntryMode.LIVE) }, color = MaterialTheme.colorScheme.tertiaryContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = AppDimens.screenPadding, vertical = 4.dp).testTag("entry-live-banner"),
        ) {
            Text("سرویس از ساعت ${fa(live.startTime)} در جریان است؛ برای پایان بزنید", Modifier.padding(12.dp),
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (isClassic) classic() else key(reset) {
                val env = rememberEntryEnv(repository)
                val save = rememberSaver(env) { if (onDone != null) onDone() else reset++ }
                val cancel: () -> Unit = { onClose?.invoke() ?: reset++ }
                when (mode) {
                    ServiceEntryMode.WIZARD -> Unit
                    ServiceEntryMode.ONE_PAGE -> Unit
                    ServiceEntryMode.COMPACT -> CompactEntry(env, initialDate, save, cancel)
                    ServiceEntryMode.TEMPLATES -> TemplatesEntry(env, initialDate, save, cancel)
                    ServiceEntryMode.LIVE -> LiveEntry(env, save, cancel)
                    ServiceEntryMode.KEYPAD -> KeypadEntry(env, initialDate, save, cancel)
                    ServiceEntryMode.SENTENCE -> SentenceEntry(env, initialDate, save, cancel)
                    ServiceEntryMode.MULTI_DAY -> MultiDayEntry(env, initialDate, save, cancel)
                    ServiceEntryMode.FROM_TEXT -> FromTextEntry(env, initialDate, save, cancel)
                }
            }
        }
    }
    if (picker) MethodSheet(mode, onDismiss = { picker = false }) { picker = false; if (it != mode) onPick(it) }
}

private fun modeIcon(m: ServiceEntryMode): ImageVector = when (m) {
    ServiceEntryMode.WIZARD -> Icons.Outlined.Stairs
    ServiceEntryMode.ONE_PAGE -> Icons.Outlined.Description
    ServiceEntryMode.COMPACT -> Icons.Outlined.ViewAgenda
    ServiceEntryMode.TEMPLATES -> Icons.Outlined.Bookmarks
    ServiceEntryMode.LIVE -> Icons.Outlined.PlayCircle
    ServiceEntryMode.KEYPAD -> Icons.Outlined.Dialpad
    ServiceEntryMode.SENTENCE -> Icons.Outlined.TextFields
    ServiceEntryMode.MULTI_DAY -> Icons.Outlined.DateRange
    ServiceEntryMode.FROM_TEXT -> Icons.Outlined.ContentPaste
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MethodSheet(current: ServiceEntryMode, onDismiss: () -> Unit, onPick: (ServiceEntryMode) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("entry-mode-sheet")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("روش ثبت سرویس", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("هر روشی را که راحت‌تر است انتخاب کنید؛ برنامه انتخاب شما را به خاطر می‌سپارد.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val check: @Composable RowScope.() -> Unit = { Icon(Icons.Outlined.CheckCircle, "انتخاب‌شده", tint = MaterialTheme.colorScheme.primary) }
            ServiceEntryMode.entries.forEachIndexed { i, m ->
                R11Row(m.label, modeIcon(m), if (i < 2) Tone.NEUTRAL else Tone.PRIMARY, Modifier.testTag("entry-mode-${m.wire}"),
                    subtitle = m.hint, onClick = { onPick(m) }, trailing = if (m == current) check else null)
            }
        }
    }
}

/* ------------------------------------------------------------------ shared */

/** Rates, holidays and the allowed types: the same inputs the wizard uses, read once per method. */
class EntryEnv(val repository: AppRepository, private val rates: RatesByYear, private val holidays: Set<String>, val types: List<ServiceType>) {
    fun ratesFor(date: String) = rates.forYear(PersianInput.date(date)?.take(4)?.toIntOrNull() ?: Jalali.currentYear())
    fun holiday(date: String) = WorkCalendar.isNonWorkingDay(date, holidays)
    fun typeOf(d: ServiceDraft): ServiceType = d.type(holiday(d.date)).takeIf { it in types } ?: ServiceType.NIGHT
    fun income(d: ServiceDraft): Long = d.income(typeOf(d), ratesFor(d.date))

    suspend fun save(d: ServiceDraft): Long {
        val date = requireNotNull(PersianInput.date(d.date))
        val type = typeOf(d)
        repository.addService(
            date = date, type = type, carType = d.carType.ifBlank { ratesFor(date).defaultCarType.wire },
            km = d.kmValue(), hours = d.hoursValue(), workHours = d.hoursValue(), startTime = d.startTime, endTime = d.endTime,
            origin = d.origin.trim(), destination = d.destination.trim(), passengers = d.passengers.trim(),
            requestNumber = d.requestNumber.trim(), tollCount = d.tollValue(), missionFood = 0.0, missionToll = 0.0, missionFine = 0.0,
        )
        return income(d.copy(date = date))
    }
}

@Composable
private fun rememberEntryEnv(repository: AppRepository): EntryEnv {
    val rates by repository.ratesByYear.collectAsState(initial = RatesByYear.empty())
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)
    val holidays by remember(repository) { repository.manualHolidays.map { l -> l.mapTo(HashSet()) { it.date } } }
        .collectAsState(initial = emptySet())
    return remember(rates, holidays, settings.isRental) {
        EntryEnv(repository, rates, holidays,
            if (settings.isRental) ServiceType.entries.toList() else ServiceType.entries.filter { it !in ServiceType.RENTAL_TYPES })
    }
}

/** Saves one or several drafts; [after] runs only when every save succeeded. */
private typealias Save = (List<ServiceDraft>, () -> Unit) -> Unit

@Composable
private fun rememberSaver(env: EntryEnv, onSaved: () -> Unit): Save {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val busy = remember { booleanArrayOf(false) }
    return { drafts, after ->
        val problem = drafts.firstNotNullOfOrNull { it.problem() }
        when {
            drafts.isEmpty() -> toast.show("روزی انتخاب نشده است")
            problem != null -> toast.show(problem)
            !busy[0] -> {
                busy[0] = true
                scope.launch {
                    try {
                        var total = 0L
                        drafts.forEach { total += env.save(it) }
                        toast.show(if (drafts.size == 1) "سرویس ثبت شد، ${money(total)} تومان" else "${money(drafts.size)} سرویس ثبت شد، ${money(total)} تومان")
                        after(); onSaved()
                    } catch (e: Exception) {
                        toast.show("ثبت سرویس انجام نشد")
                    } finally { busy[0] = false }
                }
            }
        }
    }
}

private fun fa(s: String) = s.map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")

private fun nowTime(): String = java.util.Calendar.getInstance().let {
    TimeRates.minutesToTime(it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE))
}

/** Scrollable page + the income bar; [drafts] null hides the bar (pickers, start screens). */
@Composable
private fun EntryPage(
    env: EntryEnv,
    drafts: List<ServiceDraft>?,
    save: Save,
    onCancel: () -> Unit,
    saveLabel: String = "ثبت سرویس",
    caption: String = "درآمد این سرویس",
    after: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).clearFocusOnTap()
            .padding(horizontal = AppDimens.screenPadding, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        if (drafts != null) R11BottomBar(caption, amount(drafts.sumOf { env.income(it) }), onCancel, { save(drafts, after) },
            saveLabel = saveLabel, saveEnabled = drafts.isNotEmpty(), saveTag = "entry-save", cancelTag = "entry-cancel")
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TypeChips(env: EntryEnv, d: ServiceDraft, onChange: (ServiceDraft) -> Unit) {
    R11ChipRow(caption = "نوع:") {
        R11Chip("خودکار: ${env.typeOf(d.copy(manualType = null)).label}", d.manualType == null, Modifier.testTag("entry-type-auto")) {
            onChange(d.copy(manualType = null))
        }
        env.types.forEach { t ->
            R11Chip(t.label, d.manualType == t, Modifier.testTag("entry-type-${t.wire}")) { onChange(d.copy(manualType = if (d.manualType == t) null else t)) }
        }
    }
}

@Composable
private fun NumTile(label: String, value: String, tag: String, modifier: Modifier, onValue: (String) -> Unit) =
    R11TextTile(label, value, { onValue(it.take(9)) }, modifier.testTag(tag), keyboardType = KeyboardType.Decimal)

/** The shared field set: date, type, start/end, manual duration, km, route; [more] adds the «جزئیات بیشتر» fields. */
@Composable
private fun DraftForm(env: EntryEnv, d: ServiceDraft, onChange: (ServiceDraft) -> Unit, showDate: Boolean = true, more: Boolean = true, moreOpen: Boolean = false) {
    if (showDate) R11DateChips(d.date, { onChange(d.copy(date = it)) }, tagPrefix = "entry-date", isHoliday = env::holiday)
    TypeChips(env, d, onChange)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TimeField("ساعت شروع", d.startTime, { onChange(d.copy(startTime = it)) }, Modifier.weight(1f).testTag("entry-start"), look = FieldLook.TILE)
        TimeField("ساعت پایان", d.endTime, { onChange(d.copy(endTime = it)) }, Modifier.weight(1f).testTag("entry-end"), look = FieldLook.TILE)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumTile("ساعت کارکرد", d.hours, "entry-hours", Modifier.weight(1f)) { onChange(d.copy(hours = it)) }
        NumTile("کیلومتر", d.km, "entry-km", Modifier.weight(1f)) { onChange(d.copy(km = it)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        R11TextTile("مبدأ", d.origin, { onChange(d.copy(origin = it.take(60))) }, Modifier.weight(1f).testTag("entry-origin"))
        R11TextTile("مقصد", d.destination, { onChange(d.copy(destination = it.take(60))) }, Modifier.weight(1f).testTag("entry-destination"))
    }
    if (more) {
        var open by remember { mutableStateOf(moreOpen) }
        TextButton(onClick = { open = !open }, modifier = Modifier.testTag("entry-more")) {
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null); Spacer(Modifier.width(4.dp))
            Text(if (open) "جزئیات کمتر" else "جزئیات بیشتر: شماره درخواست، عوارضی، سرنشین")
        }
        if (open) {
            R11TextTile("شماره درخواست", d.requestNumber, { onChange(d.copy(requestNumber = it.take(20))) }, Modifier.testTag("entry-request"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumTile("تعداد عوارضی", d.tollCount, "entry-toll", Modifier.weight(1f)) { onChange(d.copy(tollCount = it)) }
                R11TextTile("سرنشین", d.passengers, { onChange(d.copy(passengers = it.take(80))) }, Modifier.weight(1f).testTag("entry-passengers"))
            }
        }
    }
}

/* ------------------------------------------------------- 1. compact form */

@Composable
private fun CompactEntry(env: EntryEnv, initialDate: String, save: Save, cancel: () -> Unit) {
    var d by remember { mutableStateOf(ServiceDraft(initialDate)) }
    EntryPage(env, listOf(d), save, cancel) { DraftForm(env, d, { d = it }) }
}

/* --------------------------------------------------------- 2. my templates */

private fun ServicePreset.toDraft(env: EntryEnv, date: String) = ServiceDraft(
    date = date, manualType = type.takeIf { it.isNotBlank() }?.let { ServiceTypeDetector.manualOverride(ServiceType.fromWire(it), startTime, "", env.holiday(date)) },
    startTime = startTime, endTime = endTime, hours = if (hours > 0) PersianInput.display(hours.toBigDecimal()) else "",
    km = if (km > 0) PersianInput.display(km.toBigDecimal()) else "", origin = origin, destination = destination, passengers = passengers,
    tollCount = if (tollCount > 0) tollCount.toString() else "", carType = carType,
)

private fun ServiceEntity.toPreset(name: String) = ServicePreset(
    id = java.util.UUID.randomUUID().toString(), name = name, type = type, carType = carType, origin = origin, destination = destination,
    passengers = passengers, km = km, hours = hours, startTime = startTime, endTime = endTime, tollCount = tollCount,
)

private fun routeOf(origin: String, destination: String) = listOf(origin, destination).filter { it.isNotBlank() }.joinToString(" ← ")

@Composable
private fun TemplatesEntry(env: EntryEnv, initialDate: String, save: Save, cancel: () -> Unit) {
    val repository = env.repository
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)
    val presets = remember(settings.servicePresetsJson) { ServicePresets.parse(settings.servicePresetsJson) }
    val last by remember(repository) { repository.services().map { it.firstOrNull() } }.collectAsState(initial = null)
    var picked by remember { mutableStateOf<Pair<String, ServiceDraft>?>(null) }
    val p = picked
    BackHandler(enabled = p != null) { picked = null }
    if (p != null) EntryPage(env, listOf(p.second), save, onCancel = { picked = null }) {
        Text("ثبت با «${p.first}»", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint("مقادیر قالب پر شده‌اند؛ اگر لازم است تغییر دهید و ثبت کنید.")
        DraftForm(env, p.second, { picked = p.first to it })
    } else EntryPage(env, null, save, cancel) {
        last?.let { s ->
            R11Row("مثل آخرین سرویس", Icons.Outlined.History, Tone.SECONDARY, Modifier.testTag("entry-template-last"),
                subtitle = listOf(ServiceType.fromWire(s.type).label, routeOf(s.origin, s.destination)).filter { it.isNotBlank() }.joinToString(" · "),
                onClick = { picked = "آخرین سرویس" to s.toPreset("").toDraft(env, initialDate) })
        }
        R11SectionLabel("قالب‌های من", hint = "${fa(presets.size.toString())} از ۸")
        if (presets.isEmpty()) Hint("هنوز قالبی ندارید. آخرین سرویس را قالب کنید، یا در «یک‌صفحه‌ای کامل» › ابزارها قالب بسازید.")
        presets.take(8).forEach { pr ->
            R11Row(pr.name, Icons.Outlined.Bookmark, Tone.PRIMARY, Modifier.testTag("entry-template-${pr.id}"),
                subtitle = routeOf(pr.origin, pr.destination).ifBlank { null }, onClick = { picked = pr.name to pr.toDraft(env, initialDate) },
                trailing = {
                    IconButton(onClick = { repository.updateSettings { it.copy(servicePresetsJson = ServicePresets.encode(presets - pr)) } }) {
                        Icon(Icons.Outlined.DeleteOutline, "حذف قالب ${pr.name}")
                    }
                })
        }
        val s = last
        if (s != null && presets.size < 8) R11WideButton("آخرین سرویس را قالب کن", Icons.Outlined.BookmarkAdd, onClick = {
            val name = routeOf(s.origin, s.destination).ifBlank { ServiceType.fromWire(s.type).label }
            repository.updateSettings { it.copy(servicePresetsJson = ServicePresets.encode(presets + s.toPreset(name))) }
        }, modifier = Modifier.testTag("entry-template-add"))
    }
}

/* ----------------------------------------------------- 3. live start / end */

/** The running service lives in its own small preferences file; nothing in the database changes until «ثبت». */
object LiveServices {
    private fun prefs(c: Context) = c.getSharedPreferences("khodroyar_live_service", Context.MODE_PRIVATE)
    fun get(c: Context): LiveService? = LiveService.decode(prefs(c).getString("live", null))
    fun start(c: Context, s: LiveService): Boolean {
        prefs(c).edit().putString("live", s.encode()).apply()
        return Notifications.postLiveService(c, s.startTime)
    }
    fun clear(c: Context) {
        prefs(c).edit().remove("live").apply()
        Notifications.cancelLiveService(c)
    }
}

@Composable
private fun LiveEntry(env: EntryEnv, save: Save, cancel: () -> Unit) {
    val context = LocalContext.current
    val toast = LocalToast.current
    var live by remember { mutableStateOf(LiveServices.get(context)) }
    var finish by remember { mutableStateOf<ServiceDraft?>(null) }
    val l = live
    val f = finish
    BackHandler(enabled = f != null) { finish = null }
    if (f != null) EntryPage(env, listOf(f), save, onCancel = { finish = null }, after = { LiveServices.clear(context) }) {
        Text("پایان سرویس", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint("ساعت شروع و پایان ثبت شد. ساعت کارکرد را خودتان وارد کنید و بقیه را کامل کنید.")
        DraftForm(env, f, { finish = it })
    } else EntryPage(env, null, save, cancel) {
        R11Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ShapeIcon(if (l == null) Icons.Outlined.PlayArrow else Icons.Outlined.Timer, tone = if (l == null) Tone.PRIMARY else Tone.POSITIVE, size = 64.dp)
                Text(if (l == null) "هنگام شروع سرویس دکمه را بزنید" else "سرویس در جریان است",
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(if (l == null) "ساعت شروع ثبت می‌شود و تا پایان سرویس یک اعلان بی‌صدا می‌ماند."
                    else "شروع: ${fa(l.startTime)} · ${fa(l.date)}", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (l == null) Button(onClick = {
                    val s = LiveService(Jalali.todayString(), nowTime())
                    if (!LiveServices.start(context, s)) toast.show("اعلان‌ها خاموش است؛ سرویس داخل برنامه در جریان می‌ماند")
                    live = s
                }, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("entry-live-start"), shape = RoundedCornerShape(50)) {
                    Text("شروع سرویس", fontWeight = FontWeight.Bold)
                } else {
                    Button(onClick = { finish = ServiceDraft(l.date, startTime = l.startTime, endTime = nowTime()) },
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("entry-live-end"), shape = RoundedCornerShape(50)) {
                        Text("پایان سرویس", fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { LiveServices.clear(context); live = null }, Modifier.testTag("entry-live-cancel")) { Text("لغو این سرویس") }
                }
            }
        }
    }
}

/* -------------------------------------------------------- 4. big keypad */

private val keypadSteps = listOf("تاریخ و نوع سرویس", "ساعت شروع", "ساعت پایان", "ساعت کارکرد", "کیلومتر", "مسیر و ثبت")

@Composable
private fun KeypadEntry(env: EntryEnv, initialDate: String, save: Save, cancel: () -> Unit) {
    val toast = LocalToast.current
    var d by remember { mutableStateOf(ServiceDraft(initialDate)) }
    var step by remember { mutableStateOf(0) }
    fun fieldOf(s: Int) = when (s) { 1 -> d.startTime.replace(":", ""); 2 -> d.endTime.replace(":", ""); 3 -> d.hours; 4 -> d.km; else -> "" }
    var buf by remember(step) { mutableStateOf(fieldOf(step)) }
    val isTime = step == 1 || step == 2
    fun commit(value: String): Boolean {
        val v = if (isTime && value.isNotEmpty()) KeypadInput.time(value) ?: run { toast.show("ساعت معتبر نیست"); return false } else value.trimEnd('.')
        d = when (step) { 1 -> d.copy(startTime = v); 2 -> d.copy(endTime = v); 3 -> d.copy(hours = v); else -> d.copy(km = v) }
        return true
    }
    BackHandler(enabled = step > 0) { step-- }
    EntryPage(env, if (step == 5) listOf(d) else null, save, onCancel = { if (step > 0) step-- else cancel() }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            keypadSteps.indices.forEach { k ->
                Surface(Modifier.weight(1f).height(6.dp), shape = RoundedCornerShape(3.dp),
                    color = if (k <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest) {}
            }
        }
        Text("گام ${fa((step + 1).toString())} از ۶: ${keypadSteps[step]}", style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold, modifier = Modifier.testTag("entry-keypad-title"))
        when (step) {
            0 -> {
                R11DateChips(d.date, { d = d.copy(date = it) }, tagPrefix = "entry-date", isHoliday = env::holiday)
                TypeChips(env, d) { d = it }
                Button(onClick = { step = 1 }, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("entry-keypad-next"), shape = RoundedCornerShape(50)) {
                    Text("بعدی", fontWeight = FontWeight.Bold)
                }
            }
            5 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    R11TextTile("مبدأ", d.origin, { d = d.copy(origin = it.take(60)) }, Modifier.weight(1f).testTag("entry-origin"))
                    R11TextTile("مقصد", d.destination, { d = d.copy(destination = it.take(60)) }, Modifier.weight(1f).testTag("entry-destination"))
                }
                R11Card(Modifier.fillMaxWidth()) {
                    listOf("تاریخ" to d.date, "نوع" to env.typeOf(d).label, "شروع" to d.startTime, "پایان" to d.endTime,
                        "ساعت کارکرد" to d.hours, "کیلومتر" to d.km).forEachIndexed { i, (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            TextButton(onClick = { step = if (i < 2) 0 else i - 1 }, contentPadding = PaddingValues(0.dp)) { Text(k) }
                            Spacer(Modifier.weight(1f))
                            Text(fa(v.ifBlank { "—" }), fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterVertically))
                        }
                    }
                }
            }
            else -> {
                val shown = if (isTime) (KeypadInput.time(buf) ?: buf) else buf
                Text(fa(shown.ifEmpty { "—" }) + if (step == 3) " ساعت" else if (step == 4) " کیلومتر" else "",
                    Modifier.fillMaxWidth().testTag("entry-keypad-value"), style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (isTime) Hint("مثلاً ۷۳۰ یعنی ۷:۳۰ و ۱۷ یعنی ۱۷:۰۰")
                Keypad(decimal = !isTime) { k -> buf = KeypadInput.press(buf, k, decimal = !isTime, max = if (isTime) 4 else 7) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { if (commit("")) step++ }, Modifier.weight(1f).heightIn(min = 52.dp), shape = RoundedCornerShape(50)) { Text("رد شدن") }
                    Button(onClick = { if (commit(buf)) step++ }, Modifier.weight(1f).heightIn(min = 52.dp).testTag("entry-keypad-next"), shape = RoundedCornerShape(50)) {
                        Text("بعدی", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun Keypad(decimal: Boolean, onKey: (Char) -> Unit) {
    // Phone keypads read left-to-right in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("123", "456", "789", ".0⌫").forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { k ->
                        FilledTonalButton(onClick = { onKey(k) }, enabled = k != '.' || decimal,
                            modifier = Modifier.weight(1f).height(60.dp).testTag("key-$k"), shape = RoundedCornerShape(18.dp)) {
                            Text(if (k == '.') "٫" else fa(k.toString()), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

/* --------------------------------------------------------- 5. sentence form */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SentenceEntry(env: EntryEnv, initialDate: String, save: Save, cancel: () -> Unit) {
    var d by remember { mutableStateOf(ServiceDraft(initialDate)) }
    var edit by remember { mutableStateOf<String?>(null) }
    val today = remember { Jalali.todayString() }
    EntryPage(env, listOf(d), save, cancel) {
        Hint("روی هر بخش رنگی بزنید تا تغییرش دهید.")
        R11Card(Modifier.fillMaxWidth()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                val w: @Composable (String) -> Unit = { SentenceWord(it) }
                val t: @Composable (String, String, Boolean) -> Unit = { key, text, filled -> SentenceToken(key, text, filled) { edit = key } }
                val day = Jalali.parse(d.date)?.let { "${it.day} ${Jalali.monthName(it.month)}" } ?: d.date
                t("date", if (d.date == today) "امروز، $day" else day, true)
                w("یک سرویس"); t("type", env.typeOf(d).label + if (d.manualType == null) " (خودکار)" else "", true)
                w("از ساعت"); t("start", d.startTime.ifBlank { "شروع" }, d.startTime.isNotBlank())
                w("تا"); t("end", d.endTime.ifBlank { "پایان" }, d.endTime.isNotBlank()); w("،")
                w("به مدت"); t("hours", "${d.hours.ifBlank { "؟" }} ساعت", d.hours.isNotBlank())
                w("و"); t("km", "${d.km.ifBlank { "؟" }} کیلومتر", d.km.isNotBlank()); w("،")
                w("از"); t("origin", d.origin.ifBlank { "مبدأ" }, d.origin.isNotBlank())
                w("به"); t("destination", d.destination.ifBlank { "مقصد" }, d.destination.isNotBlank()); w(".")
            }
        }
        Hint("ساعت کارکرد را خودتان وارد می‌کنید؛ از ساعت شروع و پایان حساب نمی‌شود.")
    }
    when (val key = edit) {
        null -> Unit
        "date" -> JalaliDatePickerDialog(initial = d.date, isHoliday = env::holiday, onDismiss = { edit = null }) { d = d.copy(date = it); edit = null }
        "type" -> AlertDialog(onDismissRequest = { edit = null }, confirmButton = { TextButton(onClick = { edit = null }) { Text("بستن") } },
            title = { Text("نوع سرویس") }, text = { Column { TypeChips(env, d) { d = it; edit = null } } })
        else -> {
            val (title, initial) = when (key) {
                "start" -> "ساعت شروع (مثلاً ۷:۳۰)" to d.startTime; "end" -> "ساعت پایان (مثلاً ۱۷:۰۰)" to d.endTime
                "hours" -> "ساعت کارکرد" to d.hours; "km" -> "کیلومتر" to d.km
                "origin" -> "مبدأ" to d.origin; else -> "مقصد" to d.destination
            }
            var text by remember(key) { mutableStateOf(initial) }
            val numeric = key in setOf("start", "end", "hours", "km")
            AlertDialog(onDismissRequest = { edit = null }, title = { Text(title) },
                text = {
                    OutlinedTextField(text, { text = it.take(60) }, Modifier.fillMaxWidth().testTag("sentence-input"), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text))
                },
                confirmButton = { TextButton(onClick = {
                    val v = PersianInput.latin(text).trim()
                    val time = if (v.isEmpty() || ':' in v) v else KeypadInput.time(v) ?: v
                    d = when (key) {
                        "start" -> d.copy(startTime = time); "end" -> d.copy(endTime = time); "hours" -> d.copy(hours = v)
                        "km" -> d.copy(km = v); "origin" -> d.copy(origin = text.trim()); else -> d.copy(destination = text.trim())
                    }
                    edit = null
                }, modifier = Modifier.testTag("sentence-confirm")) { Text("تأیید") } },
                dismissButton = { TextButton(onClick = { edit = null }) { Text("انصراف") } })
        }
    }
}

@Composable
private fun SentenceWord(s: String) = Text(s, style = MaterialTheme.typography.titleMedium)

@Composable
private fun SentenceToken(key: String, text: String, filled: Boolean, onClick: () -> Unit) = Surface(onClick = onClick, shape = RoundedCornerShape(10.dp),
    color = if (filled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
    border = if (filled) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.testTag("sentence-$key")) {
    Text(fa(text), Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

/* ------------------------------------------------- 6. several calendar days */

@Composable
private fun MultiDayEntry(env: EntryEnv, initialDate: String, save: Save, cancel: () -> Unit) {
    val start = remember { Jalali.parse(initialDate) ?: Jalali.parse(Jalali.todayString())!! }
    var ym by remember { mutableStateOf(start.year to start.month) }
    var picked by remember { mutableStateOf(setOf(initialDate)) }
    var d by remember { mutableStateOf(ServiceDraft(initialDate)) }
    val existing by remember(env.repository) { env.repository.services().map { l -> l.mapTo(HashSet()) { it.date } } }
        .collectAsState(initial = emptySet())
    val days = MultiDayPlan.days(picked)
    val conflicts = MultiDayPlan.conflicts(picked, existing)
    val base = d.copy(date = days.firstOrNull() ?: initialDate)
    EntryPage(env, days.map { d.copy(date = it) }, save, cancel, saveLabel = "ثبت ${fa(days.size.toString())} سرویس",
        caption = "${fa(days.size.toString())} روز · جمع درآمد") {
        R11Card(Modifier.fillMaxWidth().testTag("entry-multiday-grid")) {
            val (y, m) = ym
            MonthNavigator(y, m, onPrevious = { ym = if (m == 1) (y - 1) to 12 else y to (m - 1) },
                onNext = { ym = if (m == 12) (y + 1) to 1 else y to (m + 1) })
            JalaliMonthGrid(y, m, selected = null, hasData = { it in existing }, isHoliday = env::holiday, isSelected = { it in picked }) { day ->
                picked = when {
                    day in picked -> picked - day
                    picked.size >= MultiDayPlan.MAX_DAYS -> picked
                    else -> picked + day
                }
            }
        }
        Text("${fa(days.size.toString())} روز انتخاب شد — برای هر روز یک سرویس جدا ثبت می‌شود.", fontWeight = FontWeight.Bold)
        if (conflicts.isNotEmpty()) Text("این روزها از قبل سرویس دارند: " + conflicts.joinToString("، ") { fa(it) },
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("entry-multiday-conflicts"))
        Hint("نوع «خودکار» برای هر روز جدا تشخیص داده می‌شود (مثلاً روز تعطیل).")
        DraftForm(env, base, { d = it }, showDate = false)
    }
}

/* ------------------------------------------------------- 7. from pasted text */

@Composable
private fun FromTextEntry(env: EntryEnv, initialDate: String, save: Save, cancel: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var parsed by remember { mutableStateOf<ServiceDraft?>(null) }
    val p = parsed
    BackHandler(enabled = p != null) { parsed = null }
    if (p != null) EntryPage(env, listOf(p), save, onCancel = { parsed = null }) {
        Text("بررسی و تأیید", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint("این‌ها از متن خوانده شد. هر چیزی را که درست نیست اصلاح کنید؛ خالی‌ها را هم می‌توانید پر کنید.")
        DraftForm(env, p, { parsed = it }, moreOpen = true)
    } else EntryPage(env, null, save, cancel) {
        Hint("متن پیامک، پیام یا یادداشت سرویس را اینجا بچسبانید. متن فقط روی همین گوشی خوانده می‌شود و جایی فرستاده نمی‌شود.")
        OutlinedTextField(text, { text = it.take(2000) }, Modifier.fillMaxWidth().heightIn(min = 170.dp).testTag("entry-text-input"),
            minLines = 6, shape = RoundedCornerShape(16.dp),
            placeholder = { Text("مثلاً: درخواست ۴۵۸۷، از ۷:۳۰ تا ۱۶:۱۵، مبدأ: مبارکه، مقصد: اصفهان، ۸۵ کیلومتر، کارکرد ۸") })
        Button(onClick = { parsed = ServiceTextParser.parse(text, initialDate) }, enabled = text.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("entry-text-parse"), shape = RoundedCornerShape(50)) {
            Icon(Icons.Outlined.AutoAwesome, null); Spacer(Modifier.width(6.dp)); Text("خواندن متن", fontWeight = FontWeight.Bold)
        }
    }
}
