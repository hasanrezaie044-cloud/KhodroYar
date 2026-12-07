package com.khodroyar.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.records.MonthBook
import com.khodroyar.app.core.records.RecordKind
import com.khodroyar.app.data.db.MonthAggregate
import com.khodroyar.app.ui.components.*
import kotlinx.coroutines.flow.Flow

/**
 * Month-by-month history booklet (5.9.0), shared by fuel, maintenance and purchases.
 *
 * Overview: twelve month "pages" of the selected Jalali year, built from one SQL aggregate
 * row per month. Opening a page shows that month's summary and records only — the records
 * are collected by [monthRecords] from a `YYYY/MM` prefix query, so no screen ever renders
 * a lifetime list. System back (including predictive back) returns to the overview.
 */
@Composable
fun MonthBookBrowser(
    kind: RecordKind,
    year: Int,
    onYearChange: (Int) -> Unit,
    months: (Int) -> Flow<List<MonthAggregate>>,
    totalLabel: String,
    showLiters: Boolean = false,
    tagPrefix: String,
    monthRecords: @Composable ColumnScope.(prefix: String) -> Unit,
) {
    val rows by remember(year) { months(year) }.collectAsState(initial = emptyList())
    val pages = remember(year, rows) { MonthBook.pages(year, rows) }
    val totals = remember(pages) { MonthBook.totals(pages) }
    var openMonth by rememberSaveable(tagPrefix) { mutableStateOf<Int?>(null) }

    BackHandler(enabled = openMonth != null) { openMonth = null }

    Column(Modifier.fillMaxWidth().testTag("$tagPrefix-monthbook"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val month = openMonth
        if (month == null) {
            YearCover(kind, year, totals, totalLabel, showLiters, tagPrefix, onYearChange)
            MonthGrid(pages, showLiters, tagPrefix) { openMonth = it }
        } else {
            val page = pages.getOrNull(month - 1) ?: MonthBook.Page(year, month, 0, 0.0, 0.0)
            var picker by remember { mutableStateOf(false) }
            MonthHeader(page, onBack = { openMonth = null }, onShift = { delta ->
                val (y, m) = MonthBook.shift(year, month, delta)
                if (y != year) onYearChange(y)
                openMonth = m
            }, tagPrefix = tagPrefix, onPick = { picker = true })
            if (picker) JalaliDrillPickerDialog(initialYear = year, initialMonth = month, pickDay = false,
                title = tr("انتخاب ماه", "Choose a month"), onDismiss = { picker = false }) { y, m, _ ->
                picker = false
                if (y != year) onYearChange(y)
                openMonth = m
            }
            MonthSummary(page, totalLabel, showLiters)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { monthRecords(page.prefix) }
        }
    }
}

@Composable
private fun YearCover(kind: RecordKind, year: Int, totals: MonthBook.YearTotals, totalLabel: String, showLiters: Boolean, tagPrefix: String,
                      onYearChange: (Int) -> Unit) {
    // 6.6.0 (round 11 board 16): the hero cover with the year chooser inside it and three stats.
    val hero = heroColors()
    R11Hero(Modifier.fillMaxWidth().testTag("$tagPrefix-year-cover"), contentPadding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShapeIcon(kind.icon, tone = Tone.WARNING, shape = ExpressiveShapes.Cookie9, size = 40.dp)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(tr("دفتر ماهانهٔ $year", "Monthly book $year"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = hero.text, modifier = Modifier.semantics { heading() })
                Text(tr("${money(totals.count)} رکورد در ${money(totals.activeMonths)} ماه", "${totals.count} records in ${totals.activeMonths} months"),
                    style = MaterialTheme.typography.bodySmall, color = hero.muted)
            }
            var open by remember { mutableStateOf(false) }
            Box {
                Surface(onClick = { open = true }, shape = RoundedCornerShape(50), color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f),
                    contentColor = hero.text, modifier = Modifier.testTag("$tagPrefix-year-picker")) {
                    Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(year.toString(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Icon(Icons.Outlined.ExpandMore, tr("انتخاب سال", "Choose year"), Modifier.size(18.dp))
                    }
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    val current = Jalali.currentYear()
                    (current downTo current - 6).forEach { y ->
                        DropdownMenuItem(text = { Text(y.toString(), fontWeight = if (y == year) FontWeight.Bold else FontWeight.Normal) },
                            onClick = { open = false; onYearChange(y) })
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CoverStat(totalLabel, amount(totals.total), Modifier.weight(1f).fillMaxHeight())
            CoverStat(tr("میانگین ماه فعال", "Avg. active month"), amount(totals.monthlyAverage), Modifier.weight(1f).fillMaxHeight())
            if (showLiters) CoverStat(tr("لیتر", "Litres"), money(totals.liters), Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun CoverStat(label: String, value: String, modifier: Modifier) {
    val hero = heroColors()
    Surface(shape = RoundedCornerShape(14.dp), color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.10f), modifier = modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp).semantics(mergeDescendants = true) {}) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = hero.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = hero.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BookStat(label: String, value: String, modifier: Modifier) {
    Surface(shape = RoundedCornerShape(12.dp), color = notebookPaper(), modifier = modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp).semantics(mergeDescendants = true) {}) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(value, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 12 pages; 3 per row (2 on very narrow or large-font screens). Each page carries its share of the costliest month. */
@Composable
private fun MonthGrid(pages: List<MonthBook.Page>, showLiters: Boolean, tagPrefix: String, onOpen: (Int) -> Unit) {
    val config = LocalConfiguration.current
    val columns = if (config.screenWidthDp < 340 || config.fontScale > 1.3f) 2 else 3
    val max = pages.maxOfOrNull { it.total } ?: 0.0
    val maxMonth = pages.filter { it.total > 0 }.maxByOrNull { it.total }?.month
    val today = remember { Jalali.parse(Jalali.todayString()) }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("ماه‌به‌ماه", "Month by month"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(tr("برای جزئیات روی ماه بزنید", "Tap a month for details"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        pages.chunked(columns).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { page ->
                    val current = today != null && today.year == page.year && today.month == page.month
                    val future = today != null && (page.year > today.year || (page.year == today.year && page.month > today.month)) && page.isEmpty
                    MonthPage(page, showLiters, Modifier.weight(1f).fillMaxHeight(), tagPrefix, current, future,
                        top = page.month == maxMonth && !current, share = if (max > 0) (page.total / max).toFloat() else 0f) { onOpen(page.month) }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun MonthPage(page: MonthBook.Page, showLiters: Boolean, modifier: Modifier, tagPrefix: String, current: Boolean, future: Boolean,
                      top: Boolean, share: Float, onOpen: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val description = if (page.isEmpty) "${page.name}: بدون رکورد" else "${page.name}: ${page.count} رکورد"
    val fg = if (current) scheme.onPrimary else scheme.onSurface
    val muted = if (current) scheme.onPrimary.copy(alpha = 0.8f) else scheme.onSurfaceVariant
    val dash = scheme.outlineVariant
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = when { current -> scheme.primary; future -> androidx.compose.ui.graphics.Color.Transparent; else -> scheme.surfaceContainerLowest },
        border = if (current || future) null else BorderStroke(1.dp, scheme.outlineVariant),
        modifier = modifier
            .heightIn(min = 92.dp)
            .then(if (future) Modifier.drawBehind {
                drawRoundRect(dash, cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(),
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))
            }.alpha(0.7f) else Modifier)
            .testTag("$tagPrefix-month-${page.month}")
            .clickable(onClickLabel = tr("باز کردن ماه", "Open month"), onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(page.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = if (future) muted else fg,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (current) MonthBadge(tr("این ماه", "This month"), scheme.onPrimary.copy(alpha = 0.2f), scheme.onPrimary)
                else if (top) MonthBadge(tr("بیشترین", "Highest"), scheme.errorContainer, scheme.onErrorContainer)
            }
            when {
                future -> Text(tr("هنوز نیامده", "Not yet"), style = MaterialTheme.typography.labelSmall, color = muted)
                page.isEmpty -> Text("—", style = MaterialTheme.typography.bodySmall, color = muted)
                else -> {
                    Text(amount(page.total), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = fg,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (current) scheme.onPrimary.copy(alpha = 0.25f) else scheme.surfaceContainerHigh)) {
                        Box(Modifier.fillMaxWidth(share.coerceIn(0.04f, 1f)).fillMaxHeight().clip(RoundedCornerShape(2.dp))
                            .background(if (current) scheme.onPrimary else scheme.primary))
                    }
                    // The bidi-safe line («۷۰۰ لیتر | ۱۰ بار») replaces the old jumbled «7001 L ۱۰».
                    Text(if (showLiters && page.liters > 0) "${money(page.liters)} ${tr("لیتر", "L")}  |  ${money(page.count)} ${tr("بار", "×")}"
                        else tr("${money(page.count)} رکورد", "${page.count}"),
                        style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun MonthBadge(text: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color) {
    Surface(shape = RoundedCornerShape(50), color = bg, contentColor = fg) {
        Text(text, Modifier.padding(horizontal = 7.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun MonthHeader(page: MonthBook.Page, onBack: () -> Unit, onShift: (Int) -> Unit, tagPrefix: String, onPick: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp).testTag("$tagPrefix-month-back")) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp)); Text(tr("همهٔ ماه‌ها", "All months"))
        }
        Spacer(Modifier.weight(1f))
        // Chronological arrows: in RTL "previous" sits on the right, as in the calendar.
        IconButton(onClick = { onShift(-1) }, modifier = Modifier.testTag("$tagPrefix-month-prev")) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, tr("ماه قبل", "Previous month"))
        }
        Text("${page.name} ${page.year}", style = MaterialTheme.typography.titleMedium, maxLines = 1,
            modifier = Modifier.semantics { heading() }.clip(RoundedCornerShape(50))
                .clickable(onClickLabel = tr("انتخاب ماه و سال", "Choose month and year"), onClick = onPick)
                .padding(horizontal = 8.dp, vertical = 4.dp).testTag("$tagPrefix-month-title"))
        IconButton(onClick = { onShift(1) }, modifier = Modifier.testTag("$tagPrefix-month-next")) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, tr("ماه بعد", "Next month"))
        }
    }
}

@Composable
private fun MonthSummary(page: MonthBook.Page, totalLabel: String, showLiters: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("monthbook-summary")) {
        BookStat(totalLabel, "${amount(page.total)} ${tr("تومان", "Toman")}", Modifier.weight(1.4f))
        BookStat(tr("تعداد", "Count"), money(page.count), Modifier.weight(0.8f))
        if (showLiters) BookStat(tr("لیتر", "Litres"), money(page.liters), Modifier.weight(0.9f))
    }
    if (showLiters && page.liters > 0) {
        Text(tr("میانگین هر لیتر: ${amount(page.total / page.liters)} تومان", "Average per litre: ${amount(page.total / page.liters)}"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Shared empty state for an opened month without records. */
@Composable
fun MonthEmpty(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp))
}
