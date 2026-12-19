package com.khodroyar.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.records.HistoryFeed
import com.khodroyar.app.core.records.HistoryFilter
import com.khodroyar.app.core.records.RecordKey
import com.khodroyar.app.core.records.RecordKind
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.nav.ToolDestination
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.appAccents

/**
 * 6.0.0 «تاریخچه»: one place for everything that was recorded.
 * - List view: a month timeline of services, fuel, repairs, purchases and personal income,
 *   grouped by day with the day's in/out totals, filterable by kind.
 * - Calendar view: the existing month calendar (unchanged behaviour, quick links included).
 * Every row opens the shared record details page (edit and confirmed delete live there).
 */
@Composable
fun HistoryScreen(
    repository: AppRepository,
    calendarView: Boolean,
    onCalendarView: (Boolean) -> Unit,
    onEditService: (ServiceEntity) -> Unit,
    onOpenTool: (ToolDestination) -> Unit,
    onQuickService: (String) -> Unit,
    onQuickFuel: (String) -> Unit,
    onQuickMaintenance: (String) -> Unit,
    onQuickExpense: (String) -> Unit,
    /** Incremented by the header filter icon: shows / hides the month picker. */
    monthRequests: Int = 0,
) {
    // Board 06: the list / calendar toggle sits in the tab header (see [HistoryViewToggle]).
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (calendarView) CalendarScreen(
                repository = repository,
                onQuickService = onQuickService,
                onQuickFuel = onQuickFuel,
                onQuickMaintenance = onQuickMaintenance,
                onQuickExpense = onQuickExpense,
                onEditService = onEditService,
            ) else HistoryList(repository, onEditService, onOpenTool, monthRequests)
        }
    }
}

@Composable
private fun HistoryList(repository: AppRepository, onEditService: (ServiceEntity) -> Unit, onOpenTool: (ToolDestination) -> Unit, monthRequests: Int) {
    val start = remember { Jalali.today() }
    var year by rememberSaveable { mutableIntStateOf(start.year) }
    var month by rememberSaveable { mutableIntStateOf(start.month) }
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    var detailKey by remember { mutableStateOf<RecordKey?>(null) }
    val prefix = "$year/${month.toString().padStart(2, '0')}"
    val notCurrentMonth = year != start.year || month != start.month
    var monthOpen by rememberSaveable { mutableStateOf(false) }
    var drillOpen by remember { mutableStateOf(false) }
    val monthSeen = remember { mutableIntStateOf(monthRequests) }
    LaunchedEffect(monthRequests) { if (monthRequests != monthSeen.intValue) { monthSeen.intValue = monthRequests; monthOpen = !monthOpen } }
    val today = remember { Jalali.todayString() }
    val yesterday = remember(today) { Jalali.addDays(today, -1) }

    val services by remember(prefix) { repository.services(prefix) }.collectAsState(initial = emptyList())
    val fuels by remember(prefix) { repository.fuels(prefix) }.collectAsState(initial = emptyList())
    val maintenances by remember(prefix) { repository.maintenances(prefix) }.collectAsState(initial = emptyList())
    val expenses by remember(prefix) { repository.personalExpenses(prefix) }.collectAsState(initial = emptyList())
    val incomes by remember(prefix) { repository.personalIncomes(prefix) }.collectAsState(initial = emptyList())
    val days = remember(services, fuels, maintenances, expenses, incomes, filter) {
        HistoryFeed.build(services, fuels, maintenances, expenses, incomes, filter)
    }
    val monthIn = days.sumOf { it.income }
    val monthOut = days.sumOf { it.expense }

    LazyColumn(
        Modifier.fillMaxSize().testTag("history-list"),
        contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (monthOpen || notCurrentMonth) item(key = "month") {
            MonthNavigator(year, month,
                onPrevious = { if (month == 1) { month = 12; year -= 1 } else month -= 1 },
                onNext = { if (month == 12) { month = 1; year += 1 } else month += 1 },
                onTitleClick = { drillOpen = true })
        }
        item(key = "filters") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("history-filters")) {
                items(HistoryFilter.entries) { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f },
                        label = { Text(if (LocalLanguage.current == "en") f.englishLabel else f.label) },
                        shape = RoundedCornerShape(50),
                        leadingIcon = if (filter == f) { { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) } } else null)
                }
            }
        }
        item(key = "summary") {
            val monthName = Jalali.monthName(month)
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SummaryCell(tr("درآمد $monthName", "$monthName income"), amount(monthIn), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                    SummaryCell(tr("هزینهٔ $monthName", "$monthName costs"), amount(monthOut), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                    SummaryCell(tr("تعداد ثبت", "Records"), money(days.sumOf { it.entries.size }), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                }
            }
        }
        if (days.isEmpty()) item(key = "empty") {
            EmptyState(tr("در این ماه چیزی ثبت نشده", "Nothing recorded this month"),
                tr("ماه دیگری را انتخاب کنید یا از «ثبت» شروع کنید.", "Pick another month or start from «Add»."), Icons.Outlined.History)
        }
        days.forEach { day ->
            item(key = "day-${day.date}") {
                val ymd = Jalali.parse(day.date)
                val weekday = ymd?.let { Jalali.weekdayName(it.year, it.month, it.day) } ?: ""
                val dateText = "$weekday ${ymd?.day ?: ""} ${ymd?.let { Jalali.monthName(it.month) } ?: day.date}".trim()
                val relative = when (day.date) { today -> tr("امروز", "Today"); yesterday -> tr("دیروز", "Yesterday"); else -> null }
                Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (relative != null) {
                            Text(relative, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Text("  |  ", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                        }
                        Text(dateText, style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (relative == null) FontWeight.Bold else FontWeight.Normal,
                            color = if (relative == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f), maxLines = 1)
                        val net = day.income - day.expense
                        if (day.income > 0 && day.expense > 0) Text(signed(net), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    // One card per day; its records are divided rows, as on the board.
                    PaperCard(contentPadding = PaddingValues(0.dp)) {
                        day.entries.forEachIndexed { index, entry ->
                            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            HistoryRow(entry.key.kind, entry.title, entry.subtitle,
                                (if (entry.isIncome) "+" else "-") + amount(entry.amount), entry.isIncome,
                                Modifier.testTag("history-${entry.key.kind.wire}-${entry.key.id}")) { detailKey = entry.key }
                        }
                    }
                }
            }
        }
    }

    if (drillOpen) JalaliDrillPickerDialog(initialYear = year, initialMonth = month, pickDay = false,
        title = tr("انتخاب ماه", "Choose a month"), onDismiss = { drillOpen = false }) { y, m, _ -> year = y; month = m; drillOpen = false }
    detailKey?.let { key ->
        RecordDetailsPage(
            repository = repository,
            key = key,
            onDismiss = { detailKey = null },
            // Services edit in the shared service form; other kinds open the module that owns their form.
            onEdit = { k ->
                detailKey = null
                when (k.kind) {
                    RecordKind.SERVICE -> services.firstOrNull { it.id == k.id }?.let(onEditService)
                    RecordKind.FUEL -> onOpenTool(ToolDestination.FUEL)
                    RecordKind.MAINTENANCE -> onOpenTool(ToolDestination.MAINTENANCE)
                    RecordKind.INSURANCE -> onOpenTool(ToolDestination.INSURANCE)
                    else -> onOpenTool(ToolDestination.FINANCE)
                }
            },
        )
    }
}

/** «+۲,۳۵۲,۶۴۰» / «-۳۳,۶۸۰» for a day's net, kept left-to-right. */
@Composable
private fun signed(value: Double): String = "\u200E" + (if (value >= 0) "+" + amount(value) else "-" + amount(-value))

private fun kindTone(kind: RecordKind): Tone = when (kind) {
    RecordKind.SERVICE -> Tone.PRIMARY
    RecordKind.FUEL -> Tone.POSITIVE
    RecordKind.MAINTENANCE -> Tone.SECONDARY
    RecordKind.EXPENSE -> Tone.WARNING
    RecordKind.INCOME -> Tone.POSITIVE
    else -> Tone.SECONDARY
}

private fun kindShape(kind: RecordKind): androidx.compose.ui.graphics.Shape = when (kind) {
    RecordKind.SERVICE -> ExpressiveShapes.Cookie9
    RecordKind.FUEL -> ExpressiveShapes.Cookie6
    RecordKind.MAINTENANCE -> ExpressiveShapes.Sunny
    RecordKind.EXPENSE -> ExpressiveShapes.Clover
    else -> ExpressiveShapes.Cookie4
}

/** Board 06 row: cookie icon, title and one muted line, the signed amount in green / red. */
@Composable
private fun HistoryRow(kind: RecordKind, title: String, subtitle: String, amountText: String, income: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().clickable(onClickLabel = tr("نمایش جزئیات", "Show details"), onClick = onClick)
            .heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ShapeIcon(kind.icon, tone = kindTone(kind), shape = kindShape(kind), size = 40.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("\u200E" + amountText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1,
            color = if (income) appAccents.positive else appAccents.negative)
    }
}

/**
 * Board 06 header toggle: «فهرست» / «تقویم» as two pills, the active one filled.
 * 6.8.0: holding a pill for 5 seconds pins that view as the permanent default ([onPin]); the pinned pill shows
 * a check instead of its icon until it is held again (or the other pill is held).
 */
@Composable
fun HistoryViewToggle(
    calendarView: Boolean,
    onCalendarView: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    pinnedCalendar: Boolean? = null,
    onPin: ((Boolean) -> Unit)? = null,
) {
    Row(modifier.testTag("history-view"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(false to (tr("فهرست", "List") to Icons.Outlined.ViewAgenda), true to (tr("تقویم", "Calendar") to Icons.Outlined.CalendarMonth))
            .forEach { (calendar, labelIcon) ->
                val selected = calendarView == calendar
                val pinned = pinnedCalendar == calendar
                Surface(
                    onClick = { onCalendarView(calendar) },
                    modifier = Modifier.heightIn(min = 36.dp)
                        .then(if (onPin != null) Modifier.holdToPin { onPin(calendar) } else Modifier)
                        .semantics { this.selected = selected; role = Role.Tab }
                        .testTag("history-view-${if (calendar) "calendar" else "list"}${if (pinned) "-pinned" else ""}"),
                    shape = RoundedCornerShape(50),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(if (pinned) Icons.Filled.CheckCircle else labelIcon.second, if (pinned) "پیش‌فرض" else null, Modifier.size(18.dp))
                        Text(labelIcon.first, style = MaterialTheme.typography.labelMedium, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
    }
}

@Composable
private fun SummaryCell(label: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
