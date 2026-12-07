package com.khodroyar.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.TimeRates

/**
 * Interactive Jalali calendar surface and the app-wide date / time pickers.
 *
 * `utils/jalali.ts` was the single source of truth in the legacy app; its native port
 * [Jalali] is the single source of truth here. No second conversion implementation
 * exists anywhere in the project, and nothing here touches the network — month
 * lengths, weekday offsets and leap years all come from [Jalali].
 */

/* ----------------------------------------------------------------- month grid */

@Composable
fun JalaliMonthGrid(
    year: Int,
    month: Int,
    selected: String?,
    today: String = Jalali.todayString(),
    hasData: (String) -> Boolean = { false },
    /** Optional service count for density colouring (0 = none). */
    dataCount: (String) -> Int = { if (hasData(it)) 1 else 0 },
    /** Number of expenses on a day (0 = none) — drawn as a red dot beside the service dot. */
    expenseCount: (String) -> Int = { 0 },
    isHoliday: (String) -> Boolean = { false },
    /** 6.7.0: multi-select (several days for «ثبت چند روز»); null = only [selected] is highlighted. */
    isSelected: ((String) -> Boolean)? = null,
    onSelect: (String) -> Unit,
) {
    val length = Jalali.monthLength(year, month)
    val firstDow = Jalali.dayOfWeek(year, month, 1)
    val cells: List<Int?> = List(firstDow) { null } + (1..length).toList()

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Jalali.WEEKDAY_NAMES.forEachIndexed { index, name ->
                Text(
                    name.take(1),
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = if (index >= 5) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                for (index in 0 until 7) {
                    val day = week.getOrNull(index)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (day == null) {
                            Spacer(Modifier.size(40.dp))
                        } else {
                            val date = Jalali.format(year, month, day)
                            DayCell(
                                day = day,
                                date = date,
                                isSelected = isSelected?.invoke(date) ?: (date == selected),
                                isToday = date == today,
                                isWeekend = Jalali.dayOfWeek(year, month, day) >= 5,
                                isHoliday = isHoliday(date),
                                hasData = hasData(date),
                                dataCount = dataCount(date),
                                expenseCount = expenseCount(date),
                                onClick = { onSelect(date) },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun DayCell(
    day: Int,
    date: String,
    isSelected: Boolean,
    isToday: Boolean,
    isWeekend: Boolean,
    isHoliday: Boolean,
    hasData: Boolean,
    dataCount: Int = 0,
    expenseCount: Int = 0,
    onClick: () -> Unit,
) {
    // Thursday / Friday stay red, and official + manual holidays are red too:
    // exactly the legacy colouring rule.
    val red = isWeekend || isHoliday
    val container = when {
        isSelected -> MaterialTheme.colorScheme.primary
        isToday -> MaterialTheme.colorScheme.primaryContainer
        else -> Color.Transparent
    }
    val content = when {
        isSelected -> MaterialTheme.colorScheme.onPrimary
        isToday -> MaterialTheme.colorScheme.onPrimaryContainer
        red -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 1.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = container,
            border = if (isToday && !isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                .selectable(isSelected, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = "$date، $dataCount سرویس، $expenseCount هزینه" },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    day.toString(),
                    color = content,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
        // Density marker: stronger secondary for busier days.
        val intensity = when {
            dataCount >= 4 -> 1f
            dataCount == 3 -> 0.85f
            dataCount == 2 -> 0.65f
            dataCount == 1 || hasData -> 0.45f
            else -> 0f
        }
        // Same marker for expenses, in red, next to the service one (both can show).
        val expenseIntensity = when {
            expenseCount >= 4 -> 1f
            expenseCount == 3 -> 0.85f
            expenseCount == 2 -> 0.65f
            expenseCount == 1 -> 0.45f
            else -> 0f
        }
        Row(
            Modifier.padding(top = 2.dp).height(5.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (intensity > 0f) {
                Box(
                    Modifier
                        .height(5.dp)
                        // 6.6.0 (round 11 board 6): services = a short bar, expenses = a dot.
                        .width(12.dp)
                        .clip(CircleShape)
                        .background((if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary).copy(alpha = maxOf(intensity, 0.7f)))
                )
            }
            if (expenseIntensity > 0f) {
                Box(
                    Modifier
                        .height(5.dp)
                        .width(5.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = maxOf(expenseIntensity, 0.6f)))
                )
            }
        }
    }
}

/**
 * Month header with previous / next navigation. 6.5.0: the centred «آذر ۱۴۰۵» is a button when [onTitleClick]
 * is given; it opens the year → month → day picker, so any past or future date is a few taps away.
 */
@Composable
fun MonthNavigator(
    year: Int,
    month: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    trailing: String = "",
    onTitleClick: (() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrevious) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, tr("ماه قبل", "Previous month"))
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            val titleModifier = if (onTitleClick != null) Modifier.clip(RoundedCornerShape(50))
                .clickable(onClickLabel = tr("انتخاب سال، ماه و روز", "Choose year, month and day"), role = Role.Button, onClick = onTitleClick)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f))
                .padding(horizontal = 14.dp, vertical = 4.dp)
            else Modifier
            Row(titleModifier.testTagSafe("month-navigator-title"), verticalAlignment = Alignment.CenterVertically) {
                Text("${Jalali.monthName(month)} $year", style = MaterialTheme.typography.titleLarge)
                if (onTitleClick != null) Icon(Icons.Outlined.ArrowDropDown, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            }
            if (trailing.isNotBlank()) {
                Text(trailing, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        IconButton(onClick = onNext) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, tr("ماه بعد", "Next month"))
        }
    }
}

private fun Modifier.testTagSafe(tag: String): Modifier = this.then(Modifier.testTag(tag))

/* ------------------------------------------------- year → month → day picker */

private enum class DrillStep { YEAR, MONTH, DAY }

/** Years the picker offers: wide enough for any real record (old documents, long loans and future insurance). */
internal val DRILL_YEARS: IntRange = 1300..1500

/**
 * 6.5.0 «انتخاب تاریخ»: one dedicated picker for the whole app. Step 1 a year grid (scrolled to the current
 * one), step 2 the twelve months, step 3 the days of that month. The breadcrumb chips go back a step. With
 * [pickDay] false the month is the answer (month views); [onPick] then gets day 1.
 */
@Composable
fun JalaliDrillPicker(
    initialYear: Int,
    initialMonth: Int,
    selected: String?,
    pickDay: Boolean = true,
    isHoliday: (String) -> Boolean = { false },
    onPick: (year: Int, month: Int, day: Int) -> Unit,
) {
    var step by remember { mutableStateOf(DrillStep.YEAR) }
    var year by remember { mutableIntStateOf(initialYear.coerceIn(DRILL_YEARS)) }
    var month by remember { mutableIntStateOf(initialMonth.coerceIn(1, 12)) }
    val today = remember { Jalali.today() }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("drill-picker")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            DrillCrumb("$year", step == DrillStep.YEAR, "drill-crumb-year") { step = DrillStep.YEAR }
            if (step != DrillStep.YEAR) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(18.dp), tint = scheme.outline)
                DrillCrumb(Jalali.monthName(month), step == DrillStep.MONTH, "drill-crumb-month") { step = DrillStep.MONTH }
            }
            Spacer(Modifier.weight(1f))
            Text(when (step) { DrillStep.YEAR -> tr("سال", "Year"); DrillStep.MONTH -> tr("ماه", "Month"); DrillStep.DAY -> tr("روز", "Day") },
                style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        when (step) {
            DrillStep.YEAR -> {
                val years = DRILL_YEARS.toList()
                val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(
                    initialFirstVisibleItemIndex = ((year - DRILL_YEARS.first) - 8).coerceAtLeast(0))
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(4), state = gridState,
                    modifier = Modifier.fillMaxWidth().height(280.dp).testTag("drill-years"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(years.size) { i ->
                        val y = years[i]
                        DrillCell("$y", selected = y == year, current = y == today.year, tag = "drill-year-$y") {
                            year = y; step = DrillStep.MONTH
                        }
                    }
                }
            }
            DrillStep.MONTH -> Column(Modifier.testTag("drill-months"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..12).chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { m ->
                            DrillCell(Jalali.monthName(m), selected = m == month, current = year == today.year && m == today.month,
                                tag = "drill-month-$m", modifier = Modifier.weight(1f)) {
                                month = m
                                if (pickDay) step = DrillStep.DAY else onPick(year, m, 1)
                            }
                        }
                    }
                }
            }
            DrillStep.DAY -> JalaliMonthGrid(year = year, month = month, selected = selected, isHoliday = isHoliday,
                onSelect = { date -> Jalali.parse(date)?.let { onPick(it.year, it.month, it.day) } })
        }
    }
}

@Composable
private fun DrillCrumb(label: String, active: Boolean, tag: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = if (active) scheme.primaryContainer else scheme.surfaceContainerHigh,
        contentColor = if (active) scheme.onPrimaryContainer else scheme.onSurface, modifier = Modifier.heightIn(min = 36.dp).testTag(tag)) {
        Box(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun DrillCell(label: String, selected: Boolean, current: Boolean, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp),
        color = if (selected) scheme.primary else scheme.surfaceContainer,
        contentColor = if (selected) scheme.onPrimary else scheme.onSurface,
        border = if (current && !selected) BorderStroke(1.dp, scheme.primary) else null,
        modifier = modifier.heightIn(min = 48.dp).testTag(tag)) {
        Box(Modifier.padding(horizontal = 4.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = if (selected || current) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The drill picker on its own (month headers of the calendar, history and finance). */
@Composable
fun JalaliDrillPickerDialog(
    initialYear: Int,
    initialMonth: Int,
    selected: String? = null,
    pickDay: Boolean = true,
    title: String = tr("انتخاب تاریخ", "Choose a date"),
    isHoliday: (String) -> Boolean = { false },
    onDismiss: () -> Unit,
    onPick: (year: Int, month: Int, day: Int) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("drill-dialog"),
        title = { Text(title) },
        text = { JalaliDrillPicker(initialYear, initialMonth, selected, pickDay, isHoliday, onPick) },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("انصراف", "Cancel")) } },
    )
}

/* -------------------------------------------------------------- date picker */

@Composable
fun JalaliDatePickerDialog(
    initial: String,
    title: String = "انتخاب تاریخ",
    isHoliday: (String) -> Boolean = { false },
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val start = remember(initial) { Jalali.parse(initial) ?: Jalali.today() }
    var year by remember { mutableStateOf(start.year) }
    var month by remember { mutableStateOf(start.month) }
    var selected by remember { mutableStateOf(Jalali.format(start.year, start.month, start.day)) }
    // 6.5.0: tapping «آذر ۱۴۰۵» swaps the grid for the year → month → day picker (no today / ± year buttons).
    var drill by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (drill) {
                    JalaliDrillPicker(year, month, selected, isHoliday = isHoliday) { y, m, d ->
                        year = y; month = m; selected = Jalali.format(y, m, d); drill = false
                    }
                } else {
                    MonthNavigator(
                        year = year,
                        month = month,
                        onPrevious = {
                            if (month == 1) { month = 12; year -= 1 } else month -= 1
                        },
                        onNext = {
                            if (month == 12) { month = 1; year += 1 } else month += 1
                        },
                        onTitleClick = { drill = true },
                    )
                    Spacer(Modifier.height(6.dp))
                    JalaliMonthGrid(
                        year = year,
                        month = month,
                        selected = selected,
                        isHoliday = isHoliday,
                        onSelect = { selected = it },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(selected) }, enabled = !drill) { Text("انتخاب") } },
        dismissButton = { TextButton(onClick = { if (drill) drill = false else onDismiss() }) { Text(if (drill) tr("بازگشت", "Back") else "انصراف") } },
    )
}

/**
 * The app-wide date input. No form in the app asks the user to type a Jalali date
 * by hand any more — every one of them uses this field.
 */
@Composable
fun JalaliDateField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    isHoliday: (String) -> Boolean = { false },
    look: FieldLook = FieldLook.OUTLINED,
    icon: ImageVector? = null,
    /** Visible caption in tile mode; the accessible name always uses [label] («تاریخ سرویس: …»). */
    tileLabel: String = label,
    display: String? = null,
    supporting: String? = null,
) {
    var open by remember { mutableStateOf(false) }
    if (look != FieldLook.OUTLINED) Box(modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = "$label: $value"
        role = Role.Button
        onClick { open = true; true }
    }) {
        PickerTile(tileLabel, icon ?: Icons.Outlined.CalendarMonth, display ?: value, supporting) { open = true }
    } else Box(modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = "$label: $value"
        role = Role.Button
        onClick { open = true; true }
    }) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = false,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },
            shape = FieldShape,
            trailingIcon = { Icon(Icons.Outlined.CalendarMonth, null) },
            colors = OutlinedTextFieldDefaults.colors(
                disabledTextColor = MaterialTheme.colorScheme.onSurface,
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledBorderColor = Color.Transparent,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                disabledTrailingIconColor = MaterialTheme.colorScheme.primary,
            ),
        )
        Box(Modifier.matchParentSize().clickable { open = true })
    }
    if (open) {
        JalaliDatePickerDialog(
            initial = value.ifBlank { Jalali.todayString() },
            title = label,
            isHoliday = isHoliday,
            onDismiss = { open = false },
            onPick = { onValue(it); open = false },
        )
    }
}

/* -------------------------------------------------------------- time picker */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    look: FieldLook = FieldLook.OUTLINED,
    icon: ImageVector? = null,
    supporting: String? = null,
) {
    var open by remember { mutableStateOf(false) }
    if (look != FieldLook.OUTLINED) Box(modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = "$label: $value"
        role = Role.Button
        onClick { open = true; true }
    }) {
        PickerTile(label, icon ?: Icons.Outlined.AccessTime, value.ifBlank { "—" }, supporting) { open = true }
    } else Box(modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = "$label: $value"
        role = Role.Button
        onClick { open = true; true }
    }) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = false,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },
            shape = FieldShape,
            trailingIcon = { Icon(Icons.Outlined.AccessTime, null) },
            colors = OutlinedTextFieldDefaults.colors(
                disabledTextColor = MaterialTheme.colorScheme.onSurface,
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledBorderColor = Color.Transparent,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                disabledTrailingIconColor = MaterialTheme.colorScheme.primary,
            ),
        )
        Box(Modifier.matchParentSize().clickable { open = true })
    }
    if (open) {
        val minutes = TimeRates.timeToMinutes(value) ?: (8 * 60)
        val state = rememberTimePickerState(
            initialHour = (minutes / 60).coerceIn(0, 23),
            initialMinute = (minutes % 60).coerceIn(0, 59),
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = { TimePicker(state = state) },
            confirmButton = {
                TextButton(onClick = {
                    onValue(TimeRates.minutesToTime(state.hour * 60 + state.minute))
                    open = false
                }) { Text("تأیید") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("انصراف") } },
        )
    }
}


/** Board 03 picker tile: caption with icon, the big value, and an optional hint line. */
@Composable
private fun PickerTile(label: String, icon: ImageVector, value: String, supporting: String?, onClick: () -> Unit) {
    FormTile(onClick = onClick) {
        TileLabel(label, icon)
        Text(value, style = TileValueStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        if (!supporting.isNullOrBlank()) Text(supporting, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
