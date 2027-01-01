package com.khodroyar.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.TrendingDown
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.reports.ExpenseCategory
import com.khodroyar.app.core.reports.ExpenseReport
import com.khodroyar.app.core.reports.ExportDocument
import com.khodroyar.app.core.reports.IncomeReport
import com.khodroyar.app.core.reports.MoneyLine
import com.khodroyar.app.core.reports.ReportBuilder
import com.khodroyar.app.core.reports.ReportExport
import com.khodroyar.app.core.reports.ReportKind
import com.khodroyar.app.core.reports.ReportRange
import com.khodroyar.app.core.reports.ServicesReport
import com.khodroyar.app.core.reports.TypeGroup
import com.khodroyar.app.data.backup.BackupFiles
import com.khodroyar.app.data.db.FuelEntity
import com.khodroyar.app.data.db.MaintenanceEntity
import com.khodroyar.app.data.db.PersonalExpenseEntity
import com.khodroyar.app.data.db.PersonalIncomeEntity
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.export.PdfReportWriter
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.appAccents
import com.khodroyar.app.ui.theme.heroBrush
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.khodroyar.app.core.records.RecordKey
import com.khodroyar.app.core.records.RecordKind
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Reports (6.1.0, approved boards R1–R5).
 *
 * Everything on this screen and in its PDF/XLSX files comes from [ReportBuilder] over the records
 * stored in the database — services by type (count, manual hours, km, extras, income), income
 * (service + personal) and expenses (purchases, *paid* installments, fuel, maintenance). Nothing is
 * estimated: fuel, repairs and purchases are not linked to a service type, so they are never split
 * by type. The cost mix, the company work report and the custom range stay as they were.
 */
@Stable
class ReportUiState(from: String, to: String) {
    var from by mutableStateOf(from)
    var to by mutableStateOf(to)
    /** 0 = سرویس‌ها, 1 = درآمد, 2 = هزینه. */
    var section by mutableIntStateOf(0)
    var serviceType by mutableStateOf<String?>(null)
    var incomeFilter by mutableStateOf<String?>(null)
    var expenseFilter by mutableStateOf<String?>(null)
    /** Service type wire of the open R2 detail page, or null. */
    var detail by mutableStateOf<String?>(null)
    /** 0 = income, 1 = count, 2 = hours. */
    var sort by mutableIntStateOf(0)

    companion object {
        fun thisMonth(): ReportUiState {
            val t = Jalali.today()
            val (a, b) = Jalali.monthRange(t.year, t.month)
            return ReportUiState(a, b)
        }
    }
}

@Composable
fun rememberReportUiState(): ReportUiState = remember { ReportUiState.thisMonth() }

/** The stored records of one date range. */
private class RangeData(
    val services: List<ServiceEntity>,
    val fuels: List<FuelEntity>,
    val maintenance: List<MaintenanceEntity>,
    val purchases: List<PersonalExpenseEntity>,
    val incomes: List<PersonalIncomeEntity>,
)

@Composable
private fun rememberRangeData(repository: AppRepository, from: String, to: String): RangeData {
    val services by remember(from, to) { repository.insights.serviceRecords(from, to) }.collectAsState(initial = emptyList())
    val fuels by remember(from, to) { repository.insights.fuelRecords(from, to) }.collectAsState(initial = emptyList())
    val maintenance by remember(from, to) { repository.insights.maintenanceRecords(from, to) }.collectAsState(initial = emptyList())
    val purchases by remember(from, to) { repository.insights.expenseRecords(from, to) }.collectAsState(initial = emptyList())
    val incomes by remember(from, to) { repository.insights.incomeRecords(from, to) }.collectAsState(initial = emptyList())
    return remember(services, fuels, maintenance, purchases, incomes) { RangeData(services, fuels, maintenance, purchases, incomes) }
}

private val SECTION_KINDS = listOf(ReportKind.SERVICES, ReportKind.INCOME, ReportKind.EXPENSE)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(
    repository: AppRepository,
    onOpenService: (ServiceEntity) -> Unit = {},
    onWorkReport: () -> Unit = {},
    /** 7.2.0: the company comparison row exists only while the owner has it turned on (hidden by default). */
    showWorkReport: Boolean = false,
    /** Board 10 header subtitle («۱ تا ۱۱ آذر ۱۴۰۵ | ۱۸ سرویس»), shown by the shell. */
    onHeader: (String) -> Unit = {},
    /** Incremented by the header share / filter icons. */
    shareRequests: Int = 0,
    filterRequests: Int = 0,
    /** Hoisted by the shell so filters and the open detail survive opening a record. */
    state: ReportUiState = rememberReportUiState(),
    /** 8.0.0: «ویرایش پروفایل» from the company-form sheet (driver code, plate and name live in the profile). */
    onOpenProfile: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current

    val today = remember { Jalali.todayString() }
    val ymd = remember { Jalali.parse(today) ?: Jalali.today() }
    val monthRange = remember { Jalali.monthRange(ymd.year, ymd.month) }

    val data = rememberRangeData(repository, state.from, state.to)
    val loans by remember { repository.loans() }.collectAsState(initial = emptyList())
    val installments by remember { repository.allLoanInstallments() }.collectAsState(initial = emptyList())
    val rates by repository.ratesByYear.collectAsState(initial = null)
    val tollRate: (Int) -> Double = remember(rates) { { year -> rates?.forYear(year)?.toll ?: 0.0 } }

    val range = ReportRange(state.from, state.to)
    val services = remember(data, range, state.serviceType, tollRate) {
        ReportBuilder.services(data.services, range, state.serviceType?.let { setOf(it) }, tollRate)
    }
    val income = remember(data, range, state.incomeFilter, tollRate) {
        ReportBuilder.income(data.services, data.incomes, range, state.incomeFilter, tollRate)
    }
    val expense = remember(data, range, state.expenseFilter, loans, installments, tollRate) {
        ReportBuilder.expenses(data.purchases, data.fuels, data.maintenance, loans, installments, data.services, range, state.expenseFilter, tollRate)
    }
    // 6.8.0 (round 16): tapping a service anywhere in Reports opens its details page (every type); editing is
    // one step further, from the details page's «ویرایش».
    var detailsKey by remember { mutableStateOf<RecordKey?>(null) }
    val openDetails: (ServiceEntity) -> Unit = { detailsKey = RecordKey(RecordKind.SERVICE, it.id) }
    // 6.8.0: the custom range lives behind the calendar segment of the range row (the old bottom section is gone).
    var rangeDialog by remember { mutableStateOf(false) }
    val detailWire = state.detail
    val detailReport = remember(data, range, detailWire, tollRate) {
        detailWire?.let { ReportBuilder.services(data.services, range, setOf(it), tollRate) }
    }

    /* ------------------------------------------------------------------ export plumbing */

    suspend fun writePdf(doc: ExportDocument): File = withContext(Dispatchers.IO) {
        File(context.cacheDir, "exports/${doc.fileStem}.pdf").also {
            it.parentFile?.mkdirs()
            PdfReportWriter().write(it, doc.title, doc.subtitle, pdfTables(doc))
        }
    }
    suspend fun writeXlsx(doc: ExportDocument): File = withContext(Dispatchers.IO) {
        File(context.cacheDir, "exports/${doc.fileStem}.xlsx").also {
            it.parentFile?.mkdirs()
            ReportExport.workbook(doc).write(it)
        }
    }
    fun share(pdf: Boolean, build: () -> ExportDocument) {
        scope.launch {
            runCatching {
                val doc = withContext(Dispatchers.Default) { build() }
                val file = if (pdf) writePdf(doc) else writeXlsx(doc)
                BackupFiles.shareFile(context, file, BackupFiles.mimeFor(file), if (pdf) "اشتراک گزارش PDF" else "اشتراک گزارش Excel")
            }.onSuccess { toast.show(if (pdf) "خروجی PDF آماده شد" else "خروجی Excel آماده شد") }
                .onFailure { toast.show(if (pdf) "ساخت خروجی PDF انجام نشد" else "ساخت خروجی Excel انجام نشد") }
        }
    }
    var pending by remember { mutableStateOf<(() -> ExportDocument)?>(null) }
    fun saveTo(uri: android.net.Uri?, pdf: Boolean) {
        val build = pending
        pending = null
        if (uri == null || build == null) { toast.show("ذخیره خروجی لغو شد"); return }
        scope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    val doc = build()
                    context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        if (pdf) writePdf(doc).inputStream().use { it.copyTo(out) } else ReportExport.workbook(doc).write(out)
                    } != null
                }
            }.getOrDefault(false)
            toast.show(when {
                ok && pdf -> "فایل PDF روی دستگاه ذخیره شد"
                ok -> "فایل Excel روی دستگاه ذخیره شد"
                pdf -> "ذخیره فایل PDF انجام نشد"
                else -> "ذخیره فایل Excel انجام نشد"
            })
        }
    }
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { saveTo(it, true) }
    val saveExcel = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { saveTo(it, false) }
    fun save(pdf: Boolean, build: () -> ExportDocument) {
        pending = build
        // Even the file name comes from the built document; build it off the main thread.
        scope.launch {
            val name = runCatching { withContext(Dispatchers.Default) { build().fileStem } }.getOrDefault("khodroyar-report")
            if (pdf) savePdf.launch("$name.pdf") else saveExcel.launch("$name.xlsx")
        }
    }

    val serviceFilterLabel = state.serviceType?.let { "نوع: ${ReportBuilder.typeLabel(it)}" } ?: "همهٔ انواع"
    val incomeFilterLabel = state.incomeFilter?.let { k -> "درآمد: ${income.options.firstOrNull { it.key == k }?.label ?: k}" } ?: "همهٔ درآمدها"
    val expenseFilterLabel = state.expenseFilter?.let { k -> "هزینه: ${expense.options.firstOrNull { it.key == k }?.label ?: k}" } ?: "همهٔ هزینه‌ها"
    fun sectionDoc(kind: ReportKind): () -> ExportDocument = {
        when (kind) {
            ReportKind.INCOME -> ReportExport.build(kind, null, income, null, true, incomeFilterLabel)
            ReportKind.EXPENSE -> ReportExport.build(kind, null, null, expense, true, expenseFilterLabel)
            else -> ReportExport.build(ReportKind.SERVICES, services, null, null, true, serviceFilterLabel)
        }
    }

    var sheet by remember { mutableStateOf<ReportKind?>(null) }
    var companyForm by rememberSaveable { mutableStateOf(false) }
    var sheetTypes by remember { mutableStateOf<Set<String>?>(null) }
    fun openSheet(kind: ReportKind, types: Set<String>?) { sheetTypes = types; sheet = kind }

    /* ------------------------------------------------------------------- header wiring */

    val listState = rememberLazyListState()
    val headerEnd = if (state.to > today && state.from <= today) today else state.to
    val subtitle = rangeSubtitle(state.from, headerEnd) + "  |  " + when (state.section) {
        1 -> "${money(income.lines.size)} رکورد درآمد"
        2 -> "${money(expense.lines.size)} رکورد هزینه"
        else -> tr("${money(services.total.count)} سرویس", "${services.total.count} trips")
    }
    LaunchedEffect(subtitle) { onHeader(subtitle) }
    // Only taps made while this screen is shown count (the counters outlive it in the shell).
    val shareSeen = remember { mutableIntStateOf(shareRequests) }
    val filterSeen = remember { mutableIntStateOf(filterRequests) }
    LaunchedEffect(shareRequests) {
        if (shareRequests != shareSeen.intValue) {
            shareSeen.intValue = shareRequests
            openSheet(SECTION_KINDS[state.section], state.serviceType?.let { setOf(it) })
        }
    }
    // 6.5.0: the header «فیلتر» (top-left, beside export) opens the report filter sheet. Before, it only scrolled
    // the list to the top, which looked like a dead button.
    var filterSheet by remember { mutableStateOf(false) }
    LaunchedEffect(filterRequests) {
        if (filterRequests != filterSeen.intValue) { filterSeen.intValue = filterRequests; state.detail = null; filterSheet = true }
    }
    BackHandler(enabled = state.detail != null) { state.detail = null }

    val presets = remember(today) {
        listOf(
            "week" to Jalali.weekRange(today),
            "month" to monthRange,
            "previous" to (Jalali.parse(Jalali.addMonths(today, -1))?.let { Jalali.monthRange(it.year, it.month) } ?: monthRange),
        )
    }

    if (detailWire != null && detailReport != null) {
        TypeDetail(
            wire = detailWire, report = detailReport, allOptions = services.options, state = state,
            onBack = { state.detail = null }, onOpenService = openDetails,
            onShare = { openSheet(ReportKind.SERVICES, setOf(detailWire)) },
            onPdf = { share(true) { ReportExport.build(ReportKind.SERVICES, detailReport, null, null, true, "نوع: ${ReportBuilder.typeLabel(detailWire)}") } },
            onExcel = { save(false) { ReportExport.build(ReportKind.SERVICES, detailReport, null, null, true, "نوع: ${ReportBuilder.typeLabel(detailWire)}") } },
        )
    } else LazyColumn(
        state = listState,
        modifier = Modifier.testTag("report-list"),
        contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = AppDimens.gutter, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        /* ------------------------------------------------ range row: هفته | این ماه | ماه قبل | سال ▾ | 📅 */
        item(key = "range") {
            val selectedPreset = presets.firstOrNull { it.second.first == state.from && it.second.second == state.to }?.first
            val fullYear = Jalali.parse(state.from)?.takeIf { it.month == 1 && it.day == 1 }?.year
                ?.takeIf { y -> state.to == Jalali.format(y, 12, Jalali.monthLength(y, 12)) }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("report-range"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val labels = mapOf("week" to tr("هفته", "Week"), "month" to tr("این ماه", "This month"), "previous" to tr("ماه قبل", "Last month"))
                presets.forEach { (key, r) ->
                    RangeSegment(labels.getValue(key), selectedPreset == key, Modifier.weight(1f).testTag("report-range-$key")) {
                        state.from = r.first; state.to = r.second
                    }
                }
                Box(Modifier.weight(1.25f)) {
                    var yearMenu by remember { mutableStateOf(false) }
                    val shownYear = fullYear ?: ymd.year
                    RangeSegment("${tr("سال", "Year")} $shownYear", fullYear != null, Modifier.fillMaxWidth().testTag("report-range-year"),
                        trailing = Icons.Outlined.KeyboardArrowDown) { yearMenu = true }
                    DropdownMenu(expanded = yearMenu, onDismissRequest = { yearMenu = false }) {
                        (ymd.year downTo ymd.year - 9).forEach { y ->
                            DropdownMenuItem(text = { Text("سال $y") }, modifier = Modifier.testTag("report-year-$y"), onClick = {
                                yearMenu = false; state.from = Jalali.format(y, 1, 1); state.to = Jalali.format(y, 12, Jalali.monthLength(y, 12))
                            })
                        }
                    }
                }
                RangeSegment(null, selectedPreset == null && fullYear == null, Modifier.width(52.dp).testTag("report-range-custom")) {
                    rangeDialog = true
                }
            }
        }

        /* --------------------------------------------------------- سرویس‌ها | درآمد | هزینه */
        item(key = "sections") {
            SectionTabs(state.section) { state.section = it }
        }

        /* --------------------------------------------------------------- chips with counts */
        item(key = "chips") {
            when (state.section) {
                1 -> ChipRow("report-income-filter", buildList<Triple<String?, String, Int>> {
                    add(Triple<String?, String, Int>(null, "همه", income.options.filter { it.key == ReportBuilder.ALL_SERVICES || it.key == ReportBuilder.ALL_PERSONAL }.sumOf { it.count }))
                    income.options.forEach { add(Triple(it.key, it.label, it.count)) }
                }, state.incomeFilter) { state.incomeFilter = it }
                2 -> ChipRow("report-expense-filter", buildList<Triple<String?, String, Int>> {
                    add(Triple<String?, String, Int>(null, "همه", expense.options.filter { o -> ExpenseCategory.entries.any { it.key == o.key } }.sumOf { it.count }))
                    expense.options.forEach { add(Triple(it.key, shortCategory(it.key, it.label), it.count)) }
                }, state.expenseFilter) { state.expenseFilter = it }
                else -> ChipRow("report-type-filter", buildList<Triple<String?, String, Int>> {
                    add(Triple<String?, String, Int>(null, "همه", services.options.sumOf { it.count }))
                    services.options.forEach { add(Triple(it.key, it.label, it.count)) }
                }, state.serviceType) { state.serviceType = it }
            }
        }

        when (state.section) {
            1 -> incomeItems(income, data, state, openDetails,
                caption = "خروجی گزارش درآمد با همین فیلترها",
                onPdf = { share(true, sectionDoc(ReportKind.INCOME)) }, onExcel = { save(false, sectionDoc(ReportKind.INCOME)) })
            2 -> expenseItems(expense, data, state,
                caption = "خروجی گزارش هزینه با همین فیلترها",
                onPdf = { share(true, sectionDoc(ReportKind.EXPENSE)) }, onExcel = { save(false, sectionDoc(ReportKind.EXPENSE)) })
            else -> {
                serviceItems(services, state,
                    caption = "خروجی همین فیلترها ($serviceFilterLabel، ${rangeShort(state.from, state.to)})",
                    onPdf = { share(true, sectionDoc(ReportKind.SERVICES)) }, onExcel = { save(false, sectionDoc(ReportKind.SERVICES)) })
                // 8.0.0: the company's own «صورت حساب کارکرد», next to the PDF / Excel exports.
                item(key = "company-form") { CompanyFormEntry { companyForm = true } }
            }
        }

        /* ---------------------------------------------------- unchanged: cost mix (stacked bar) */
        item(key = "cost-mix") {
            CostMix(data)
        }
        /* ----------------------------------------------------------- unchanged: work report */
        if (showWorkReport) item(key = "work-report") {
            Box(Modifier.testTag("open-work-report")) {
                ActionRow(title = "مقایسهٔ کارکرد شرکت", subtitle = "تاریخ و تعداد سرویس",
                    icon = Icons.Outlined.DocumentScanner, onClick = onWorkReport)
            }
        }
    }

    if (filterSheet) ReportFilterSheet(
        state = state, presets = presets, currentYear = ymd.year,
        serviceOptions = buildList {
            add(Triple<String?, String, Int>(null, "همه", services.options.sumOf { it.count }))
            services.options.forEach { add(Triple(it.key, it.label, it.count)) }
        },
        incomeOptions = buildList {
            add(Triple<String?, String, Int>(null, "همه", income.options.filter { it.key == ReportBuilder.ALL_SERVICES || it.key == ReportBuilder.ALL_PERSONAL }.sumOf { it.count }))
            income.options.forEach { add(Triple(it.key, it.label, it.count)) }
        },
        expenseOptions = buildList {
            add(Triple<String?, String, Int>(null, "همه", expense.options.filter { o -> ExpenseCategory.entries.any { it.key == o.key } }.sumOf { it.count }))
            expense.options.forEach { add(Triple(it.key, shortCategory(it.key, it.label), it.count)) }
        },
        onDismiss = { filterSheet = false; scope.launch { listState.animateScrollToItem(0) } },
    )
    sheet?.let { kind ->
        ExportSheet(
            repository = repository, initialKind = kind, initialTypes = sheetTypes, initialFrom = state.from, initialTo = state.to,
            incomeFilter = state.incomeFilter, expenseFilter = state.expenseFilter, loans = loans, installments = installments, tollRate = tollRate,
            incomeLabel = incomeFilterLabel, expenseLabel = expenseFilterLabel,
            onDismiss = { sheet = null },
            onSave = { pdf, build -> sheet = null; save(pdf, build) },
            onShare = { pdf, build -> sheet = null; share(pdf, build) },
        )
    }
    if (companyForm) {
        val start = Jalali.parse(state.from) ?: ymd
        CompanyFormSheet(repository, start.year, start.month, onDismiss = { companyForm = false },
            onOpenProfile = { companyForm = false; onOpenProfile() })
    }
    if (rangeDialog) CustomRangeDialog(state.from, state.to, onDismiss = { rangeDialog = false }) { f, t ->
        state.from = f; state.to = t; rangeDialog = false
    }
    detailsKey?.let { key ->
        RecordDetailsPage(
            repository = repository,
            key = key,
            onDismiss = { detailsKey = null },
            onEdit = { k ->
                detailsKey = null
                scope.launch { repository.service(k.id)?.let(onOpenService) }
            },
        )
    }
}

/** 6.8.0: «بازهٔ دلخواه» from the range row's calendar segment — the same two Jalali date fields as before. */
@Composable
private fun CustomRangeDialog(initialFrom: String, initialTo: String, onDismiss: () -> Unit, onApply: (String, String) -> Unit) {
    var from by remember { mutableStateOf(initialFrom) }
    var to by remember { mutableStateOf(initialTo) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.CalendarMonth, null) },
        title = { Text(tr("بازهٔ دلخواه", "Custom range")) },
        text = { DateFields(from, to, { from = it }, { to = it }, Modifier.testTag("report-date-fields")) },
        confirmButton = {
            TextButton(onClick = { if (to < from) onApply(to, from) else onApply(from, to) }, modifier = Modifier.testTag("report-range-apply")) {
                Text(tr("اعمال", "Apply"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("انصراف", "Cancel")) } },
        modifier = Modifier.testTag("report-range-dialog"),
    )
}

/* ======================================================================== R1: services */

private fun androidx.compose.foundation.lazy.LazyListScope.serviceItems(
    r: ServicesReport, state: ReportUiState, caption: String, onPdf: () -> Unit, onExcel: () -> Unit,
) {
    item(key = "services-hero") {
        val label = state.serviceType?.let { "درآمد سرویس‌های ${ReportBuilder.typeLabel(it)}" } ?: "درآمد همهٔ سرویس‌ها"
        HeroCard(label, r.total.income.toDouble(), Modifier.testTag("report-services-hero")) {
            Spacer(Modifier.height(14.dp))
            HeroTiles(listOf(
                Triple(Icons.Outlined.Tag, "تعداد", money(r.total.count)),
                Triple(Icons.Outlined.Timer, "ساعت", hoursText(r.total.hours)),
                Triple(Icons.Outlined.Route, "کیلومتر", money(r.total.km)),
                Triple(Icons.Outlined.Receipt, "جانبی", amountPlain(r.total.extras)),
            ))
        }
    }
    item(key = "services-types-title") {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("به تفکیک نوع سرویس", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val sortLabel = listOf("درآمد", "تعداد", "ساعت")[state.sort]
            TextButton(onClick = { state.sort = (state.sort + 1) % 3 }, modifier = Modifier.testTag("report-sort"),
                contentPadding = PaddingValues(horizontal = 6.dp)) {
                Icon(Icons.AutoMirrored.Outlined.Sort, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                Text("مرتب‌سازی: $sortLabel", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    val groups = when (state.sort) {
        1 -> r.groups.sortedWith(compareByDescending<TypeGroup> { it.count }.thenByDescending { it.income })
        2 -> r.groups.sortedWith(compareByDescending<TypeGroup> { it.hours }.thenByDescending { it.income })
        else -> r.groups
    }
    if (groups.isEmpty()) item(key = "services-empty") {
        PaperCard { Text("در این بازه سرویسی ثبت نشده است.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    groups.forEach { g ->
        item(key = "type-${g.wire}") {
            TypeRow(g, r.total.income) { state.detail = g.wire }
        }
    }
    item(key = "services-export") { ExportButtons(caption, onPdf, onExcel) }
}

@Composable
private fun TypeRow(g: TypeGroup, total: Long, onClick: () -> Unit) {
    val (icon, tone) = typeVisual(g.wire)
    val scheme = MaterialTheme.colorScheme
    PaperCard(Modifier.testTag("report-type-row-${g.wire}"), contentPadding = PaddingValues(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShapeIcon(icon, tone = tone, size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(g.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${money(g.count)} سرویس | ${hoursText(g.hours)} ساعت | ${money(g.km)} کم", style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(amount(g.income), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                Text("جانبی ${amount(g.extras)}", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.padding(start = 4.dp).size(20.dp), tint = scheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        ShareBar(if (total > 0) g.income.toFloat() / total else 0f, toneColors(tone).content)
    }
}

/* ===================================================================== R2: type detail */

@Composable
private fun TypeDetail(
    wire: String,
    report: ServicesReport,
    allOptions: List<com.khodroyar.app.core.reports.FilterOption>,
    state: ReportUiState,
    onBack: () -> Unit,
    onOpenService: (ServiceEntity) -> Unit,
    onShare: () -> Unit,
    onPdf: () -> Unit,
    onExcel: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val label = ReportBuilder.typeLabel(wire)
    val g = report.groups.firstOrNull()
    val (typeIcon, tone) = typeVisual(wire)
    Column(Modifier.fillMaxSize().testTag("report-detail")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = AppDimens.screenPadding, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = onBack, modifier = Modifier.testTag("report-detail-back")) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("بازگشت", "Back"))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("سرویس‌های $label", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${rangeShort(state.from, state.to)} | ${money(g?.count ?: 0)} سرویس", style = MaterialTheme.typography.labelLarge,
                    color = scheme.onSurfaceVariant, maxLines = 1)
            }
            IconButton(onClick = onShare, modifier = Modifier.testTag("report-detail-share")) { Icon(Icons.Outlined.IosShare, tr("اشتراک", "Share")) }
        }
        LazyColumn(
            Modifier.weight(1f).testTag("report-detail-list"),
            contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "pills") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val start = Jalali.parse(state.from)
                    Box {
                        var open by remember { mutableStateOf(false) }
                        DetailPill(rangeShort(state.from, state.to), Icons.Outlined.CalendarMonth, false, Modifier.testTag("report-detail-month"), dropdown = true) { open = true }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            val y = start?.year ?: Jalali.currentYear()
                            (1..12).forEach { m ->
                                DropdownMenuItem(text = { Text("${Jalali.monthName(m)} $y") }, onClick = {
                                    open = false; val (a, b) = Jalali.monthRange(y, m); state.from = a; state.to = b
                                })
                            }
                        }
                    }
                    Box {
                        var open by remember { mutableStateOf(false) }
                        DetailPill(label, typeIcon, true, Modifier.testTag("report-detail-type"), dropdown = true) { open = true }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            allOptions.forEach { o ->
                                DropdownMenuItem(text = { Text("${o.label} (${money(o.count)})") }, onClick = { open = false; state.detail = o.key })
                            }
                        }
                    }
                    val y = start?.year ?: Jalali.currentYear()
                    val yearEnd = Jalali.format(y, 12, Jalali.monthLength(y, 12))
                    val isYear = state.from == Jalali.format(y, 1, 1) && state.to == yearEnd
                    DetailPill("سال", Icons.Outlined.Event, isYear, Modifier.testTag("report-detail-year")) {
                        state.from = Jalali.format(y, 1, 1); state.to = yearEnd
                    }
                }
            }
            item(key = "kpis") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiTile("درآمد", amount(g?.income ?: 0L), "تومان", Icons.Outlined.Payments, Modifier.weight(1f).fillMaxHeight(), tone = Tone.POSITIVE)
                        KpiTile("تعداد سرویس", money(g?.count ?: 0), "رکورد", Icons.Outlined.Tag, Modifier.weight(1f).fillMaxHeight(), tone = Tone.PRIMARY)
                    }
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiTile("ساعت کارکرد", hoursText(g?.hours ?: 0.0), "جمع ساعتِ واردشده", Icons.Outlined.Timer, Modifier.weight(1f).fillMaxHeight(),
                            tone = Tone.WARNING)
                        KpiTile("کیلومتر", money(g?.km ?: 0.0), "کم", Icons.Outlined.Route, Modifier.weight(1f).fillMaxHeight(), tone = Tone.POSITIVE)
                    }
                }
            }
            item(key = "records-title") {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("رکوردها", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("جدیدترین اول", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                }
            }
            if (g == null) item(key = "empty") {
                PaperCard { Text("در این بازه سرویس «$label» ثبت نشده است.", color = scheme.onSurfaceVariant) }
            } else item(key = "records") {
                PaperCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    g.lines.forEachIndexed { i, line ->
                        if (i > 0) HorizontalDivider(color = scheme.outlineVariant)
                        DetailRecord(line.service, tone) { onOpenService(line.service) }
                    }
                }
            }
            if (g != null) item(key = "total") {
                Surface(shape = RoundedCornerShape(16.dp), color = scheme.surfaceContainer, modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("report-detail-total")) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("جمع $label", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(10.dp))
                        Text("${money(g.count)} سرویس | ${hoursText(g.hours)} ساعت | ${money(g.km)} کم | ${amount(g.income)}",
                            Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.End,
                            maxLines = 2)
                    }
                }
            }
        }
        HorizontalDivider(color = scheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = AppDimens.screenPadding, vertical = 10.dp).height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPdf, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("report-detail-pdf"), shape = RoundedCornerShape(50)) {
                Icon(Icons.Outlined.PictureAsPdf, null); Spacer(Modifier.width(6.dp))
                Text("PDF سرویس‌های $label", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(onClick = onExcel, modifier = Modifier.heightIn(min = AppDimens.buttonHeight).testTag("report-detail-excel"), shape = RoundedCornerShape(50)) {
                Icon(Icons.Outlined.GridOn, null); Spacer(Modifier.width(6.dp)); Text("Excel")
            }
        }
    }
}

@Composable
private fun DetailRecord(s: ServiceEntity, tone: Tone, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val d = Jalali.parse(s.date)
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp).testTag("report-record-${s.id}"),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(d?.let { Jalali.weekdayName(it.year, it.month, it.day) } ?: "", style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant, maxLines = 1)
            Text(d?.day?.toString() ?: s.date, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            val route = listOf(s.origin, s.destination).filter { it.isNotBlank() }.joinToString(" ← ").ifBlank { ReportBuilder.typeLabel(s.type) }
            Text(route, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${hoursText(s.hours)} ساعت", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1)
                Surface(shape = RoundedCornerShape(50), color = scheme.surfaceContainerHigh) {
                    Text("دستی", Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
                Text("| ${money(s.km)} کم | ${money(s.tollCount)} عوارضی", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(amount(s.income), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
            if (s.startTime.isNotBlank() || s.endTime.isNotBlank()) Text("${s.startTime.ifBlank { "--:--" }}–${s.endTime.ifBlank { "--:--" }}",
                style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun DetailPill(text: String, icon: ImageVector, selected: Boolean, modifier: Modifier, dropdown: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val pair = toneColors(Tone.POSITIVE)
    Surface(onClick = onClick, modifier = modifier.heightIn(min = 44.dp), shape = RoundedCornerShape(14.dp),
        color = if (selected) pair.container else scheme.surfaceContainerLowest, contentColor = if (selected) pair.content else scheme.onSurface,
        border = if (selected) null else BorderStroke(1.dp, scheme.outline)) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, Modifier.size(18.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (dropdown) Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(18.dp))
        }
    }
}

/* ========================================================================= R3: income */

private fun androidx.compose.foundation.lazy.LazyListScope.incomeItems(
    r: IncomeReport, data: RangeData, state: ReportUiState, onOpenService: (ServiceEntity) -> Unit,
    caption: String, onPdf: () -> Unit, onExcel: () -> Unit,
) {
    item(key = "income-hero") {
        val hero = heroColors()
        val personalColor = Color(0xFFB7BAE8)
        HeroCard("جمع درآمد", r.total, Modifier.testTag("report-income-hero")) {
            Spacer(Modifier.height(12.dp))
            StackedBar(listOf(ChartPart("سرویس", r.serviceTotal, hero.accent), ChartPart("شخصی", r.personalTotal, personalColor)), height = 10.dp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Legend("سرویس ${amountPlain(r.serviceTotal)}", hero.accent, hero.muted)
                Legend("شخصی ${amountPlain(r.personalTotal)}", personalColor, hero.muted)
            }
        }
    }
    item(key = "income-groups") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionRow("بر اساس منبع و نوع سرویس")
            PaperCard(Modifier.testTag("report-income-groups"), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                val scheme = MaterialTheme.colorScheme
                r.groups.forEachIndexed { i, grp ->
                    if (i > 0) HorizontalDivider(color = scheme.outlineVariant)
                    val isService = grp.key.startsWith("service:")
                    val (icon, tone) = if (isService) typeVisual(grp.key.removePrefix("service:")) else Icons.Outlined.Savings to Tone.NEUTRAL
                    val unit = if (isService) "سرویس" else "رکورد"
                    MoneyRow(icon, tone, grp.label, "${money(grp.count)} $unit | ${pct(grp.amount, r.total)}", amount(grp.amount), Modifier.testTag("report-income-${grp.key}"))
                }
                if (r.groups.isEmpty()) Text("در این بازه درآمدی ثبت نشده است.", Modifier.padding(vertical = 12.dp), color = scheme.onSurfaceVariant)
                HorizontalDivider(color = scheme.outlineVariant)
                TotalRow("جمع", amount(r.total))
            }
        }
    }
    item(key = "income-buckets") { BucketCard(r.buckets.map { it.label to it.amount }, state.from, state.to) }
    recordItems("income", r.lines, positive = true, onOpenService = onOpenService)
    item(key = "income-export") { ExportButtons(caption, onPdf, onExcel) }
}

/* ======================================================================== R4: expenses */

private fun androidx.compose.foundation.lazy.LazyListScope.expenseItems(
    r: ExpenseReport, data: RangeData, state: ReportUiState, caption: String, onPdf: () -> Unit, onExcel: () -> Unit,
) {
    item(key = "expense-hero") {
        val chart = appAccents.chart
        HeroCard("جمع هزینه‌ها", r.total, Modifier.testTag("report-expense-hero")) {
            Spacer(Modifier.height(12.dp))
            StackedBar(r.groups.map { grp -> ChartPart(grp.label, grp.amount, chart[categoryIndex(grp.key) % chart.size]) }, height = 10.dp)
        }
    }
    item(key = "expense-groups") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionRow("بر اساس دسته")
            PaperCard(Modifier.testTag("report-expense-groups"), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                val scheme = MaterialTheme.colorScheme
                r.groups.forEachIndexed { i, grp ->
                    if (i > 0) HorizontalDivider(color = scheme.outlineVariant)
                    val (icon, tone) = categoryVisual(grp.key)
                    val share = pct(grp.amount, r.total)
                    val sub = when (grp.key) {
                        ExpenseCategory.PURCHASE.key -> {
                            val cats = grp.lines.map { it.groupKey }.distinct().size
                            "${money(grp.count)} رکورد | ${money(cats)} دسته | $share"
                        }
                        ExpenseCategory.INSTALLMENT.key -> "${money(grp.count)} قسط پرداخت‌شده | $share"
                        ExpenseCategory.FUEL.key -> {
                            val ids = grp.lines.map { it.id }.toSet()
                            val liters = data.fuels.filter { it.id in ids }.sumOf { it.liters }
                            "${money(grp.count)} سوخت‌گیری | ${money(liters)} لیتر | $share"
                        }
                        else -> "${money(grp.count)} رکورد | $share"
                    }
                    MoneyRow(icon, tone, grp.label, sub, amount(grp.amount), Modifier.testTag("report-expense-${grp.key}"),
                        onClick = { state.expenseFilter = grp.key })
                }
                if (r.groups.isEmpty()) Text("در این بازه هزینه‌ای ثبت نشده است.", Modifier.padding(vertical = 12.dp), color = scheme.onSurfaceVariant)
                HorizontalDivider(color = scheme.outlineVariant)
                TotalRow("جمع", amount(r.total))
            }
        }
    }
    recordItems("expense", r.lines, positive = false, onOpenService = {})
    item(key = "expense-export") { ExportButtons(caption, onPdf, onExcel) }
}

/** «جزئیات رکوردها» with «همه (n)»: the first five, then all on demand. */
private fun androidx.compose.foundation.lazy.LazyListScope.recordItems(
    prefix: String, lines: List<MoneyLine>, positive: Boolean, onOpenService: (ServiceEntity) -> Unit,
) {
    item(key = "$prefix-records") {
        var all by rememberSaveable(prefix) { mutableStateOf(false) }
        val scheme = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionRow("جزئیات رکوردها", action = if (lines.size > 5 && !all) "همه (${money(lines.size)})" else null, onAction = { all = true })
            if (lines.isNotEmpty()) PaperCard(Modifier.testTag("report-$prefix-records"), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                (if (all) lines else lines.take(5)).forEachIndexed { i, l ->
                    if (i > 0) HorizontalDivider(color = scheme.outlineVariant)
                    RecordRow(l, positive) { l.service?.let(onOpenService) }
                }
            }
        }
    }
}

@Composable
private fun RecordRow(l: MoneyLine, positive: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (icon, tone) = when {
        l.service != null -> typeVisual(l.service.type)
        l.groupKey.startsWith("personal:") -> Icons.Outlined.Savings to Tone.NEUTRAL
        else -> categoryVisual(l.groupKey)
    }
    val d = Jalali.parse(l.date)
    val day = d?.let { "${Jalali.weekdayName(it.year, it.month, it.day)} ${it.day} ${Jalali.monthName(it.month)}" } ?: l.date
    val head = if (positive || l.title == l.kindLabel) l.title else "${l.kindLabel} ▎${l.title}"
    val detail = when {
        l.service != null -> listOf(l.detail, "${hoursText(l.hours)} ساعت", "${money(l.km)} کم").filter { it.isNotBlank() }.joinToString(" | ")
        positive -> listOf(l.detail, "درآمد شخصی").filter { it.isNotBlank() }.joinToString(" — ")
        else -> l.detail
    }
    val base = Modifier.fillMaxWidth()
    Row((if (l.service != null) base.clickable(onClick = onClick) else base).padding(vertical = 10.dp).testTag("report-line-${l.id}"),
        verticalAlignment = Alignment.CenterVertically) {
        ShapeIcon(icon, tone = tone, size = 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("$head | $day", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        if (positive) Text(if (LocalPrivacyMode.current) "••••••" else "+" + money(l.amount), color = appAccents.positive,
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        else NegativeAmount(l.amount)
    }
}

/* ===================================================================== R5: export sheet */

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ExportSheet(
    repository: AppRepository,
    initialKind: ReportKind,
    initialTypes: Set<String>?,
    initialFrom: String,
    initialTo: String,
    incomeFilter: String?,
    expenseFilter: String?,
    loans: List<com.khodroyar.app.data.db.LoanEntity>,
    installments: List<com.khodroyar.app.data.db.LoanInstallmentEntity>,
    tollRate: (Int) -> Double,
    incomeLabel: String,
    expenseLabel: String,
    onDismiss: () -> Unit,
    onSave: (Boolean, () -> ExportDocument) -> Unit,
    onShare: (Boolean, () -> ExportDocument) -> Unit,
) {
    var kind by remember { mutableStateOf(initialKind) }
    var types by remember { mutableStateOf(initialTypes) }
    var from by remember { mutableStateOf(initialFrom) }
    var to by remember { mutableStateOf(initialTo) }
    var pdf by remember { mutableStateOf(true) }
    var details by remember { mutableStateOf(true) }
    val data = rememberRangeData(repository, from, to)
    val range = ReportRange(from, to)
    val services = remember(data, range, types, tollRate) { ReportBuilder.services(data.services, range, types, tollRate) }
    val income = remember(data, range, incomeFilter, tollRate) { ReportBuilder.income(data.services, data.incomes, range, incomeFilter, tollRate) }
    val expense = remember(data, range, expenseFilter, loans, installments, tollRate) {
        ReportBuilder.expenses(data.purchases, data.fuels, data.maintenance, loans, installments, data.services, range, expenseFilter, tollRate)
    }
    val typeLabel = types?.joinToString("، ") { ReportBuilder.typeLabel(it) }
    val filterLabel = when (kind) {
        ReportKind.SERVICES -> typeLabel?.let { "نوع: $it" } ?: "همهٔ انواع"
        ReportKind.INCOME -> incomeLabel
        ReportKind.EXPENSE -> expenseLabel
        ReportKind.FULL -> listOf(typeLabel?.let { "سرویس‌ها: $it" } ?: "همهٔ انواع", incomeLabel, expenseLabel).joinToString("  |  ")
        ReportKind.BY_DATE -> (typeLabel?.let { "نوع: $it" } ?: "همهٔ سرویس‌ها و مأموریت‌ها") + "  |  به ترتیب تاریخ"
    }
    val build: () -> ExportDocument = {
        ReportExport.build(kind, if (kind == ReportKind.SERVICES || kind == ReportKind.FULL || kind == ReportKind.BY_DATE) services else null,
            if (kind == ReportKind.INCOME || kind == ReportKind.FULL) income else null,
            if (kind == ReportKind.EXPENSE || kind == ReportKind.FULL) expense else null, details, filterLabel)
    }
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp).testTag("report-export-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.IosShare, null, tint = scheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("خروجی گزارش", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("report-export-close")) { Icon(Icons.Outlined.Close, tr("بستن", "Close")) }
            }
            SheetLabel("چه گزارشی؟")
            PillSegmented(ReportKind.entries.toList(), kind, { it.label }, { kind = it }, Modifier.testTag("report-export-kind"))
            if (kind == ReportKind.SERVICES || kind == ReportKind.FULL || kind == ReportKind.BY_DATE) {
                SheetLabel("نوع سرویس (چندتایی)")
                FlowRow(Modifier.testTag("report-export-types"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = types == null, onClick = { types = null }, label = { Text("همه") },
                        leadingIcon = if (types == null) { { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) } } else null)
                    val wires = (services.options.map { it.key } + ServiceType.entries.map { it.wire }).distinct()
                    wires.forEach { w ->
                        val on = types?.contains(w) == true
                        FilterChip(selected = on, onClick = {
                            val next = (types ?: emptySet()).let { if (on) it - w else it + w }
                            types = next.ifEmpty { null }
                        }, label = { Text(ReportBuilder.typeLabel(w)) }, modifier = Modifier.testTag("report-export-type-$w"),
                            leadingIcon = if (on) { { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) } } else null)
                    }
                }
            }
            SheetLabel("بازهٔ تاریخ (شمسی)")
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                JalaliDateField("از", from, { from = it }, Modifier.weight(1f))
                JalaliDateField("تا", to, { to = it }, Modifier.weight(1f))
                Box {
                    var open by remember { mutableStateOf(false) }
                    val y = Jalali.parse(from)?.year ?: Jalali.currentYear()
                    OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.heightIn(min = 56.dp)) {
                        Text("سال $y", maxLines = 1); Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        val now = Jalali.currentYear()
                        (now downTo now - 9).forEach { yy ->
                            DropdownMenuItem(text = { Text("سال $yy") }, onClick = {
                                open = false; from = Jalali.format(yy, 1, 1); to = Jalali.format(yy, 12, Jalali.monthLength(yy, 12))
                            })
                        }
                    }
                }
            }
            SheetLabel("قالب")
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormatCard("PDF", "برای چاپ و ارسال", Icons.Outlined.PictureAsPdf, Tone.ERROR, pdf, Modifier.weight(1f).fillMaxHeight().testTag("report-export-pdf")) { pdf = true }
                FormatCard("Excel (XLSX)", "برای محاسبه", Icons.Outlined.GridOn, Tone.POSITIVE, !pdf, Modifier.weight(1f).fillMaxHeight().testTag("report-export-xlsx")) { pdf = false }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("جزئیات تک‌تک رکوردها", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Switch(checked = details, onCheckedChange = { details = it }, modifier = Modifier.testTag("report-export-details"))
            }
            val summary = when (kind) {
                ReportKind.SERVICES -> "شامل ${money(services.total.count)} سرویس${typeLabel?.let { " $it" } ?: ""}، ${hoursText(services.total.hours)} ساعت، ${money(services.total.income)} تومان"
                ReportKind.INCOME -> "شامل ${money(income.lines.size)} رکورد درآمد، ${money(income.total)} تومان"
                ReportKind.EXPENSE -> "شامل ${money(expense.lines.size)} رکورد هزینه، ${money(expense.total)} تومان"
                ReportKind.FULL -> "شامل ${money(services.total.count)} سرویس، درآمد ${money(income.total)} و هزینه ${money(expense.total)} تومان (جدا از هم)"
                ReportKind.BY_DATE -> "شامل ${money(services.total.count)} سرویس در ${money(services.groups.flatMap { it.lines }.map { it.service.date }.distinct().size)} روز، روزبه‌روز و همهٔ انواع پشت سر هم؛ ${money(services.total.income)} تومان"
            }
            InfoNote(summary, Icons.Outlined.Verified, Modifier.testTag("report-export-summary"))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onSave(pdf, build) }, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("report-export-save"),
                    shape = RoundedCornerShape(50)) {
                    Icon(Icons.Outlined.Download, null); Spacer(Modifier.width(6.dp)); Text("ذخیره روی دستگاه", maxLines = 1)
                }
                Button(onClick = { onShare(pdf, build) }, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("report-export-share"),
                    shape = RoundedCornerShape(50)) {
                    Icon(Icons.Outlined.Share, null); Spacer(Modifier.width(6.dp)); Text("ساخت و اشتراک", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun FormatCard(title: String, sub: String, icon: ImageVector, tone: Tone, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier = modifier.selectable(selected, role = Role.RadioButton, onClick = onClick), shape = RoundedCornerShape(18.dp),
        color = if (selected) scheme.primaryContainer.copy(alpha = 0.35f) else scheme.surfaceContainerLowest,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ShapeIcon(icon, tone = tone, size = 38.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(sub, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

/* ======================================================================= shared pieces */

@Composable
private fun SectionTabs(selected: Int, onSelect: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tabs = listOf(
        Triple("سرویس‌ها", Icons.Outlined.DirectionsCar, "services"),
        Triple("درآمد", Icons.AutoMirrored.Outlined.TrendingUp, "income"),
        Triple("هزینه", Icons.AutoMirrored.Outlined.TrendingDown, "expense"),
    )
    Surface(Modifier.fillMaxWidth().testTag("report-sections"), shape = RoundedCornerShape(50), color = scheme.surfaceContainer) {
        Row(Modifier.selectableGroup().padding(5.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            tabs.forEachIndexed { i, (label, icon, tag) ->
                val on = i == selected
                Surface(
                    modifier = Modifier.weight(1f).heightIn(min = 46.dp).clip(RoundedCornerShape(50))
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(i) }).testTag("report-section-$tag"),
                    shape = RoundedCornerShape(50), color = if (on) scheme.surfaceContainerLowest else Color.Transparent,
                    shadowElevation = if (on) 1.dp else 0.dp,
                ) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, Modifier.size(18.dp), tint = if (on) scheme.primary else scheme.onSurfaceVariant)
                        Spacer(Modifier.width(6.dp))
                        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            color = if (on) scheme.primary else scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChipRow(tag: String, options: List<Triple<String?, String, Int>>, selected: String?, onSelect: (String?) -> Unit) {
    val pair = toneColors(Tone.POSITIVE)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag(tag), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (key, label, count) ->
            val on = selected == key
            FilterChip(
                selected = on, onClick = { onSelect(key) },
                label = { Text("$label  ${money(count)}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = if (on) { { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) } } else null,
                shape = RoundedCornerShape(50),
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = pair.container, selectedLabelColor = pair.content,
                    selectedLeadingIconColor = pair.content),
                modifier = Modifier.testTag("$tag-${key ?: "all"}"),
            )
        }
    }
}

@Composable
private fun HeroCard(title: String, total: Double, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val hero = heroColors()
    GradientCard(brush = heroBrush(), contentPadding = 18.dp, modifier = modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
            Text(amount(total), color = hero.text, style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp, lineHeight = 46.sp),
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(8.dp))
            Text("تومان", color = hero.muted, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 6.dp))
        }
        content()
    }
}

@Composable
private fun HeroTiles(tiles: List<Triple<ImageVector, String, String>>) {
    val hero = heroColors()
    BoxWithConstraints {
        val perRow = if (maxWidth < 330.dp || LocalDensity.current.fontScale > 1.2f) 2 else 4
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tiles.chunked(perRow).forEach { row ->
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (icon, label, value) ->
                        Surface(Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(14.dp), color = hero.tile, contentColor = hero.text) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(icon, null, Modifier.size(14.dp), tint = hero.muted)
                                    Text(label, color = hero.muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                                Text(value, color = hero.text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Legend(text: String, color: Color, textColor: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(9.dp).background(color, RoundedCornerShape(2.dp)))
        Text(text, color = textColor, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
private fun ShareBar(fraction: Float, color: Color) {
    Box(Modifier.fillMaxWidth().height(6.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color, RoundedCornerShape(50)))
    }
}

@Composable
private fun MoneyRow(icon: ImageVector, tone: Tone, title: String, sub: String, value: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    Row((if (onClick != null) modifier.fillMaxWidth().clickable(onClick = onClick) else modifier.fillMaxWidth()).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ShapeIcon(icon, tone = tone, size = 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        if (onClick != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.padding(start = 4.dp).size(20.dp), tint = scheme.onSurfaceVariant)
    }
}

@Composable
private fun TotalRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun InfoNote(text: String, icon: ImageVector, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.background(scheme.surfaceContainer, RoundedCornerShape(16.dp))
        .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.labelMedium.copy(lineHeight = 20.sp), color = scheme.onSurfaceVariant)
    }
}

@Composable
private fun ExportButtons(caption: String, onPdf: () -> Unit, onExcel: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(caption, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPdf, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("report-pdf"), shape = RoundedCornerShape(50)) {
                Icon(Icons.Outlined.PictureAsPdf, null); Spacer(Modifier.width(6.dp)); Text(tr("خروجی PDF", "PDF Export"), maxLines = 1)
            }
            FilledTonalButton(onClick = onExcel, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("report-excel"), shape = RoundedCornerShape(50)) {
                Icon(Icons.Outlined.GridOn, null); Spacer(Modifier.width(6.dp)); Text(tr("خروجی Excel", "Excel Export"), maxLines = 1)
            }
        }
    }
}

/** 8.0.0: entry to the company-format statement (a wide card under the PDF / Excel buttons). */
@Composable
private fun CompanyFormEntry(onClick: () -> Unit) {
    PaperCard(modifier = Modifier.testTag("report-company-form"), contentPadding = PaddingValues(0.dp), onClick = onClick) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapeIcon(Icons.Outlined.TableChart, tone = Tone.SECONDARY, size = 40.dp)
            Column(Modifier.weight(1f)) {
                Text("فرم شرکت · صورت حساب کارکرد", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("همان جدول فرم شرکت برای یک ماه کامل · PDF و Excel", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TonePill("PDF · Excel", tone = Tone.SECONDARY)
        }
    }
}

/** «بر اساس تاریخ»: one bar per week, month or year of the range, in million toman. */
@Composable
private fun BucketCard(buckets: List<Pair<String, Double>>, from: String, to: String) {
    if (buckets.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val days = Jalali.daysBetween(from, to) + 1
    val kind = when { days <= 62 -> "هفتگی"; days <= 731 -> "ماهانه"; else -> "سالانه" }
    val caption = when {
        days <= 62 -> Jalali.parse(from)?.let { a -> Jalali.parse(to)?.takeIf { it.month == a.month && it.year == a.year }?.let { "میلیون تومان، به تفکیک روزهای ${Jalali.monthName(a.month)}" } }
            ?: "میلیون تومان، به تفکیک هفته"
        days <= 731 -> "میلیون تومان، به تفکیک ماه"
        else -> "میلیون تومان، به تفکیک سال"
    }
    val privacy = LocalPrivacyMode.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("بر اساس تاریخ", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(kind, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
        }
        PaperCard(Modifier.testTag("report-buckets")) {
            val max = buckets.maxOf { it.second }.takeIf { it > 0 } ?: 1.0
            val top = buckets.indexOfFirst { it.second == max && it.second > 0 }
            val scroll = buckets.size > 6
            Row(Modifier.fillMaxWidth().then(if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                buckets.forEachIndexed { i, (label, v) ->
                    val m = if (scroll) Modifier.width(44.dp) else Modifier.weight(1f)
                    Column(m, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (privacy) "•" else millions(v), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.fillMaxWidth(0.7f).height((100 * (v / max)).coerceAtLeast(4.0).dp)
                            .background(if (i == top) scheme.primary else scheme.primary.copy(alpha = 0.16f), RoundedCornerShape(12.dp)))
                        Spacer(Modifier.height(4.dp))
                        Text(label, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Text(caption, Modifier.fillMaxWidth().padding(top = 8.dp), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
        }
    }
}

/** Unchanged round-5 «ترکیب هزینه‌ها» card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CostMix(data: RangeData) {
    val chartColors = appAccents.chart
    val parts = ReportChartData.parts(true, data.fuels.sumOf { it.total }, data.maintenance.sumOf { it.cost }, data.purchases.sumOf { it.amount },
        data.services.sumOf { it.income.toDouble() }, data.incomes.sumOf { it.amount })
    val costTotal = parts.sumOf { it.value }
    PaperCard(Modifier.testTag("report-cost-mix")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("ترکیب هزینه‌ها", "Cost mix"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(amount(costTotal), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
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

/** Unchanged custom-range pair; stacked on narrow screens or large text. */
@Composable
private fun DateFields(from: String, to: String, onFrom: (String) -> Unit, onTo: (String) -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        if (maxWidth < 320.dp || LocalDensity.current.fontScale > 1.2f) {
            Column(verticalArrangement = Arrangement.spacedBy(AppDimens.gap)) {
                JalaliDateField("از تاریخ", from, onFrom)
                JalaliDateField("تا تاریخ", to, onTo)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(AppDimens.gap)) {
                JalaliDateField("از تاریخ", from, onFrom, Modifier.weight(1f))
                JalaliDateField("تا تاریخ", to, onTo, Modifier.weight(1f))
            }
        }
    }
}

/* ============================================================================ helpers */

private fun typeVisual(wire: String): Pair<ImageVector, Tone> =
    WizardTypes.firstOrNull { it.first.wire == wire }?.let { it.second to it.third } ?: (Icons.Outlined.DirectionsCar to Tone.NEUTRAL)

private fun categoryVisual(key: String): Pair<ImageVector, Tone> = when {
    key.startsWith(ExpenseCategory.PURCHASE.key) -> Icons.Outlined.ShoppingBag to Tone.WARNING
    key == ExpenseCategory.INSTALLMENT.key -> Icons.Outlined.AccountBalance to Tone.POSITIVE
    key == ExpenseCategory.FUEL.key -> Icons.Outlined.LocalGasStation to Tone.SECONDARY
    else -> Icons.Outlined.Build to Tone.ERROR
}

private fun categoryIndex(key: String): Int = when {
    key.startsWith(ExpenseCategory.PURCHASE.key) -> 2
    key == ExpenseCategory.INSTALLMENT.key -> 5
    key == ExpenseCategory.FUEL.key -> 1
    else -> 4
}

/** Chip labels: «اقساط» / «تعمیرات» for the long category names, sub-categories as they are. */
private fun shortCategory(key: String, label: String): String = when (key) {
    ExpenseCategory.INSTALLMENT.key -> "اقساط"
    ExpenseCategory.MAINTENANCE.key -> "تعمیرات"
    else -> label
}

/** Manual hours, up to two decimals (8.25 stays 8.25). */
private fun hoursText(v: Double): String = ReportBuilder.trim(v)

private fun pct(part: Double, total: Double): String =
    if (total <= 0) "۰٪" else String.format(Locale.US, "%.1f", part * 100 / total) + "٪"

private fun millions(v: Double): String =
    String.format(Locale.US, "%.1f", v / 1_000_000).removeSuffix(".0")

/** Grouped amount that respects privacy mode but is used inside sentences. */
@Composable
private fun amountPlain(v: Double): String = amount(v)

/** «آذر ۱۴۰۵» for a whole month, «سال ۱۴۰۵» for a whole year, else «from تا to». */
private fun rangeShort(from: String, to: String): String {
    val a = Jalali.parse(from) ?: return "$from تا $to"
    val b = Jalali.parse(to) ?: return "$from تا $to"
    return when {
        a.day == 1 && a.month == 1 && b.month == 12 && b.day == Jalali.monthLength(b.year, 12) && a.year == b.year -> "سال ${a.year}"
        a.day == 1 && a.year == b.year && a.month == b.month && b.day == Jalali.monthLength(b.year, b.month) -> "${Jalali.monthName(a.month)} ${a.year}"
        else -> "$from تا $to"
    }
}

/** PDF pages: each table's compact variant when it has one, then the notes. */
private fun pdfTables(doc: ExportDocument): List<PdfReportWriter.Table> {
    val tables = doc.tables.map { full ->
        val t = full.compact ?: full
        PdfReportWriter.Table(t.title, t.header, t.rows.map { r -> r.map(ReportExport::text) }, t.weights, t.footer?.map(ReportExport::text))
    }
    val notes = ReportExport.noteLines(doc)
    return if (notes.isEmpty()) tables else tables + PdfReportWriter.Table("توضیحات", listOf("توضیح"), notes.map { listOf(it) })
}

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

/** One cell of the board-10 range row; [label] null = the calendar (custom range) segment. */
@Composable
private fun RangeSegment(label: String?, selected: Boolean, modifier: Modifier, trailing: ImageVector? = null, onClick: () -> Unit) {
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
                if (trailing != null) { Spacer(Modifier.width(2.dp)); Icon(trailing, null, Modifier.size(16.dp)) }
            }
        }
    }
}


/**
 * 6.5.0 «فیلتر گزارش»: what the header filter icon was meant to do — one sheet for the report's section, date
 * range and the type / category filter of that section. Every choice applies at once (the screen behind updates);
 * «پاک کردن فیلترها» returns to this month, all records.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReportFilterSheet(
    state: ReportUiState,
    presets: List<Pair<String, Pair<String, String>>>,
    currentYear: Int,
    serviceOptions: List<Triple<String?, String, Int>>,
    incomeOptions: List<Triple<String?, String, Int>>,
    expenseOptions: List<Triple<String?, String, Int>>,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = scheme.surfaceContainerLowest,
        modifier = Modifier.testTag("report-filter-sheet")) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Tune, null, tint = scheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("فیلتر گزارش", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val month = presets.first { it.first == "month" }.second
                    state.from = month.first; state.to = month.second
                    state.serviceType = null; state.incomeFilter = null; state.expenseFilter = null
                }, modifier = Modifier.testTag("report-filter-reset")) { Text("پاک کردن فیلترها") }
            }
            Text("بخش", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            SectionTabs(state.section) { state.section = it }

            Text("بازهٔ زمانی", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            val labels = mapOf("week" to "این هفته", "month" to "این ماه", "previous" to "ماه قبل")
            val yearRange = Jalali.format(currentYear, 1, 1) to Jalali.format(currentYear, 12, Jalali.monthLength(currentYear, 12))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                presets.forEach { (key, r) ->
                    RangeSegment(labels.getValue(key), state.from == r.first && state.to == r.second,
                        Modifier.weight(1f).fillMaxHeight().testTag("report-filter-range-$key")) { state.from = r.first; state.to = r.second }
                }
                RangeSegment("امسال", state.from == yearRange.first && state.to == yearRange.second,
                    Modifier.weight(1f).fillMaxHeight().testTag("report-filter-range-year")) { state.from = yearRange.first; state.to = yearRange.second }
            }
            DateFields(state.from, state.to, { state.from = it }, { state.to = it }, Modifier.testTag("report-filter-dates"))

            val (title, options, selected) = when (state.section) {
                1 -> Triple("نوع درآمد", incomeOptions, state.incomeFilter)
                2 -> Triple("دستهٔ هزینه", expenseOptions, state.expenseFilter)
                else -> Triple("نوع سرویس", serviceOptions, state.serviceType)
            }
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Column(Modifier.selectableGroup().testTag("report-filter-options"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                options.forEach { (key, label, count) ->
                    val on = selected == key
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(if (on) scheme.secondaryContainer else Color.Transparent)
                        .selectable(on, role = Role.RadioButton) {
                            when (state.section) { 1 -> state.incomeFilter = key; 2 -> state.expenseFilter = key; else -> state.serviceType = key }
                        }
                        .heightIn(min = 48.dp).padding(horizontal = 10.dp).testTag("report-filter-option-${key ?: "all"}"),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = on, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(money(count), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                    }
                }
            }
            Button(onClick = onDismiss, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .testTag("report-filter-apply")) {
                Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("نمایش نتیجه")
            }
        }
    }
}
