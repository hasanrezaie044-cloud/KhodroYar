package com.khodroyar.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.analytics.Analytics
import com.khodroyar.app.core.finance.MaintenanceType
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.FuelType
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.data.backup.BackupFiles
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.export.PdfReportWriter
import com.khodroyar.app.export.XlsxWriter
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.appAccents
import kotlinx.coroutines.launch
import java.io.File

/**
 * Reports.
 *
 * The report engine (dependency-free XLSX writer + native PDF) is untouched. What
 * changed is the summary itself: "خلاصه بر اساس نوع سرویس" is now a compact table —
 * one line per service type with kilometres, hours, service count, tolls and amount,
 * plus an overall totals row — instead of a stack of oversized cards. The per-service
 * detail list is collapsed by default, because that was the "unnecessary expanded
 * detail" complaint.
 *
 * Crucially, the very same [Analytics.summarizeByType] aggregation feeds the screen,
 * the PDF and the Excel workbook, so the three can never disagree.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportsScreen(
    repository: AppRepository,
    onOpenService: (ServiceEntity) -> Unit = {},
    onWorkReport: () -> Unit = {},
    /** Board 10 header subtitle («۱ تا ۱۱ آذر ۱۴۰۵ | ۱۸ سرویس»), shown by the shell. */
    onHeader: (String) -> Unit = {},
    /** Incremented by the header share / filter icons. */
    shareRequests: Int = 0,
    filterRequests: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current

    val today = remember { Jalali.todayString() }
    val ymd = remember { Jalali.parse(today) ?: Jalali.today() }
    val monthRange = remember { Jalali.monthRange(ymd.year, ymd.month) }

    var from by remember { mutableStateOf(monthRange.first) }
    var to by remember { mutableStateOf(monthRange.second) }
    var typeFilter by remember { mutableStateOf<ServiceType?>(null) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var annualExpanded by rememberSaveable { mutableStateOf(false) }
    var recentExpanded by rememberSaveable { mutableStateOf(false) }

    val allServices by remember(from, to) { repository.insights.serviceRecords(from, to) }.collectAsState(initial = emptyList())
    val allFuels by remember(from, to) { repository.insights.fuelRecords(from, to) }.collectAsState(initial = emptyList())
    val allMaintenance by remember(from, to) { repository.insights.maintenanceRecords(from, to) }.collectAsState(initial = emptyList())
    val allPersonalExpenses by remember(from, to) { repository.insights.expenseRecords(from, to) }.collectAsState(initial = emptyList())
    val allPersonalIncomes by remember(from, to) { repository.insights.incomeRecords(from, to) }.collectAsState(initial = emptyList())
    val recent by remember { repository.insights.latestServices() }.collectAsState(initial = emptyList())

    val services = remember(allServices, from, to, typeFilter) {
        allServices
            .filter { it.date >= from && it.date <= to && (typeFilter == null || it.type == typeFilter!!.wire) }
            .sortedBy { it.date }
    }
    val fuels = remember(allFuels, from, to) { allFuels.filter { it.date >= from && it.date <= to }.sortedBy { it.date } }
    val maintenance = remember(allMaintenance, from, to) {
        allMaintenance.filter { it.date >= from && it.date <= to }.sortedBy { it.date }
    }

    /** The single source of truth for the on-screen table, the PDF and the workbook. */
    val summary = remember(services) { Analytics.summarizeByType(services) }

    val rangeLabel = "$from تا $to"
    val baseName = "vehicle-report-${from.replace("/", "-")}_${to.replace("/", "-")}"
    val excelFileName = "$baseName.xlsx"

    val personalExpenses = remember(allPersonalExpenses, from, to) {
        allPersonalExpenses.filter { it.date >= from && it.date <= to }
    }
    val personalIncomes = remember(allPersonalIncomes, from, to) {
        allPersonalIncomes.filter { it.date >= from && it.date <= to }
    }
    val fuelTotal = remember(fuels) { fuels.sumOf { it.total } }
    val maintTotal = remember(maintenance) { maintenance.sumOf { it.cost } }
    val purchaseTotal = remember(personalExpenses) { personalExpenses.sumOf { it.amount } }
    val serviceIncomeTotal = remember(services) { services.sumOf { it.income.toDouble() } }
    val personalIncomeTotalAmt = remember(personalIncomes) { personalIncomes.sumOf { it.amount } }
    val chartColors = appAccents.chart

    /* --------------------------------------------------------------- workbook */

    val totalLabel = tr("جمع کل", "Total")

    fun buildWorkbook(): XlsxWriter = XlsxWriter()
        // Sheet 1: the exact summary the screen shows, totals row included.
        .addSheet(
            XlsxWriter.Sheet(
                "خلاصه",
                listOf("نوع سرویس", "تعداد سرویس", "کیلومتر", "ساعت کارکرد", "تعداد عوارضی", "مبلغ (تومان)"),
                summary.rows.map { row ->
                    listOf(
                        XlsxWriter.Cell.Text(row.label),
                        XlsxWriter.Cell.Number(row.count.toDouble()),
                        XlsxWriter.Cell.Money(row.totalKm),
                        XlsxWriter.Cell.Number(round2(row.totalHours)),
                        XlsxWriter.Cell.Number(row.tollCount.toDouble()),
                        XlsxWriter.Cell.Money(row.totalAmount.toDouble()),
                    )
                } + listOf(
                    listOf(
                        XlsxWriter.Cell.Text(totalLabel),
                        XlsxWriter.Cell.Number(summary.totals.count.toDouble()),
                        XlsxWriter.Cell.Money(summary.totals.totalKm),
                        XlsxWriter.Cell.Number(round2(summary.totals.totalHours)),
                        XlsxWriter.Cell.Number(summary.totals.tollCount.toDouble()),
                        XlsxWriter.Cell.Money(summary.totals.totalAmount.toDouble()),
                    )
                ),
                listOf(20.0, 14.0, 14.0, 14.0, 14.0, 18.0).map { XlsxWriter.Column(it) },
                autoFilter = false,
            )
        )
        .addSheet(
            XlsxWriter.Sheet(
                "سرویس‌ها",
                listOf("ردیف", "تاریخ", "نوع سرویس", "شروع", "پایان", "کیلومتر", "ساعت", "مبدأ", "مقصد", "سرنشین", "شماره درخواست", "عوارضی", "درآمد"),
                services.mapIndexed { index, s ->
                    listOf(
                        XlsxWriter.Cell.Number((index + 1).toDouble()),
                        XlsxWriter.Cell.Text(s.date),
                        XlsxWriter.Cell.Text(ServiceType.fromWire(s.type).label),
                        XlsxWriter.Cell.Text(s.startTime),
                        XlsxWriter.Cell.Text(s.endTime),
                        XlsxWriter.Cell.Money(s.km),
                        XlsxWriter.Cell.Number(round2(s.hours)),
                        XlsxWriter.Cell.Text(s.origin),
                        XlsxWriter.Cell.Text(s.destination),
                        XlsxWriter.Cell.Text(s.passengers),
                        XlsxWriter.Cell.Text(s.requestNumber),
                        XlsxWriter.Cell.Number(s.tollCount.toDouble()),
                        XlsxWriter.Cell.Money(s.income.toDouble()),
                    )
                },
                List(13) { XlsxWriter.Column(14.0) },
            )
        )
        .addSheet(
            XlsxWriter.Sheet(
                "سوخت",
                listOf("ردیف", "تاریخ", "نوع سوخت", "لیتر", "مبلغ", "خودرو"),
                fuels.mapIndexed { index, f ->
                    listOf(
                        XlsxWriter.Cell.Number((index + 1).toDouble()),
                        XlsxWriter.Cell.Text(f.date),
                        XlsxWriter.Cell.Text(FuelType.fromWire(f.type).label),
                        XlsxWriter.Cell.Number(round2(f.liters)),
                        XlsxWriter.Cell.Money(f.total),
                        XlsxWriter.Cell.Text(f.carType),
                    )
                },
                listOf(8.0, 14.0, 16.0, 12.0, 16.0, 12.0).map { XlsxWriter.Column(it) },
            )
        )
        .addSheet(
            XlsxWriter.Sheet(
                "تعمیرات",
                listOf("ردیف", "تاریخ", "نوع", "هزینه", "کیلومتر", "توضیحات"),
                maintenance.mapIndexed { index, m ->
                    listOf(
                        XlsxWriter.Cell.Number((index + 1).toDouble()),
                        XlsxWriter.Cell.Text(m.date),
                        XlsxWriter.Cell.Text(m.typeText.ifBlank { MaintenanceType.fromWire(m.type).label }),
                        XlsxWriter.Cell.Money(m.cost),
                        XlsxWriter.Cell.Money(m.km),
                        XlsxWriter.Cell.Text(m.description),
                    )
                },
                listOf(8.0, 14.0, 20.0, 16.0, 14.0, 28.0).map { XlsxWriter.Column(it) },
            )
        )

    /* -------------------------------------------------------------------- pdf */

    fun pdfTables(): List<PdfReportWriter.Table> {
        val summaryTable = PdfReportWriter.Table(
            title = "خلاصه بر اساس نوع سرویس",
            header = listOf("نوع سرویس", "کیلومتر", "ساعت", "تعداد سرویس", "عوارضی", "مبلغ (تومان)"),
            rows = summary.rows.map { row ->
                listOf(
                    row.label,
                    money(row.totalKm),
                    Analytics.formatHours(row.totalHours),
                    money(row.count),
                    money(row.tollCount),
                    money(row.totalAmount),
                )
            },
            weights = listOf(1.5f, 1.1f, 0.9f, 1.0f, 0.9f, 1.4f),
            footer = listOf(
                "جمع کل",
                money(summary.totals.totalKm),
                Analytics.formatHours(summary.totals.totalHours),
                money(summary.totals.count),
                money(summary.totals.tollCount),
                money(summary.totals.totalAmount),
            ),
        )
        val overall = PdfReportWriter.Table(
            title = "جمع کل بازه",
            header = listOf("شرح", "مقدار"),
            rows = listOf(
                listOf("جمع کیلومتر", money(summary.totals.totalKm)),
                listOf("جمع ساعت کارکرد", Analytics.formatHours(summary.totals.totalHours)),
                listOf("تعداد کل سرویس", money(summary.totals.count)),
                listOf("تعداد کل عوارضی", money(summary.totals.tollCount)),
                listOf("جمع درآمد سرویس (تومان)", money(summary.totals.totalAmount)),
                listOf("جمع هزینه سوخت (تومان)", money(fuels.sumOf { it.total })),
                listOf("جمع هزینه تعمیرات (تومان)", money(maintenance.sumOf { it.cost })),
            ),
            weights = listOf(2f, 1.2f),
        )
        val details = PdfReportWriter.Table(
            title = "جزئیات سرویس‌ها",
            header = listOf("تاریخ", "نوع", "ساعت", "کیلومتر", "مبدأ", "مقصد", "عوارضی", "درآمد"),
            rows = services.map { s ->
                listOf(
                    s.date,
                    ServiceType.fromWire(s.type).label,
                    "${s.startTime.ifBlank { "--:--" }} تا ${s.endTime.ifBlank { "--:--" }}",
                    money(s.km),
                    s.origin,
                    s.destination,
                    money(s.tollCount),
                    money(s.income),
                )
            },
            weights = listOf(1.1f, 1f, 1.3f, 0.9f, 1.2f, 1.2f, 0.7f, 1.2f),
        )
        return listOf(summaryTable, overall, details)
    }

    val saveExcel = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri == null) { toast.show("ذخیره خروجی لغو شد"); return@rememberLauncherForActivityResult }
        scope.launch {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri, "wt")?.use { out -> buildWorkbook().write(out) } != null
            }.getOrDefault(false)
            toast.show(if (ok) "فایل Excel روی دستگاه ذخیره شد" else "ذخیره فایل Excel انجام نشد")
        }
    }

    // Header actions live in the shell's tab header (board 10): share = PDF, filter = service type.
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val presets = remember(today) {
        listOf(
            "week" to Jalali.weekRange(today),
            "month" to Jalali.monthRange(ymd.year, ymd.month),
            "previous" to (Jalali.parse(Jalali.addMonths(today, -1))?.let { Jalali.monthRange(it.year, it.month) } ?: monthRange),
            "year" to (Jalali.format(ymd.year, 1, 1) to Jalali.format(ymd.year, 12, Jalali.monthLength(ymd.year, 12))),
        )
    }
    val selectedPreset = presets.firstOrNull { it.second.first == from && it.second.second == to }?.first ?: "custom"

    fun sharePdf() {
        scope.launch {
            runCatching {
                val file = File(context.cacheDir, "exports/$baseName.pdf").also { it.parentFile?.mkdirs() }
                PdfReportWriter().write(file, "گزارش کارکرد خودرو", rangeLabel, pdfTables())
                BackupFiles.shareFile(context, file, BackupFiles.mimeFor(file), "اشتراک گزارش PDF")
            }.onSuccess { toast.show("خروجی PDF آماده شد") }
                .onFailure { toast.show("ساخت خروجی PDF انجام نشد") }
        }
    }
    fun shareExcel() {
        scope.launch {
            runCatching {
                val file = File(context.cacheDir, "exports/$excelFileName").also { it.parentFile?.mkdirs() }
                buildWorkbook().write(file)
                BackupFiles.shareFile(context, file, BackupFiles.mimeFor(file), "اشتراک گزارش Excel")
            }.onSuccess { toast.show("خروجی Excel آماده شد") }
                .onFailure { toast.show("ساخت خروجی Excel انجام نشد") }
        }
    }

    // Month-to-date, like the comparison window, so «این ماه» reads «۱ تا ۱۱ آذر».
    val subtitle = rangeSubtitle(from, if (to > today && from <= today) today else to) + "  |  " + tr("${money(summary.totals.count)} سرویس", "${summary.totals.count} trips")
    LaunchedEffect(subtitle) { onHeader(subtitle) }
    // Only taps made while this screen is shown count (the counters outlive it in the shell).
    val shareSeen = remember { mutableIntStateOf(shareRequests) }
    val filterSeen = remember { mutableIntStateOf(filterRequests) }
    LaunchedEffect(shareRequests) { if (shareRequests != shareSeen.intValue) { shareSeen.intValue = shareRequests; sharePdf() } }
    LaunchedEffect(filterRequests) {
        if (filterRequests != filterSeen.intValue) { filterSeen.intValue = filterRequests; filterOpen = !filterOpen; listState.animateScrollToItem(0) }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.testTag("report-list"),
        contentPadding = PaddingValues(
            start = AppDimens.screenPadding,
            end = AppDimens.screenPadding,
            top = AppDimens.gutter,
            bottom = 32.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        /* ------------------------------------------- range segments (board 10) */
        item(key = "range") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("report-range"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val labels = mapOf("week" to tr("هفته", "Week"), "month" to tr("این ماه", "This month"),
                        "previous" to tr("ماه قبل", "Last month"), "year" to tr("سال", "Year"))
                    presets.forEach { (key, range) ->
                        RangeSegment(labels.getValue(key), selectedPreset == key, Modifier.weight(1f).testTag("report-range-$key")) {
                            from = range.first; to = range.second
                        }
                    }
                    RangeSegment(null, selectedPreset == "custom", Modifier.width(52.dp).testTag("report-range-custom")) {
                        scope.launch { listState.animateScrollToItem(customRangeIndex(annualExpanded, recentExpanded, recent.size)) }
                    }
                }
                if (filterOpen || typeFilter != null) {
                    val typeOptions = listOf<ServiceType?>(null) + ServiceType.entries.toList()
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("report-type-filter"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        typeOptions.forEach { opt ->
                            FilterChip(selected = typeFilter == opt, onClick = { typeFilter = opt },
                                label = { Text(opt?.label ?: "همه", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        }
                    }
                }
            }
        }

        item(key = "comparison") { FinancialComparisonSection(repository, from, to, today) }

        /* --------------------------------------------- by service type (share of km) */
        item(key = "by-type") {
            PaperCard(Modifier.testTag("report-by-type")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("بر اساس نوع سرویس", "By service type"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(tr("سهم کیلومتر", "Share of km"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (summary.rows.isEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(tr("برای این بازه گزارشی نیست", "No report for this range"), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val shareColors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary, appAccents.chart.getOrElse(4) { MaterialTheme.colorScheme.tertiary },
                        MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.error)
                    val kmTotal = summary.totals.totalKm.takeIf { it > 0 }
                    summary.rows.forEachIndexed { index, row ->
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(row.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text(typeLine(row.count, row.totalKm, row.totalHours), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        Spacer(Modifier.height(6.dp))
                        val fraction = kmTotal?.let { (row.totalKm / it).toFloat().coerceIn(0f, 1f) }
                            ?: (row.count.toFloat() / summary.totals.count.coerceAtLeast(1))
                        ShareBar(fraction, shareColors[index % shareColors.size])
                    }
                    HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("جمع کل", "Total"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        Text(typeLine(summary.totals.count, summary.totals.totalKm, summary.totals.totalHours),
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }

        /* ---------------------------------------------------- cost mix (stacked bar) */
        item(key = "cost-mix") {
            val parts = ReportChartData.parts(true, fuelTotal, maintTotal, purchaseTotal, serviceIncomeTotal, personalIncomeTotalAmt)
            val costTotal = parts.sumOf { it.value }
            PaperCard(Modifier.testTag("report-cost-mix")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("ترکیب هزینه‌ها", "Cost mix"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(amount(costTotal), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(12.dp))
                // Largest first, as on the board.
                val ordered = parts.sortedByDescending { it.value }
                Row(Modifier.fillMaxWidth().height(12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (costTotal <= 0) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50)))
                    else ordered.filter { it.value > 0 }.forEach { part ->
                        Box(Modifier.weight((part.value / costTotal).toFloat().coerceAtLeast(0.02f)).fillMaxHeight()
                            .background(chartColors[part.colorIndex], RoundedCornerShape(50)))
                    }
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ordered.forEach { part ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.size(9.dp).background(chartColors[part.colorIndex], RoundedCornerShape(2.dp)))
                            val pct = if (costTotal > 0 && part.value > 0) " ${money(Math.round(part.value * 1000 / costTotal) / 10.0)}٪" else " ۰"
                            Text(part.label + if (LocalPrivacyMode.current) "" else pct, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        /* ------------------------------------------------------------ exports */
        item(key = "exports") {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Split button: the main action shares a PDF; the chevron lists the other outputs.
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Button(onClick = { sharePdf() }, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("report-pdf"),
                        shape = RoundedCornerShape(topStartPercent = 50, bottomStartPercent = 50, topEndPercent = 12, bottomEndPercent = 12)) {
                        Icon(Icons.Outlined.PictureAsPdf, null); Spacer(Modifier.width(6.dp)); Text(tr("خروجی PDF", "PDF Export"), maxLines = 1)
                    }
                    Box {
                        Button(onClick = { exportMenu = true }, modifier = Modifier.width(48.dp).heightIn(min = AppDimens.buttonHeight).testTag("report-export-more"),
                            contentPadding = PaddingValues(0.dp),
                            shape = RoundedCornerShape(topStartPercent = 12, bottomStartPercent = 12, topEndPercent = 50, bottomEndPercent = 50)) {
                            Icon(Icons.Outlined.KeyboardArrowDown, tr("گزینه‌های خروجی", "More export options"))
                        }
                        DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                            DropdownMenuItem(text = { Text(tr("اشتراک PDF", "Share PDF")) }, leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, null) },
                                onClick = { exportMenu = false; sharePdf() })
                            DropdownMenuItem(text = { Text(tr("ذخیره Excel روی دستگاه", "Save Excel to device")) }, leadingIcon = { Icon(Icons.Outlined.SaveAlt, null) },
                                onClick = { exportMenu = false; saveExcel.launch(excelFileName) })
                            DropdownMenuItem(text = { Text(tr("اشتراک Excel", "Share Excel")) }, leadingIcon = { Icon(Icons.Outlined.GridOn, null) },
                                onClick = { exportMenu = false; shareExcel() })
                        }
                    }
                }
                FilledTonalButton(onClick = { saveExcel.launch(excelFileName) }, modifier = Modifier.heightIn(min = AppDimens.buttonHeight).testTag("report-excel"),
                    shape = RoundedCornerShape(50)) {
                    Icon(Icons.Outlined.GridOn, null); Spacer(Modifier.width(6.dp)); Text("Excel")
                }
            }
        }

        /* ----------------------------------------------- below the fold: deeper tools */
        item(key = "work-report") {
            Box(Modifier.testTag("open-work-report")) {
                ActionRow(title = "مقایسهٔ کارکرد شرکت", subtitle = "تاریخ و تعداد سرویس",
                    icon = Icons.Outlined.DocumentScanner, onClick = onWorkReport)
            }
        }
        item(key = "annual-toggle") {
            CollapsibleSectionTitle("آمار سال ${ymd.year}", icon = Icons.Outlined.CalendarToday,
                expanded = annualExpanded, onToggle = { annualExpanded = !annualExpanded },
                englishTitle = "Annual statistics · ${ymd.year}", modifier = Modifier.testTag("report-annual-toggle"))
        }
        if (annualExpanded) item(key = "annual") { AnnualReportStatistics(repository, ymd.year) }
        item(key = "recent-toggle") {
            CollapsibleSectionTitle(tr("آخرین سرویس‌ها", "Recent services"), icon = Icons.Outlined.History,
                expanded = recentExpanded, onToggle = { recentExpanded = !recentExpanded },
                modifier = Modifier.testTag("report-recent-toggle"))
        }
        if (recentExpanded) {
            if (recent.isEmpty()) item(key = "recent-empty") { EmptyState(tr("سرویسی ثبت نشده", "No services yet"), icon = Icons.Outlined.Route) }
            else items(recent, key = { "recent-${it.id}" }) { service ->
                ServiceRow(service, onClick = { onOpenService(service) }, modifier = Modifier.testTag("report-recent-${service.id}"))
            }
        }

        /* --------------------------------------------- custom range (calendar segment) */
        item(key = "custom-range") {
            FormSection(tr("بازهٔ دلخواه", "Custom range"), Icons.Outlined.DateRange) {
                BoxWithConstraints(Modifier.testTag("report-date-fields")) {
                    if (maxWidth < 320.dp || LocalDensity.current.fontScale > 1.2f) {
                        Column(verticalArrangement = Arrangement.spacedBy(AppDimens.gap)) {
                            JalaliDateField("از تاریخ", from, { from = it })
                            JalaliDateField("تا تاریخ", to, { to = it })
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(AppDimens.gap)) {
                            JalaliDateField("از تاریخ", from, { from = it }, Modifier.weight(1f))
                            JalaliDateField("تا تاریخ", to, { to = it }, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        /* ----------------------------------------- summary table by service type */
        item(key = "table-title") { SectionTitle("خلاصه بر اساس نوع سرویس", "${summary.rows.size} نوع", Icons.Outlined.TableChart) }
        if (summary.rows.isEmpty()) {
            item(key = "table-empty") { EmptyState("برای این بازه گزارشی نیست", icon = Icons.Outlined.Assessment) }
        } else {
            item(key = "table") {
                SurfaceCard(contentPadding = 10.dp) {
                    DataTable(
                        modifier = Modifier.testTag("report-summary-table"),
                        columns = listOf(
                            TableColumn("نوع سرویس", 92.dp, numeric = false),
                            TableColumn("کیلومتر", 76.dp),
                            TableColumn("ساعت", 62.dp),
                            TableColumn("تعداد", 56.dp),
                            TableColumn("عوارضی", 62.dp),
                            TableColumn("مبلغ (تومان)", 112.dp),
                        ),
                        rows = summary.rows.map { row ->
                            listOf(
                                row.label,
                                money(row.totalKm),
                                Analytics.formatHours(row.totalHours),
                                row.count.toString(),
                                row.tollCount.toString(),
                                amount(row.totalAmount),
                            )
                        },
                        totalsRow = listOf(
                            "جمع کل",
                            money(summary.totals.totalKm),
                            Analytics.formatHours(summary.totals.totalHours),
                            summary.totals.count.toString(),
                            summary.totals.tollCount.toString(),
                            amount(summary.totals.totalAmount),
                        ),
                    )
                }
            }
        }

        /* -------------------------------------------------- fuel & maintenance */
        item(key = "fuel-maint-title") { SectionTitle("سوخت و تعمیرات این بازه", icon = Icons.Outlined.Receipt) }
        item(key = "fuel-maint") {
            SurfaceCard {
                InfoRow(
                    "سوخت (${fuels.size} رکورد)",
                    "${money(fuels.sumOf { it.liters })} لیتر · ${amount(fuels.sumOf { it.total })}",
                )
                InfoRow("تعمیرات (${maintenance.size} رکورد)", amount(maintenance.sumOf { it.cost }))
            }
        }

        /* --------------------------------------- service detail, collapsed by default */
        item(key = "details-toggle") {
            ActionRow(
                title = if (showDetails) "بستن جزئیات سرویس‌ها" else "نمایش جزئیات سرویس‌ها",
                subtitle = "${services.size} رکورد در این بازه",
                icon = if (showDetails) Icons.Outlined.UnfoldLess else Icons.Outlined.UnfoldMore,
                onClick = { showDetails = !showDetails },
            )
        }
        if (showDetails) {
            items(services, key = { it.id }) { ServiceRow(it, detailed = true, onClick = { onOpenService(it) }) }
        }
    }
}

/** Index of the «بازهٔ دلخواه» item: range, comparison, by-type, cost-mix, exports, work report, annual toggle (+annual), recent toggle (+recent). */
private fun customRangeIndex(annual: Boolean, recentOpen: Boolean, recentCount: Int): Int =
    8 + (if (annual) 1 else 0) + (if (recentOpen) recentCount.coerceAtLeast(1) else 0)

/** «۱ تا ۱۱ آذر ۱۴۰۵» when the range sits inside one month, else the plain dates. */
@Composable
private fun rangeSubtitle(from: String, to: String): String {
    val a = Jalali.parse(from); val b = Jalali.parse(to)
    return when {
        a == null || b == null -> "$from تا $to"
        a.year == b.year && a.month == b.month -> tr("${a.day} تا ${b.day} ${Jalali.monthName(a.month)} ${a.year}", "${a.day}–${b.day} ${Jalali.monthName(a.month)} ${a.year}")
        a.year == b.year -> tr("${a.day} ${Jalali.monthName(a.month)} تا ${b.day} ${Jalali.monthName(b.month)} ${a.year}",
            "${a.day} ${Jalali.monthName(a.month)} – ${b.day} ${Jalali.monthName(b.month)} ${a.year}")
        else -> "$from تا $to"
    }
}

@Composable
private fun typeLine(count: Int, km: Double, hours: Double): String =
    tr("${money(count)} سرویس  |  ${money(km)} کم  |  ${Analytics.formatHours(hours)} ساعت",
        "$count trips  |  ${money(km)} km  |  ${Analytics.formatHours(hours)} h")

@Composable
private fun ShareBar(fraction: Float, color: Color) {
    Box(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50))) {
        if (fraction > 0f) Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceAtLeast(0.03f)).background(color, RoundedCornerShape(50)))
    }
}

/** One cell of the board-10 range row; [label] null = the calendar (custom range) segment. */
@Composable
private fun RangeSegment(label: String?, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp).semantics { this.selected = selected; role = Role.Tab },
        shape = RoundedCornerShape(50),
        color = if (selected) scheme.primary else scheme.surfaceContainerHigh,
        contentColor = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
    ) {
        Row(Modifier.padding(horizontal = 6.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (label == null) Icon(Icons.Outlined.CalendarMonth, tr("بازهٔ دلخواه", "Custom range"), Modifier.size(20.dp))
            else {
                if (selected) { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
                Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun round2(v: Double): Double = Math.round(v * 100.0) / 100.0
