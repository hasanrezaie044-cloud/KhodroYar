package com.khodroyar.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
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
) {
    val calendarLabel = tr("تقویم", "Calendar")
    val listLabel = tr("فهرست", "List")
    Column(Modifier.fillMaxSize()) {
        SegmentedSelector(
            options = listOf(false, true),
            selected = calendarView,
            label = { if (it) calendarLabel else listLabel },
            onSelect = onCalendarView,
            modifier = Modifier.padding(horizontal = AppDimens.screenPadding).padding(top = 8.dp).testTag("history-view"),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (calendarView) CalendarScreen(
                repository = repository,
                onQuickService = onQuickService,
                onQuickFuel = onQuickFuel,
                onQuickMaintenance = onQuickMaintenance,
                onQuickExpense = onQuickExpense,
                onEditService = onEditService,
            ) else HistoryList(repository, onEditService, onOpenTool)
        }
    }
}

@Composable
private fun HistoryList(repository: AppRepository, onEditService: (ServiceEntity) -> Unit, onOpenTool: (ToolDestination) -> Unit) {
    val start = remember { Jalali.today() }
    var year by rememberSaveable { mutableIntStateOf(start.year) }
    var month by rememberSaveable { mutableIntStateOf(start.month) }
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    var detailKey by remember { mutableStateOf<RecordKey?>(null) }
    val prefix = "$year/${month.toString().padStart(2, '0')}"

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
        item(key = "month") {
            MonthNavigator(year, month,
                onPrevious = { if (month == 1) { month = 12; year -= 1 } else month -= 1 },
                onNext = { if (month == 12) { month = 1; year += 1 } else month += 1 })
        }
        item(key = "summary") {
            SurfaceCard(contentPadding = 14.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SummaryCell(tr("ورودی ماه", "Money in"), "+" + amount(monthIn), appAccents.positive, Modifier.weight(1f))
                    SummaryCell(tr("خروجی ماه", "Money out"), "−" + amount(monthOut), appAccents.negative, Modifier.weight(1f))
                    SummaryCell(tr("ثبت‌ها", "Records"), money(days.sumOf { it.entries.size }), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                }
            }
        }
        item(key = "filters") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("history-filters")) {
                items(HistoryFilter.entries) { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f },
                        label = { Text(if (LocalLanguage.current == "en") f.englishLabel else f.label) },
                        leadingIcon = if (filter == f) { { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) } } else null)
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
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("$weekday ${ymd?.day ?: ""} ${ymd?.let { Jalali.monthName(it.month) } ?: day.date}".trim(),
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (day.income > 0) Text("+" + amount(day.income), style = MaterialTheme.typography.labelMedium, color = appAccents.positive)
                    if (day.income > 0 && day.expense > 0) Spacer(Modifier.width(8.dp))
                    if (day.expense > 0) Text("−" + amount(day.expense), style = MaterialTheme.typography.labelMedium, color = appAccents.negative)
                }
            }
            items(day.entries, key = { "${it.key.kind.wire}-${it.key.id}" }) { entry ->
                RecordListRow(
                    kind = entry.key.kind,
                    title = entry.title,
                    subtitle = entry.subtitle,
                    amountText = (if (entry.isIncome) "+" else "−") + amount(entry.amount),
                    onClick = { detailKey = entry.key },
                )
            }
        }
    }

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
                    else -> onOpenTool(ToolDestination.FINANCE)
                }
            },
        )
    }
}

@Composable
private fun SummaryCell(label: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleSmall, color = color, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
