package com.khodroyar.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.khodroyar.app.ui.theme.LocalDarkTheme
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.CarType
import com.khodroyar.app.core.rates.Rates
import com.khodroyar.app.core.rates.RatesByYear
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import kotlinx.coroutines.launch

/**
 * Rate engine settings — the critical screen, and the one the migration flattened.
 *
 * Everything the legacy engine needs is editable here: the three kilometre rates, the
 * hourly rate, three fuel prices, the toll rate, night / dawn percentages, the night
 * and dawn boundaries, the vehicle type and the kilometre intervals. Rates are stored
 * PER JALALI YEAR: editing 1405 cannot change how a 1404 service was priced, and a
 * year without its own row inherits the nearest earlier year.
 *
 * "Save + recalculate" re-prices only the services of the selected year, after
 * showing how many records that is and asking for confirmation.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RatesScreen(repository: AppRepository) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val currentYear = remember { Jalali.currentYear() }
    val ratesByYear by repository.ratesByYear.collectAsState(initial = RatesByYear.empty())

    var year by remember { mutableStateOf(currentYear) }
    val stored = remember(ratesByYear, year) { ratesByYear.forYear(year) }
    val ownYears = remember(ratesByYear) { ratesByYear.years() }
    val inherits = !ownYears.contains(year)

    var dirty by remember { mutableStateOf(false) }
    var nightKm by remember { mutableStateOf("") }
    var holidayKm by remember { mutableStateOf("") }
    var fixedRequestKm by remember { mutableStateOf("") }
    var hourRate by remember { mutableStateOf("") }
    var holidayHourRate by remember { mutableStateOf("") }
    var fuelGov by remember { mutableStateOf("") }
    var fuelSemi by remember { mutableStateOf("") }
    var fuelFree by remember { mutableStateOf("") }
    var toll by remember { mutableStateOf("") }
    var nightPercent by remember { mutableStateOf("") }
    var saharPercent by remember { mutableStateOf("") }
    var nightStart by remember { mutableStateOf("") }
    var saharStart by remember { mutableStateOf("") }
    var saharEnd by remember { mutableStateOf("") }
    var oilInterval by remember { mutableStateOf("") }
    var beltInterval by remember { mutableStateOf("") }
    var sparkInterval by remember { mutableStateOf("") }
    var brakeInterval by remember { mutableStateOf("") }
    var filterInterval by remember { mutableStateOf("") }
    var dailySalary by remember { mutableStateOf("") }
    var leaveAmount by remember { mutableStateOf("") }
    var carType by remember { mutableStateOf(CarType.SOREN) }
    var bonusTypes by remember { mutableStateOf(Rates.DEFAULT.timeBonusServiceTypes.toSet()) }

    var confirmRecalculate by remember { mutableStateOf(false) }
    var affected by remember { mutableStateOf(0) }

    // Reload the form when the year changes or the stored rates change — unless the
    // user has unsaved edits, which must never be silently thrown away.
    LaunchedEffect(year, stored) {
        if (dirty) return@LaunchedEffect
        nightKm = stored.nightKm.trimNumber()
        holidayKm = stored.holidayKm.trimNumber()
        fixedRequestKm = stored.fixedRequestKm.trimNumber()
        hourRate = stored.hour.trimNumber()
        holidayHourRate = stored.holidayHour.trimNumber()
        fuelGov = stored.fuelPriceGov.trimNumber()
        fuelSemi = stored.fuelPriceSemi.trimNumber()
        fuelFree = stored.fuelPriceFree.trimNumber()
        toll = stored.toll.trimNumber()
        nightPercent = stored.nightPercent.trimNumber()
        saharPercent = stored.saharPercent.trimNumber()
        nightStart = stored.nightStartTime
        saharStart = stored.saharStartTime
        saharEnd = stored.saharEndTime
        oilInterval = stored.oilChangeKmInterval.toString()
        beltInterval = stored.timingBeltKmInterval.toString()
        sparkInterval = stored.sparkPlugKmInterval.toString()
        brakeInterval = stored.brakePadKmInterval.toString()
        filterInterval = stored.fuelFilterKmInterval.toString()
        dailySalary = stored.dailySalary.trimNumber()
        leaveAmount = stored.leaveAmount.trimNumber()
        carType = stored.defaultCarType
        bonusTypes = stored.timeBonusServiceTypes.toSet()
    }

    fun build(): Rates = stored.copy(
        nightKm = nightKm.asDouble(),
        holidayKm = holidayKm.asDouble(),
        fixedRequestKm = fixedRequestKm.asDouble(),
        hour = hourRate.asDouble(),
        holidayHour = holidayHourRate.asDouble(),
        fuelPriceGov = fuelGov.asDouble(),
        fuelPriceSemi = fuelSemi.asDouble(),
        fuelPriceFree = fuelFree.asDouble(),
        toll = toll.asDouble(),
        defaultCarType = carType,
        oilChangeKmInterval = oilInterval.asInt(),
        timingBeltKmInterval = beltInterval.asInt(),
        sparkPlugKmInterval = sparkInterval.asInt(),
        brakePadKmInterval = brakeInterval.asInt(),
        fuelFilterKmInterval = filterInterval.asInt(),
        dailySalary = dailySalary.asDouble(),
        leaveAmount = leaveAmount.asDouble(),
        nightPercent = nightPercent.asDouble(),
        saharPercent = saharPercent.asDouble(),
        nightStartTime = nightStart.ifBlank { stored.nightStartTime },
        saharStartTime = saharStart.ifBlank { stored.saharStartTime },
        saharEndTime = saharEnd.ifBlank { stored.saharEndTime },
        // An empty selection would silently disable the whole bonus feature, so the
        // legacy default (night + fixed) is kept as the floor.
        timeBonusServiceTypes = bonusTypes.toList().ifEmpty { Rates.DEFAULT.timeBonusServiceTypes },
    )

    val soon = tr("به‌زودی", "Coming soon")
    ToolHeader(subtitle = "موتور محاسبهٔ درآمد  |  ${if (inherits) "ارث‌بری از سال قبل" else "نرخ اختصاصی"}") {
        IconButton(onClick = { toast.show(soon) }, modifier = Modifier.testTag("rates-history")) {
            Icon(Icons.Outlined.History, tr("تاریخچهٔ نرخ‌ها", "Rate history"))
        }
    }
    var moreOpen by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().testTag("rates-list"),
        contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "years") {
            val years = remember(ownYears, currentYear) {
                (ownYears + listOf(currentYear - 2, currentYear - 1, currentYear, currentYear + 1)).distinct().sorted()
            }
            YearPills(years, year) {
                if (dirty) toast.show("تغییرات ذخیره‌نشده رها شد")
                dirty = false
                year = it
            }
        }

        item(key = "km-title") { RateGroupTitle("نرخ کیلومتر") }
        item(key = "km-night") {
            RateRow("کیلومتر شب", "تومان به ازای هر کیلومتر", nightKm, Icons.Outlined.DarkMode, Tone.PRIMARY, RowPos.FIRST) { nightKm = it; dirty = true }
        }
        item(key = "km-holiday") {
            RateRow("کیلومتر تعطیل", "تومان به ازای هر کیلومتر", holidayKm, Icons.Outlined.BeachAccess, Tone.WARNING, RowPos.MIDDLE) { holidayKm = it; dirty = true }
        }
        item(key = "km-fixed") {
            RateRow("کیلومتر ثابت / درخواستی", "تومان به ازای هر کیلومتر", fixedRequestKm, Icons.Outlined.Route, Tone.POSITIVE, RowPos.LAST) { fixedRequestKm = it; dirty = true }
        }

        item(key = "hour-title") { RateGroupTitle("ساعت و عوارضی") }
        item(key = "hour") {
            RateRow("نرخ هر ساعت", "تومان", hourRate, Icons.Outlined.Schedule, Tone.PRIMARY, RowPos.FIRST) { hourRate = it; dirty = true }
        }
        item(key = "hour-holiday") {
            RateRow("هر ساعت روزهای تعطیل", "تومان", holidayHourRate, Icons.Outlined.EventBusy, Tone.WARNING, RowPos.MIDDLE) { holidayHourRate = it; dirty = true }
        }
        item(key = "toll") {
            RateRow("نرخ هر عوارضی", "تومان", toll, Icons.Outlined.Toll, Tone.POSITIVE, RowPos.LAST) { toll = it; dirty = true }
        }

        /* «حقوق ثابت، مرخصی و سوخت | ۳ نرخ دیگر»: opens the remaining rates and engine settings in place. */
        item(key = "more") {
            LineCard(radius = 22.dp, onClick = { moreOpen = !moreOpen }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).testTag("rates-more")) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShapeIcon(Icons.Outlined.AccountBalanceWallet, tone = Tone.POSITIVE, shape = ExpressiveShapes.Cookie9, size = 44.dp)
                    Column(Modifier.weight(1f)) {
                        Text("حقوق ثابت، مرخصی و سوخت", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text("۳ نرخ دیگر", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(if (moreOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ChevronLeft, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (moreOpen) {
            item(key = "more-salary") {
                SurfaceCard(modifier = Modifier.padding(top = 6.dp)) {
                    MoneyField("نرخ حقوق ثابت", dailySalary, { dailySalary = it; dirty = true }, suffix = "تومان")
                    Spacer(Modifier.height(10.dp))
                    MoneyField("نرخ مرخصی", leaveAmount, { leaveAmount = it; dirty = true }, suffix = "تومان")
                    Spacer(Modifier.height(10.dp))
                    MoneyField("سوخت دولتی", fuelGov, { fuelGov = it; dirty = true }, suffix = "تومان به ازای هر لیتر")
                    Spacer(Modifier.height(10.dp))
                    MoneyField("سوخت نیمه‌آزاد", fuelSemi, { fuelSemi = it; dirty = true }, suffix = "تومان به ازای هر لیتر")
                    Spacer(Modifier.height(10.dp))
                    MoneyField("سوخت آزاد", fuelFree, { fuelFree = it; dirty = true }, suffix = "تومان به ازای هر لیتر")
                }
            }
            item(key = "more-night") {
                SurfaceCard(modifier = Modifier.padding(top = 6.dp)) {
                    Text("افزایش شب و سحر", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NumberField("درصد شب", nightPercent, { nightPercent = it; dirty = true }, Modifier.weight(1f), suffix = "درصد")
                        NumberField("درصد سحر", saharPercent, { saharPercent = it; dirty = true }, Modifier.weight(1f), suffix = "درصد")
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TimeField("شروع شب", nightStart, { nightStart = it; dirty = true }, Modifier.weight(1f))
                        TimeField("شروع سحر", saharStart, { saharStart = it; dirty = true }, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    TimeField("پایان سحر", saharEnd, { saharEnd = it; dirty = true })
                    Spacer(Modifier.height(12.dp))
                    Text("سرویس‌های مشمول افزایش زمانی", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ServiceType.entries.forEach { type ->
                            FilterChip(
                                selected = bonusTypes.contains(type),
                                onClick = {
                                    bonusTypes = if (bonusTypes.contains(type)) bonusTypes - type else bonusTypes + type
                                    dirty = true
                                },
                                label = { Text(type.label) },
                            )
                        }
                    }
                }
            }
            item(key = "more-car") {
                SurfaceCard(modifier = Modifier.padding(top = 6.dp)) {
                    Text("خودرو و دوره‌های نگهداری", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    SegmentedSelector(CarType.entries.toList(), carType, { it.label }, { carType = it; dirty = true })
                    Spacer(Modifier.height(10.dp))
                    MoneyField("دوره تعویض روغن", oilInterval, { oilInterval = it; dirty = true }, suffix = "کیلومتر")
                    Spacer(Modifier.height(10.dp))
                    MoneyField("دوره تسمه تایم", beltInterval, { beltInterval = it; dirty = true }, suffix = "کیلومتر")
                    Spacer(Modifier.height(10.dp))
                    MoneyField("دوره شمع", sparkInterval, { sparkInterval = it; dirty = true }, suffix = "کیلومتر")
                    Spacer(Modifier.height(10.dp))
                    MoneyField("دوره لنت ترمز", brakeInterval, { brakeInterval = it; dirty = true }, suffix = "کیلومتر")
                    Spacer(Modifier.height(10.dp))
                    MoneyField("دوره فیلتر بنزین", filterInterval, { filterInterval = it; dirty = true }, suffix = "کیلومتر")
                }
            }
        }

        /* «پیش‌نمایش محاسبه»: a live example with the rates on screen. */
        item(key = "preview") {
            val sample = 160 * nightKm.asDouble() + 2 * toll.asDouble()
            Surface(Modifier.fillMaxWidth().padding(top = 10.dp).testTag("rates-preview"), shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (LocalDarkTheme.current) 0.35f else 0.55f)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.Calculate, null, tint = MaterialTheme.colorScheme.primary)
                        Text("پیش‌نمایش محاسبه", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("۱۶۰ کم شب + ۲ عوارضی", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(amount(sample), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Text("تغییر نرخ فقط سرویس‌های $year را بازمحاسبه می‌کند و قبل از اعمال تأیید می‌گیرد.",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp))
                }
            }
        }

        item(key = "actions") {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        scope.launch {
                            repository.saveRatesForYear(year, build())
                            dirty = false
                            toast.show("نرخ‌های سال $year ذخیره شد")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.buttonHeight),
                    shape = RoundedCornerShape(50),
                ) { Icon(Icons.Outlined.Save, null); Spacer(Modifier.width(8.dp)); Text("ذخیره نرخ‌های سال $year") }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            affected = repository.countServicesInYear(year)
                            confirmRecalculate = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.buttonHeight),
                    shape = RoundedCornerShape(50),
                ) { Icon(Icons.Outlined.Calculate, null); Spacer(Modifier.width(8.dp)); Text(tr("ذخیره و محاسبه مجدد", "Save & recalculate")) }
            }
        }
    }

    if (confirmRecalculate) {
        ConfirmDialog(
            title = "محاسبه مجدد سال $year",
            message = "$affected سرویس سال $year با نرخ‌های جدید بازمحاسبه می‌شود. سرویس‌های سال‌های دیگر تغییر نمی‌کنند. ادامه می‌دهید؟",
            confirmLabel = "ذخیره و محاسبه",
            onConfirm = {
                confirmRecalculate = false
                scope.launch {
                    repository.saveRatesForYear(year, build())
                    val updated = repository.recalculateYear(year)
                    dirty = false
                    toast.show("$updated سرویس سال $year بازمحاسبه و ذخیره شد")
                }
            },
            onDismiss = { confirmRecalculate = false },
        )
    }
}

private enum class RowPos { FIRST, MIDDLE, LAST }

@Composable
private fun RateGroupTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp, start = 4.dp))
}

/** Four year pills sharing the width (1403 … 1406); scrolls when more years have their own rates. */
@Composable
private fun YearPills(years: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    @Composable
    fun pill(y: Int, modifier: Modifier) {
        val on = y == selected
        Surface(onClick = { onSelect(y) }, modifier = modifier.heightIn(min = 48.dp).testTag("rates-year-$y"), shape = RoundedCornerShape(50),
            color = if (on) scheme.primary else scheme.surfaceContainer, contentColor = if (on) scheme.onPrimary else scheme.onSurface) {
            Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                if (on) { Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
                Text("$y", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
    if (years.size <= 4) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        years.forEach { pill(it, Modifier.weight(1f)) }
    } else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        years.forEach { pill(it, Modifier.widthIn(min = 84.dp)) }
    }
}

/** One rate as a row (icon, label, unit, value, pencil). Tapping turns the value into the money field in place. */
@Composable
private fun RateRow(label: String, unit: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, pos: RowPos,
                    onValue: (String) -> Unit) {
    var editing by rememberSaveable(label) { mutableStateOf(false) }
    val big = 22.dp; val small = 6.dp
    val shape = when (pos) {
        RowPos.FIRST -> RoundedCornerShape(topStart = big, topEnd = big, bottomStart = small, bottomEnd = small)
        RowPos.MIDDLE -> RoundedCornerShape(small)
        RowPos.LAST -> RoundedCornerShape(topStart = small, topEnd = small, bottomStart = big, bottomEnd = big)
    }
    val scheme = MaterialTheme.colorScheme
    val editLabel = tr("ویرایش $label", "Edit $label")
    Surface(
        onClick = { editing = !editing },
        modifier = Modifier.fillMaxWidth().testTag("rate-$label"),
        shape = shape,
        color = scheme.surfaceContainerLowest,
        border = if (LocalDarkTheme.current) null else BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShapeIcon(icon, tone = tone, shape = ExpressiveShapes.Cookie9, size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(unit, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!editing) Text(money(value.asDouble()), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                Icon(if (editing) Icons.Outlined.Check else Icons.Outlined.Edit, editLabel, tint = scheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
            }
            if (editing) {
                Spacer(Modifier.height(10.dp))
                MoneyField(label, value, onValue, suffix = unit, imeAction = androidx.compose.ui.text.input.ImeAction.Done)
            }
        }
    }
}
