package com.khodroyar.app.ui.screens

import com.khodroyar.app.core.records.RecordKey
import com.khodroyar.app.core.records.RecordKind
import com.khodroyar.app.core.records.RecordDetails
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.CarType
import com.khodroyar.app.core.rates.FuelType
import com.khodroyar.app.core.rates.RatesByYear
import com.khodroyar.app.data.db.FuelEntity
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import kotlinx.coroutines.launch

/**
 * Fuel. Behaviour unchanged: pick the fuel type, type the litres, and the amount is
 * computed live from the rate configured for that type in that Jalali year
 * (`litres × rate`). The amount is never typed by hand.
 *
 * The entry form moved out of a bottom sheet into a full-screen panel, and the fuel
 * type / vehicle pickers are inline cards.
 */
@Composable
fun FuelScreen(
    repository: AppRepository,
    /** Opened from a calendar day: go straight to the entry form with this date. */
    quickDate: String? = null,
    onQuickDone: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    var year by remember { mutableStateOf(Jalali.currentYear()) }
    val fuels by remember { repository.recentFuels(7) }.collectAsState(initial = emptyList())
    val cost by remember(year) { repository.fuelCost("$year/") }.collectAsState(initial = 0.0)
    val liters by remember(year) { repository.fuelLiters("$year/") }.collectAsState(initial = 0.0)
    val yearTotals by remember(year) { repository.serviceTotals("$year/") }.collectAsState(initial = com.khodroyar.app.data.db.ServiceTotals())
    val monthRows by remember(year) { repository.fuelMonths(year) }.collectAsState(initial = emptyList())
    val allServices by remember { repository.services() }.collectAsState(initial = emptyList())
    val pages = remember(year, monthRows) { com.khodroyar.app.core.records.MonthBook.pages(year, monthRows) }
    // Kilometres per month of this year, from the same service records the reports use.
    val monthKm = remember(allServices, year) {
        val byMonth = DoubleArray(12)
        allServices.forEach { s -> if (s.date.startsWith("$year/")) s.date.substring(5, 7).toIntOrNull()?.takeIf { it in 1..12 }?.let { byMonth[it - 1] += s.km } }
        byMonth.toList()
    }
    val consumption = if (yearTotals.totalKm > 0) liters * 100.0 / yearTotals.totalKm else 0.0
    // Monthly L/100 km for the sparkline: months that have both fuel and kilometres.
    val monthly = remember(pages, monthKm) {
        pages.mapNotNull { p -> val km = monthKm[p.month - 1]; if (p.liters > 0 && km > 0) p.month to p.liters * 100.0 / km else null }
    }
    val activeMonths = pages.count { it.count > 0 }
    val fillCount = pages.sumOf { it.count }
    var metric by rememberSaveable { mutableStateOf(0) } // 0 cost, 1 litres, 2 count
    val currentMonth = Jalali.today().month
    var selectedMonth by remember(year, pages) {
        mutableStateOf(if (year == Jalali.currentYear() && pages[currentMonth - 1].count > 0) currentMonth else pages.lastOrNull { it.count > 0 }?.month)
    }
    var showForm by remember { mutableStateOf(quickDate != null) }
    var editingFuel by remember { mutableStateOf<FuelEntity?>(null) }
    var details by remember { mutableStateOf<RecordKey?>(null) }
    val listState = rememberLazyListState()

    if (showForm || editingFuel != null) {
        val existing = editingFuel
        FuelForm(repository, quickDate, existing = existing) {
            showForm = false
            editingFuel = null
            if (quickDate != null) onQuickDone()
        }
        return
    }

    var yearMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    val yearLabel = tr("انتخاب سال", "Choose year")
    val moreLabel = tr("گزینه‌های بیشتر", "More options")
    ToolHeader(
        subtitle = if (fillCount > 0) "$year  |  ${money(fillCount)} سوخت‌گیری در ${money(activeMonths)} ماه" else "$year",
    ) {
        Box {
            IconButton(onClick = { yearMenu = true }, modifier = Modifier.testTag("fuel-year-menu")) { Icon(Icons.Outlined.CalendarMonth, yearLabel) }
            DropdownMenu(expanded = yearMenu, onDismissRequest = { yearMenu = false }) {
                (Jalali.currentYear() downTo Jalali.currentYear() - 4).forEach { y ->
                    DropdownMenuItem(text = { Text("$y", fontWeight = if (y == year) FontWeight.Bold else FontWeight.Normal) },
                        leadingIcon = if (y == year) { { Icon(Icons.Outlined.Check, null) } } else null,
                        onClick = { year = y; yearMenu = false })
                }
            }
        }
        Box {
            IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, moreLabel) }
            DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                DropdownMenuItem(text = { Text("دفترچهٔ ماه‌به‌ماه") }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.MenuBook, null) },
                    onClick = { moreMenu = false; scope.launch { listState.animateScrollToItem(4) } })
                DropdownMenuItem(text = { Text("ثبت سوخت") }, leadingIcon = { Icon(Icons.Outlined.Add, null) },
                    onClick = { moreMenu = false; showForm = true })
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("fuel-list"),
            state = listState,
            contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            /* -------------------------------------------- hero + two KPI tiles (B-05) */
            item(key = "fuel-top") {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val hero = heroColors()
                    GradientCard(brush = com.khodroyar.app.ui.theme.heroBrush(), contentPadding = 16.dp,
                        modifier = Modifier.weight(1.05f).fillMaxHeight().testTag("fuel-consumption")) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.WaterDrop, null, Modifier.size(18.dp), tint = hero.muted)
                            Text(tr("مصرف میانگین", "Average consumption"), color = hero.muted, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                        Text(if (consumption > 0) String.format(java.util.Locale.US, "%.1f", consumption) else "—", color = hero.text,
                            style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp, lineHeight = 50.sp), fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 6.dp), maxLines = 1)
                        Text("لیتر در ۱۰۰ کیلومتر", color = hero.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        if (monthly.size >= 2) Sparkline(monthly.takeLast(6).map { it.second }, hero.accent, Modifier.fillMaxWidth().height(38.dp).padding(top = 8.dp))
                        if (monthly.size >= 2) {
                            val lastV = monthly.last().second; val prev = monthly[monthly.size - 2]
                            val diff = lastV - prev.second
                            Surface(shape = RoundedCornerShape(50), color = hero.accent.copy(alpha = 0.14f), contentColor = hero.accent,
                                modifier = Modifier.padding(top = 8.dp)) {
                                Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(if (diff <= 0) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward, null, Modifier.size(14.dp))
                                    Text("${String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(diff))} ${if (diff <= 0) "کمتر" else "بیشتر"} از ${Jalali.monthName(prev.first)}",
                                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        KpiTile(tr("هزینهٔ سال", "Year cost"), amount(cost), "تومان", Icons.Outlined.Payments,
                            Modifier.fillMaxWidth().testTag("fuel-year-cost"), tone = Tone.PRIMARY, shape = ExpressiveShapes.Cookie9)
                        KpiTile(tr("حجم سال", "Year volume"), money(liters),
                            "لیتر" + if (activeMonths > 0) "  |  میانگین ماه ${amount(cost / activeMonths)}" else "",
                            Icons.Outlined.LocalGasStation, Modifier.fillMaxWidth().testTag("fuel-year-liters"), tone = Tone.POSITIVE, shape = ExpressiveShapes.Cookie6)
                    }
                }
            }

            /* ------------------------------------------------------ monthly trend */
            item(key = "fuel-trend") {
                PaperCard(Modifier.testTag("fuel-trend"), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("روند ماهانه", "Monthly trend"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        PillTabs(listOf(0, 1, 2), metric, { listOf("هزینه", "لیتر", "دفعات")[it] }, { metric = it })
                    }
                    val values = pages.map { p -> when (metric) { 0 -> p.total; 1 -> p.liters; else -> p.count.toDouble() } }
                    val sel = selectedMonth?.let { pages.getOrNull(it - 1) }
                    MonthBars(
                        values = values, selected = selectedMonth, onSelect = { selectedMonth = it },
                        tooltip = sel?.let { "${Jalali.monthName(it.month)}  |  ${amount(it.total)}  |  ${money(it.liters)} لیتر  |  ${money(it.count)} بار" },
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }

            /* ------------------------------------------------------ latest fill-ups */
            item(key = "fuel-recent-title") {
                SectionRow(tr("آخرین سوخت‌گیری‌ها", "Latest fill-ups"), action = tr("همه", "All"),
                    onAction = { scope.launch { listState.animateScrollToItem(4) } })
            }
            item(key = "fuel-recent") {
                if (fuels.isEmpty()) EmptyState(tr("هنوز سوختی ثبت نشده است", "No fuel recorded yet"), icon = Icons.Outlined.LocalGasStation)
                else PaperCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    fuels.take(3).forEachIndexed { index, fuel ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth().clickable { details = RecordKey(RecordKind.FUEL, fuel.id) }.padding(vertical = 10.dp)
                            .testTag("fuel-recent-${fuel.id}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ShapeIcon(Icons.Outlined.LocalGasStation, tone = Tone.POSITIVE, shape = ExpressiveShapes.Cookie6, size = 40.dp)
                            Column(Modifier.weight(1f)) {
                                Text("${money(fuel.liters)} لیتر  |  ${FuelType.fromWire(fuel.type).label}", style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOf(shortDayLabel(fuel.date), fuel.station, if (fuel.km > 0) "${money(fuel.km)} کم" else "")
                                    .filter { it.isNotBlank() }.joinToString("  |  "), style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            NegativeAmount(fuel.total)
                        }
                    }
                }
            }

            /* --------------------------------- month-by-month booklet (full history) */
            item(key = "fuel-book") {
                MonthBookBrowser(
                    kind = RecordKind.FUEL,
                    year = year,
                    onYearChange = { year = it },
                    months = repository::fuelMonths,
                    totalLabel = tr("هزینهٔ سوخت", "Fuel cost"),
                    showLiters = true,
                    tagPrefix = "fuel",
                ) { prefix ->
                    val monthFuels by remember(prefix) { repository.fuels(prefix) }.collectAsState(initial = null)
                    val list = monthFuels
                    when {
                        list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        list.isEmpty() -> MonthEmpty(tr("در این ماه سوختی ثبت نشده است.", "No fuel recorded this month."))
                        else -> list.forEach { fuel ->
                            RecordListRow(
                                kind = RecordKind.FUEL,
                                title = "${money(fuel.liters)} لیتر · ${FuelType.fromWire(fuel.type).label}",
                                subtitle = listOf(RecordDetails.weekdayDate(fuel.date), fuel.station).filter { it.isNotBlank() }.joinToString(" · "),
                                amountText = amount(fuel.total),
                                onClick = { details = RecordKey(RecordKind.FUEL, fuel.id) },
                                modifier = Modifier.testTag("fuel-row-${fuel.id}"),
                            )
                        }
                    }
                }
            }
        }
        RoundFab(tr("ثبت سوخت", "Add fuel"), Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("fuel-add")) { showForm = true }
    }

    details?.let { key ->
        val goneText = tr("این رکورد دیگر وجود ندارد", "This record no longer exists")
        RecordDetailsPage(
            repository = repository,
            key = key,
            onDismiss = { details = null },
            onEdit = {
                scope.launch {
                    // Edit always loads the stored row by id, so the form updates that row.
                    val row = repository.fuelById(key.id)
                    if (row == null) toast.show(goneText)
                    else { details = null; editingFuel = row }
                }
            },
        )
    }
}

@Composable
private fun FuelForm(repository: AppRepository, initialDate: String?, existing: FuelEntity? = null, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val ratesByYear by repository.ratesByYear.collectAsState(initial = RatesByYear.empty())

    var date by remember { mutableStateOf(existing?.date ?: initialDate ?: Jalali.todayString()) }
    // 6.8.0: a pinned fuel type (5-second hold on its tile) is the starting type of every new entry.
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)
    val pinnedFuel = settings.defaultFuelType.takeIf { it.isNotBlank() }?.let(FuelType::fromWire)
    var fuelType by remember { mutableStateOf(existing?.let { FuelType.fromWire(it.type) } ?: pinnedFuel ?: FuelType.GOV) }
    var fuelTouched by remember { mutableStateOf(existing != null) }
    LaunchedEffect(pinnedFuel) { if (!fuelTouched && pinnedFuel != null) fuelType = pinnedFuel }
    var carType by remember { mutableStateOf(existing?.let { CarType.fromWire(it.carType) } ?: CarType.SOREN) }
    var litersText by remember { mutableStateOf(existing?.liters?.let { it.trimNumber().digitsOnly() } ?: "") }
    var kmText by remember { mutableStateOf(existing?.km?.takeIf { it > 0 }?.trimNumber()?.digitsOnly().orEmpty()) }
    var station by remember { mutableStateOf(existing?.station.orEmpty()) }

    val year = Jalali.parse(date)?.year ?: Jalali.currentYear()
    val rates = remember(ratesByYear, year) { ratesByYear.forYear(year) }
    LaunchedEffect(rates.defaultCarType, existing?.id) { if (existing == null) carType = rates.defaultCarType }

    val rate = if (existing != null && existing.date == date && existing.type == fuelType.wire && existing.liters > 0.0)
        existing.total / existing.liters else rates.fuelPriceFor(fuelType)
    val litersValue = litersText.asDouble()
    val total = litersValue * rate

    val recent by remember { repository.recentFuels(60) }.collectAsState(initial = emptyList())
    // The previous fill with an odometer reading (before this date, never this record) → «سوخت‌گیری قبلی».
    val previous = remember(recent, date, existing?.id) {
        recent.filter { it.id != existing?.id && it.km > 0 && it.date <= date }.maxByOrNull { it.date }
    }
    val stations = remember(recent) { recent.map { it.station.trim() }.filter { it.isNotBlank() }.distinct().take(3) }

    fun save() {
        if (litersValue <= 0.0) { toast.show("مقدار لیتر را وارد کنید"); return }
        scope.launch {
            if (existing == null) {
                repository.addFuel(date, fuelType.wire, litersValue, total, carType.wire, kmText.asDouble(), station.trim().take(80))
                toast.show("سوخت ثبت شد · ${money(total)} تومان")
            } else {
                repository.updateFuel(existing.copy(date = date, type = fuelType.wire, liters = litersValue, total = total, carType = carType.wire, km = kmText.asDouble(), station = station.trim().take(80)))
                toast.show("رکورد سوخت ویرایش شد · ${money(total)} تومان")
            }
            onClose()
        }
    }

    // 6.6.0 (round 11 boards 14–15): car segment, three fuel tiles with the litre rate, big litres with quick chips,
    // date chips, odometer with the previous fill, station with recent chips, the computed-amount hero, summary bar.
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .clearFocusOnTap()
                .padding(horizontal = AppDimens.screenPadding)
                .padding(top = AppDimens.gutter, bottom = AppDimens.gutter)
                .testTag("fuel-form"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            R11CarSegment(carType, { carType = it }, tagPrefix = "fuel-car")
            R11SectionLabel("نوع سوخت", icon = Icons.Outlined.LocalGasStation,
                hint = if (pinnedFuel != null) "پیش‌فرض: ${pinnedFuel.label} · نرخ $year" else "نرخ $year · ۵ ثانیه نگه دارید = پیش‌فرض")
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FuelType.entries.forEach { t ->
                    val tone = when (t) { FuelType.GOV -> Tone.PRIMARY; FuelType.SEMI -> Tone.WARNING; FuelType.FREE -> Tone.ERROR }
                    R11ChoiceTile(t.label, Icons.Outlined.LocalGasStation, tone, t == fuelType,
                        Modifier.weight(1f).fillMaxHeight().holdToPin { scope.launch { toast.show(toggleDefaultFuel(repository, t)) } }
                            .testTag("fuel-type-${t.wire}"),
                        sub = "${money(rates.fuelPriceFor(t))} / لیتر", pinned = pinnedFuel == t) { fuelType = t; fuelTouched = true }
                }
            }
            R11SectionLabel("مقدار", icon = Icons.Outlined.WaterDrop)
            R11BigField("لیتر", litersText, { litersText = it }, Modifier.testTag("fuel-liters"), suffix = "لیتر", grouped = false, imeAction = ImeAction.Done)
            R11ChipRow {
                listOf(10, 20, 30, 40).forEach { l ->
                    R11Chip("${money(l)} لیتر", litersValue == l.toDouble(), Modifier.testTag("fuel-liters-$l")) { litersText = l.toString() }
                }
            }
            R11SectionLabel("تاریخ", icon = Icons.Outlined.Event)
            R11DateChips(date, { date = it }, tagPrefix = "fuel-date")
            R11SectionLabel("کیلومترشمار", icon = Icons.Outlined.Speed)
            R11BigField("کیلومترشمار", kmText, { kmText = it.digitsOnly() }, Modifier.testTag("fuel-km"), suffix = "کیلومتر", maxDigits = 9)
            if (previous != null) {
                val driven = kmText.asDouble() - previous.km
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.History, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(listOfNotNull("سوخت‌گیری قبلی: ${money(previous.km)}", "${money(driven)} کیلومتر پیموده شده".takeIf { driven > 0 }).joinToString("  |  "),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            R11SectionLabel("جایگاه سوخت", icon = Icons.Outlined.Place, hint = "اختیاری")
            R11TextTile("جایگاه", station, { station = it.take(80) }, Modifier.testTag("fuel-station"))
            if (stations.isNotEmpty()) R11ChipRow("اخیر:") {
                stations.forEach { st -> R11Chip(st, station.trim() == st, icon = Icons.Outlined.History) { station = st } }
            }
            val hero = heroColors()
            R11Hero(Modifier.testTag("fuel-computed")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Calculate, null, Modifier.size(18.dp), tint = hero.muted)
                    Spacer(Modifier.width(6.dp))
                    Text("مبلغ محاسبه‌شده", Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.titleSmall)
                    R11HeroPill("خودکار")
                }
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
                    Text(money(total), color = hero.text, fontWeight = FontWeight.Bold, maxLines = 1,
                        style = MaterialTheme.typography.displaySmall.copy(fontSize = 34.sp, lineHeight = 44.sp))
                    Spacer(Modifier.width(6.dp))
                    Text("تومان", color = hero.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 6.dp))
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = hero.track)
                Row { Text("نرخ ${fuelType.label} (سال $year)", Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.labelLarge)
                    Text("${money(rate)} تومان", color = hero.text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge) }
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = hero.track)
                Row { Text("${money(litersValue)} لیتر × ${money(rate)}", Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.labelLarge)
                    Text("${money(total)} تومان", color = hero.text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge) }
            }
        }
        R11BottomBar(
            caption = if (litersValue > 0) "${tr("مبلغ نهایی", "Final Amount")}  |  ${money(litersValue)} × ${money(rate)}" else tr("مبلغ نهایی", "Final Amount"),
            amountText = money(total),
            onCancel = onClose, onSave = { save() },
            saveLabel = if (existing == null) tr("ذخیره سوخت", "Save Fuel") else tr("ذخیره ویرایش", "Save changes"),
            saveTag = "fuel-save", cancelTag = "fuel-cancel",
        )
    }
}

/**
 * 6.8.0: a 5-second hold pins [type] as the permanent default fuel (or unpins it when it already is).
 * Persisted in settings, so it survives restarts and is included in backups. Returns the toast text.
 */
internal suspend fun toggleDefaultFuel(repository: AppRepository, type: FuelType): String {
    val unpin = repository.settingsNow.defaultFuelType == type.wire
    repository.updateSettings { it.copy(defaultFuelType = if (unpin) "" else type.wire) }
    return if (unpin) "پیش‌فرض سوخت ${type.label} غیرفعال شد" else "${type.label} سوخت پیش‌فرض شد؛ تا غیرفعال‌کردن برای همهٔ ثبت‌ها استفاده می‌شود"
}
