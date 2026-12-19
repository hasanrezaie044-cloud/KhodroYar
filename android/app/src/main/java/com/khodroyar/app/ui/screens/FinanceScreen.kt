package com.khodroyar.app.ui.screens

import com.khodroyar.app.core.records.RecordKey
import com.khodroyar.app.core.records.RecordKind
import com.khodroyar.app.core.records.RecordDetails
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.TrendingDown
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import com.khodroyar.app.ui.theme.LocalDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.finance.LoanCalculator
import com.khodroyar.app.core.finance.FeeMode
import com.khodroyar.app.core.finance.LoanPlan
import com.khodroyar.app.core.finance.LoanPlanKind
import com.khodroyar.app.core.finance.LoanPlans
import com.khodroyar.app.core.finance.LoanPreset
import com.khodroyar.app.core.finance.PersonalIncomeCategory
import com.khodroyar.app.core.finance.PurchaseCategory
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.finance.LoanChartLabels
import androidx.compose.ui.platform.testTag
import com.khodroyar.app.data.db.LoanEntity
import com.khodroyar.app.data.db.ServiceTotals
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.heroBrush
import com.khodroyar.app.ui.theme.appAccents
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics

private enum class FinanceTab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    OVERVIEW("نمای کلی", Icons.Outlined.Dashboard), LOANS("وام و اقساط", Icons.Outlined.AccountBalance),
    PURCHASES("خرید شخصی", Icons.Outlined.ShoppingBag), INCOMES("درآمد شخصی", Icons.Outlined.Savings)
}

/**
 * Finance.
 *
 * The three legacy areas are all still here — monthly overview with month navigation,
 * loans with a real installment schedule, and the personal purchase / income ledgers
 * with their original categories.
 *
 * What changed:
 *  * the loans section leads with a proper financial dashboard (totals, paid, remaining,
 *    installment counts, what is due this month, the next payment) in a clear three-level
 *    hierarchy instead of a bare list;
 *  * every form is a full-screen panel inside the section rather than a bottom sheet, so
 *    the keyboard cannot cover the amount fields;
 *  * every amount field formats with thousands separators as you type;
 *  * category pickers are inline cards, not dropdowns.
 */
@Composable
fun FinanceScreen(
    repository: AppRepository,
    /** Opened from a calendar day: open the personal-expense form with this date. */
    quickDate: String? = null,
    onQuickDone: () -> Unit = {},
    /** Board 02 quick-add: "income" opens the personal-income form, "loan" the new-loan form, "installment" the loans tab. */
    quickAction: String? = null,
) {
    var tab by remember {
        mutableStateOf(when (quickAction) {
            "income" -> FinanceTab.INCOMES
            "loan", "installment" -> FinanceTab.LOANS
            else -> if (quickDate != null) FinanceTab.PURCHASES else FinanceTab.OVERVIEW
        })
    }
    val start = remember { Jalali.today() }
    var year by remember { mutableStateOf(start.year) }
    var month by remember { mutableStateOf(start.month) }
    val prefix = "$year/${month.toString().padStart(2, '0')}"

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = AppDimens.screenPadding, vertical = 8.dp)) {
            PillSegmented(
                options = FinanceTab.entries.toList(),
                selected = tab,
                label = { it.label },
                onSelect = { tab = it },
                // 6.5.0: the four section headings are icons (their names stay as TalkBack labels).
                icon = { it.icon },
            )
        }
        when (tab) {
            FinanceTab.OVERVIEW -> FinanceOverview(
                repository = repository,
                year = year, month = month, prefix = prefix,
                onPrevious = { if (month == 1) { month = 12; year -= 1 } else month -= 1 },
                onNext = { if (month == 12) { month = 1; year += 1 } else month += 1 },
                onPickMonth = { y, m -> year = y; month = m },
            )
            FinanceTab.LOANS -> LoansSection(repository, openForm = quickAction == "loan")
            FinanceTab.PURCHASES -> PurchasesSection(repository, year, quickDate, onQuickDone)
            FinanceTab.INCOMES -> IncomesSection(repository, year, openForm = quickAction == "income")
        }
    }
}

/* ------------------------------------------------------------------- overview */

@Composable
private fun FinanceOverview(
    repository: AppRepository,
    year: Int,
    month: Int,
    prefix: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPickMonth: (Int, Int) -> Unit = { _, _ -> },
) {
    var monthPicker by remember { mutableStateOf(false) }
    if (monthPicker) JalaliDrillPickerDialog(initialYear = year, initialMonth = month, pickDay = false,
        title = tr("انتخاب ماه", "Choose a month"), onDismiss = { monthPicker = false }) { y, m, _ -> monthPicker = false; onPickMonth(y, m) }
    val totals by remember(prefix) { repository.serviceTotals(prefix) }.collectAsState(initial = ServiceTotals())
    val monthServices by remember(prefix) { repository.services(prefix) }.collectAsState(initial = emptyList())
    val fuelCost by remember(prefix) { repository.fuelCost(prefix) }.collectAsState(initial = 0.0)
    val maintenanceCost by remember(prefix) { repository.maintenanceCost(prefix) }.collectAsState(initial = 0.0)
    val purchases by remember(prefix) { repository.personalExpenseTotal(prefix) }.collectAsState(initial = 0.0)
    val personalIncome by remember(prefix) { repository.personalIncomeTotal(prefix) }.collectAsState(initial = 0.0)
    val loans by repository.loans().collectAsState(initial = emptyList())
    val installmentRows by repository.allLoanInstallments().collectAsState(initial = emptyList())

    // Installments whose due date falls inside the displayed month.
    // 6.8.0: from the stored instalment rows (edited amounts / dates count); generated only for unstored loans.
    val installmentsDue = remember(loans, installmentRows, prefix) {
        loans.sumOf { loan ->
            val rows = installmentRows.filter { it.loanId == loan.id }
            if (rows.isNotEmpty()) rows.filter { it.dueDate.startsWith(prefix) }.sumOf { it.amount }
            else repository.loanSummary(loan).schedule.filter { it.dueDate.startsWith(prefix) }.sumOf { it.amount }
        }
    }
    val today = remember { Jalali.todayString() }
    // The next unpaid installment from today on (for the tip card).
    val next = remember(installmentRows, loans, today) {
        installmentRows.filter { it.paidDate.isBlank() && it.dueDate >= today }.minByOrNull { it.dueDate }
            ?.let { row -> Triple(loans.firstOrNull { it.id == row.loanId }?.title?.ifBlank { "وام" } ?: "وام", row.dueDate, row.amount) }
    }

    val income = totals.totalIncome + personalIncome
    val expenses = fuelCost + maintenanceCost + purchases + installmentsDue
    val profit = income - expenses
    val workDays = remember(monthServices) { monthServices.map { it.date }.distinct().size }
    val chart = appAccents.chart
    val parts = listOf(
        ChartPart("اقساط وام", installmentsDue.toDouble(), chart[1 % chart.size]),
        ChartPart("خرید شخصی", purchases, chart[2 % chart.size]),
        ChartPart("سوخت", fuelCost, chart[0]),
        ChartPart("تعمیرات", maintenanceCost, MaterialTheme.colorScheme.outline),
    )
    val monthName = Jalali.monthName(month)

    LazyColumn(
        Modifier.fillMaxSize().testTag("finance-overview"),
        contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 4.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MonthPill("$monthName $year", onPrevious, onNext, onPickMonth = { monthPicker = true })
                Spacer(Modifier.weight(1f))
                Text("${money(totals.count)} سرویس  |  ${money(workDays)} روز", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        item {
            val hero = heroColors()
            val salmon = if (LocalDarkTheme.current) Color(0xFFFFB4A8) else Color(0xFFF7B2A6)
            GradientCard(brush = heroBrush(), contentPadding = 20.dp, modifier = Modifier.testTag("finance-balance")) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("تراز این ماه", "This month's balance"), Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.titleSmall)
                    val positive = profit >= 0
                    Surface(shape = RoundedCornerShape(50), color = (if (positive) hero.accent else salmon).copy(alpha = 0.16f),
                        contentColor = if (positive) hero.accent else salmon) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (positive) "مثبت" else "منفی", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Icon(if (positive) Icons.AutoMirrored.Outlined.TrendingUp else Icons.AutoMirrored.Outlined.TrendingDown, null, Modifier.size(16.dp))
                        }
                    }
                }
                Text(amount(profit), color = hero.text, style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp, lineHeight = 52.sp),
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                Text("تومان  |  درآمد منهای هزینه و اقساط", color = hero.muted, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(16.dp))
                val top = maxOf(income, expenses).takeIf { it > 0 } ?: 1.0
                HeroBarLine(tr("درآمد", "Income"), income, (income / top).toFloat(), hero.accent, hero.track, hero.muted, hero.text)
                Spacer(Modifier.height(10.dp))
                HeroBarLine(tr("هزینه", "Expenses"), expenses, (expenses / top).toFloat(), salmon, hero.track, hero.muted, hero.text)
            }
        }
        item {
            PaperCard(Modifier.testTag("finance-expense-split"), contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("هزینه‌ها از کجا آمد؟", "Where did expenses go?"), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(amount(expenses), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Spacer(Modifier.height(14.dp))
                StackedBar(parts, height = 14.dp)
                Spacer(Modifier.height(10.dp))
                parts.forEach { part ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(part.color, RoundedCornerShape(3.dp)))
                        Spacer(Modifier.width(10.dp))
                        Text(part.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                        Text(if (part.value <= 0) "بدون هزینه" else percentLabel(part.value / expenses), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.weight(1f))
                        Text(amount(part.value), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
        val topPart = parts.maxByOrNull { it.value }?.takeIf { it.value > 0 && expenses > 0 }
        if (topPart != null || next != null) {
            item {
                val tip = buildAnnotatedString {
                    if (topPart != null) append("${topPart.label} ${percentLabel(topPart.value / expenses, decimals = 0)} هزینهٔ $monthName است. ")
                    if (next != null) {
                        append("قسط بعدی: ")
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(next.first) }
                        val d = Jalali.parse(next.second)
                        append("، ${d?.let { "${it.day} ${Jalali.monthName(it.month)}" } ?: next.second}، ${amount(next.third.toDouble())} تومان.")
                    }
                }
                TipCard(tip, Modifier.testTag("finance-tip"))
            }
        }
    }
}

@Composable
private fun HeroBarLine(label: String, value: Double, fraction: Float, color: Color, track: Color, muted: Color, text: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(56.dp), color = muted, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        Box(Modifier.weight(1f).height(14.dp).background(track, RoundedCornerShape(50))) {
            if (fraction > 0f) Box(Modifier.fillMaxWidth(fraction.coerceIn(0.03f, 1f)).fillMaxHeight().background(color, RoundedCornerShape(50)))
        }
        Spacer(Modifier.width(14.dp))
        Text(amount(value), color = text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Month total in millions for the donut centre («۳۸٫۴۵»); below a million the plain amount. */
@Composable
private fun compactMillions(value: Double): String {
    if (LocalPrivacyMode.current) return "••••"
    return if (value >= 1_000_000) String.format(java.util.Locale.US, "%.2f", value / 1_000_000).trimEnd('0').trimEnd('.').replace('.', '٫')
    else money(value)
}

private fun purchaseIcon(category: PurchaseCategory) = when (category) {
    PurchaseCategory.HOME -> Icons.Outlined.Weekend
    PurchaseCategory.FOOD -> Icons.Outlined.LocalGroceryStore
    PurchaseCategory.CLOTHING -> Icons.Outlined.Checkroom
    PurchaseCategory.HEALTH -> Icons.Outlined.MedicalServices
    PurchaseCategory.CIGARETTE -> Icons.Outlined.SmokingRooms
    PurchaseCategory.COFFEE -> Icons.Outlined.LocalCafe
    PurchaseCategory.RESTAURANT -> Icons.Outlined.Restaurant
    PurchaseCategory.TRANSPORT -> Icons.Outlined.DirectionsBus
    PurchaseCategory.ENTERTAINMENT -> Icons.Outlined.Celebration
    PurchaseCategory.EDUCATION -> Icons.Outlined.School
    PurchaseCategory.BILLS -> Icons.Outlined.Receipt
    PurchaseCategory.OTHER -> Icons.Outlined.ShoppingBag
}

/** «۵۷٫۷٪» style share label (Latin digits are remapped by the font). */
private fun percentLabel(fraction: Double, decimals: Int = 1): String {
    val v = (fraction * 100).coerceIn(0.0, 100.0)
    return if (decimals == 0) "${kotlin.math.round(v).toInt()}٪" else String.format(java.util.Locale.US, "%.${decimals}f", v).replace('.', '٫') + "٪"
}

@Composable
private fun MoneyLine(label: String, value: Double) {
    InfoRow(label, "${amount(value)} تومان")
}

/* ---------------------------------------------------------------------- loans */

/** Portfolio-level loan figures. Item 16's "most important numbers" come from here. */
private data class LoanPortfolio(
    val loanCount: Int,
    val principalTotal: Double,
    val totalWithInterest: Long,
    val paidAmount: Long,
    val remainingAmount: Long,
    val installmentTotal: Int,
    val paidInstallments: Int,
    val remainingInstallments: Int,
    val dueThisMonthAmount: Long,
    val dueThisMonthCount: Int,
    val nextTitle: String,
    val nextAmount: Long,
    val nextDate: String,
    val overdueCount: Int,
    val nextLoanId: String = "",
    val nextNumber: Int = 0,
    val activeLoans: Int = 0,
)

@Composable
private fun LoansSection(repository: AppRepository, openForm: Boolean = false) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val loans by repository.loans().collectAsState(initial = emptyList())
    val installmentRows by repository.allLoanInstallments().collectAsState(initial = emptyList())
    LaunchedEffect(loans) { loans.forEach { repository.ensureLoanSchedulePublic(it) } }
    var showForm by remember { mutableStateOf(openForm) }
    var editing by remember { mutableStateOf<LoanEntity?>(null) }
    var pendingDelete by remember { mutableStateOf<LoanEntity?>(null) }
    var installmentEditing by remember { mutableStateOf<com.khodroyar.app.data.db.LoanInstallmentEntity?>(null) }
    var details by remember { mutableStateOf<RecordKey?>(null) }

    val today = remember { Jalali.todayString() }
    val monthPrefix = remember(today) {
        Jalali.parse(today)?.let { "${it.year}/${it.month.toString().padStart(2, '0')}" } ?: ""
    }

    val portfolio = remember(loans, installmentRows, monthPrefix, today) {
        var principal = 0.0
        var total = 0L
        var paid = 0L
        var remaining = 0L
        var installments = 0
        var paidCount = 0
        var dueAmount = 0L
        var dueCount = 0
        var overdue = 0
        var nextTitle = ""
        var nextAmount = 0L
        var nextDate = ""
        var nextLoanId = ""
        var nextNumber = 0
        var active = 0
        for (loan in loans) {
            val generated = repository.loanSummary(loan).schedule
            val rows = installmentRows.filter { it.loanId == loan.id }.ifEmpty {
                generated.map { inst -> com.khodroyar.app.data.db.LoanInstallmentEntity(
                    id = "legacy-${loan.id}-${inst.index}", loanId = loan.id, number = inst.index,
                    amount = inst.amount, dueDate = inst.dueDate, paidDate = if (inst.paid) inst.dueDate else "",
                ) }
            }
            val open = rows.filter { it.paidDate.isBlank() }
            val paidRows = rows.filter { it.paidDate.isNotBlank() }
            if (open.isNotEmpty()) active += 1
            principal += loan.totalAmount
            total += rows.sumOf { it.amount }
            paid += paidRows.sumOf { it.amount }
            remaining += open.sumOf { it.amount }
            installments += rows.size
            paidCount += paidRows.size
            open.filter { it.dueDate.startsWith(monthPrefix) }.forEach { dueAmount += it.amount; dueCount += 1 }
            overdue += open.count { it.dueDate < today }
            val next = open.minByOrNull { it.dueDate }
            if (next != null && (nextDate.isEmpty() || next.dueDate < nextDate)) {
                nextDate = next.dueDate
                nextAmount = next.amount
                nextTitle = loan.title.ifBlank { "وام" }
                nextLoanId = loan.id
                nextNumber = next.number
            }
        }
        LoanPortfolio(
            loanCount = loans.size,
            principalTotal = principal,
            totalWithInterest = total,
            paidAmount = paid,
            remainingAmount = remaining,
            installmentTotal = installments,
            paidInstallments = paidCount,
            remainingInstallments = (installments - paidCount).coerceAtLeast(0),
            dueThisMonthAmount = dueAmount,
            dueThisMonthCount = dueCount,
            nextTitle = nextTitle,
            nextAmount = nextAmount,
            nextDate = nextDate,
            overdueCount = overdue,
            nextLoanId = nextLoanId,
            nextNumber = nextNumber,
            activeLoans = active,
        )
    }

    if (showForm) {
        LoanForm(
            repository = repository,
            editing = editing,
            onClose = { showForm = false; editing = null },
        )
        return
    }

    var sortByNext by rememberSaveable { mutableStateOf(true) }
    val paidToast = tr("قسط پرداخت‌شده ثبت شد", "Installment marked as paid")
    // Next open due date and remaining amount per loan, from the stored schedule (generated one for legacy loans).
    val loanOrder = remember(loans, installmentRows) {
        loans.associate { loan ->
            val rows = installmentRows.filter { it.loanId == loan.id }
            val open = if (rows.isNotEmpty()) rows.filter { it.paidDate.isBlank() }.map { it.dueDate to it.amount }
                else repository.loanSummary(loan).schedule.filter { !it.paid }.map { it.dueDate to it.amount }
            loan.id to ((open.minOfOrNull { it.first } ?: "9999/99/99") to open.sumOf { it.second })
        }
    }
    val sortedLoans = remember(loans, loanOrder, sortByNext) {
        if (sortByNext) loans.sortedBy { loanOrder[it.id]?.first ?: "9999/99/99" }
        else loans.sortedByDescending { loanOrder[it.id]?.second ?: 0L }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("loans-list-scroll"),
            contentPadding = PaddingValues(
                start = AppDimens.screenPadding,
                end = AppDimens.screenPadding,
                top = 4.dp,
                bottom = 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (loans.isEmpty()) {
                item {
                    EmptyState(
                        "وامی ثبت نشده",
                        "",
                        Icons.Outlined.AccountBalanceWallet,
                    )
                }
            } else {
                /* ------------------------------------- B-07: this month's installments */
                item(key = "loans-hero") {
                    LoansHero(portfolio, today, monthPrefix) {
                        if (portfolio.nextLoanId.isNotEmpty()) scope.launch {
                            repository.toggleInstallment(portfolio.nextLoanId, portfolio.nextNumber)
                            toast.show(paidToast)
                        }
                    }
                }
                item(key = "loans-kpis") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ValueTile(tr("جمع اصل وام‌ها", "Total principal"), amount(portfolio.principalTotal), Modifier.weight(1f))
                        ValueTile(tr("جمع سود", "Total interest"), amount((portfolio.totalWithInterest - portfolio.principalTotal).coerceAtLeast(0.0)), Modifier.weight(1f))
                    }
                }

                /* --------------------------------- active loans with progress rings */
                item(key = "loans-list-title") {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("وام‌های فعال", "Active loans"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = { sortByNext = !sortByNext }, modifier = Modifier.testTag("loans-sort")) {
                            Text(if (sortByNext) "مرتب‌سازی: قسط بعد" else "مرتب‌سازی: مانده", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                item(key = "loans-list") {
                    val ringColors = appAccents.chart
                    PaperCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                        sortedLoans.forEachIndexed { index, loan ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            key(loan.id) {
                            val savedInstallments by remember(loan.id) { repository.loanInstallments(loan.id) }.collectAsState(initial = emptyList())
                            LoanCard(
                                loan = loan,
                                repository = repository,
                                summary = repository.loanSummary(loan),
                                installments = savedInstallments,
                                ringColor = ringColors[index % ringColors.size],
                                onToggle = { number -> scope.launch { repository.toggleInstallment(loan.id, number) } },
                                onEditInstallment = { installmentEditing = it },
                                onDetails = { details = RecordKey(RecordKind.LOAN, loan.id) },
                                onInstallmentDetails = { details = RecordKey(RecordKind.INSTALLMENT, it.id) },
                                onEdit = { editing = loan; showForm = true },
                                onDelete = { pendingDelete = loan },
                            )
                            }
                        }
                    }
                }

                /* ------------------------- cash-flow forecast (next 6 months) */
                item { SectionTitle("پیش‌بینی اقساط", "۶ ماه آینده", Icons.Outlined.Timeline) }
                item { LoanCashFlowForecast(loans, repository) }

                /* ------------------------- level 2.5: month-by-month loan chart */
                item { SectionTitle("نمودار وام و اقساط", "به تفکیک ماه", Icons.Outlined.ShowChart) }
                item { LoanMonthlyChart(repository, loans) }

            }
        }
        RoundFab(tr("وام جدید", "New loan"), Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("loan-add")) { editing = null; showForm = true }
    }

    pendingDelete?.let { loan ->
        ConfirmDialog(
            title = "حذف وام",
            message = "وام «${loan.title}» و جدول اقساط آن حذف شود؟",
            confirmLabel = "حذف",
            destructive = true,
            onConfirm = {
                scope.launch {
                    repository.deleteLoan(loan.id)
                    toast.show("وام حذف شد")
                    pendingDelete = null
                }
            },
            onDismiss = { pendingDelete = null },
        )
    }
    details?.let { key ->
        val goneText = tr("این رکورد دیگر وجود ندارد", "This record no longer exists")
        RecordDetailsPage(
            repository = repository,
            key = key,
            onDismiss = { details = null },
            onEdit = {
                scope.launch {
                    when (key.kind) {
                        RecordKind.LOAN -> repository.loanById(key.id)?.let { details = null; editing = it; showForm = true }
                        // The installment dialog opens above the details page, which refreshes after save.
                        else -> repository.installmentById(key.id)?.let { installmentEditing = it }
                    } ?: toast.show(goneText)
                }
            },
        )
    }
    installmentEditing?.let { row ->
        LoanInstallmentEditDialog(row, onDismiss = { installmentEditing = null }, onSave = { updated ->
            scope.launch {
                val result = runCatching { repository.updateLoanInstallment(updated) }
                if (result.exceptionOrNull() is kotlinx.coroutines.CancellationException) throw result.exceptionOrNull()!!
                if (result.isSuccess) {
                    installmentEditing = null
                    toast.show("قسط ویرایش شد")
                } else {
                    toast.show("ویرایش قسط ذخیره نشد؛ تاریخ و مبلغ را بررسی کنید")
                }
            }
        })
    }
}

/** B-07 hero: this month's installments, active loans, wavy paid progress and the next-installment box. */
@Composable
private fun LoansHero(portfolio: LoanPortfolio, today: String, monthPrefix: String, onPaid: () -> Unit) {
    val hero = heroColors()
    val monthName = Jalali.parse("$monthPrefix/01")?.let { Jalali.monthName(it.month) } ?: ""
    GradientCard(brush = heroBrush(), contentPadding = 20.dp, modifier = Modifier.testTag("loans-hero")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("جمع اقساط $monthName", Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.titleSmall)
            Surface(shape = RoundedCornerShape(50), color = hero.tile.copy(alpha = 0.16f), contentColor = hero.text) {
                Text("${money(portfolio.activeLoans)} وام فعال", Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(amount(portfolio.dueThisMonthAmount), color = hero.text, fontWeight = FontWeight.Bold, maxLines = 1,
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp, lineHeight = 52.sp), modifier = Modifier.weight(1f, fill = false))
            Text("تومان", color = hero.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 10.dp))
        }
        val progress = if (portfolio.installmentTotal > 0) portfolio.paidInstallments.toFloat() / portfolio.installmentTotal else 0f
        WavyProgress(progress, Modifier.fillMaxWidth().padding(top = 14.dp), color = hero.accent, track = hero.track,
            contentDescription = "${portfolio.paidInstallments} از ${portfolio.installmentTotal} قسط پرداخت شده")
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("${money(portfolio.paidInstallments)} از ${money(portfolio.installmentTotal)} قسط پرداخت شده  |  ${(progress * 100).toInt()}٪",
                Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${money(portfolio.remainingInstallments)} قسط مانده", color = hero.muted, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        if (portfolio.nextDate.isNotEmpty()) {
            Surface(Modifier.fillMaxWidth().padding(top = 16.dp), shape = RoundedCornerShape(20.dp), color = Color.White.copy(alpha = 0.08f)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShapeIcon(Icons.Outlined.Event, tone = Tone.WARNING, shape = ExpressiveShapes.Cookie9, size = 44.dp)
                    Column(Modifier.weight(1f)) {
                        val days = Jalali.daysBetween(today, portfolio.nextDate)
                        val whenText = when {
                            days < 0 -> "${money(-days)} روز گذشته"
                            days == 0 -> "امروز"
                            else -> "${money(days)} روز دیگر"
                        }
                        Text("قسط بعدی  |  $whenText", color = if (days < 0) Color(0xFFFFB4A8) else hero.muted,
                            style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        val d = Jalali.parse(portfolio.nextDate)
                        Text("${portfolio.nextTitle}  |  ${d?.let { "${it.day} ${Jalali.monthName(it.month)}" } ?: portfolio.nextDate}",
                            color = hero.text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text("${amount(portfolio.nextAmount)} تومان", color = hero.text, style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Button(onClick = onPaid, shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = hero.accent, contentColor = Color(0xFF06302A)),
                        contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.heightIn(min = 44.dp).testTag("loan-next-paid")) {
                        Text("پرداخت شد", fontWeight = FontWeight.Bold, maxLines = 1)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Outlined.Check, null, Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

/**
 * One loan, as a collapsed strip.
 *
 * Closed it is a single bar: title, remaining balance and installment progress. Opened
 * it shows the full breakdown, the installment schedule with its checkboxes, and the
 * edit / delete actions — which are no longer icon buttons sitting on the strip itself,
 * so they cannot be hit by accident while scrolling.
 */
@Composable
private fun LoanCard(
    loan: LoanEntity,
    repository: AppRepository,
    summary: LoanCalculator.Summary,
    installments: List<com.khodroyar.app.data.db.LoanInstallmentEntity>,
    ringColor: Color,
    onToggle: (Int) -> Unit,
    onEditInstallment: (com.khodroyar.app.data.db.LoanInstallmentEntity) -> Unit,
    onDetails: () -> Unit,
    onInstallmentDetails: (com.khodroyar.app.data.db.LoanInstallmentEntity) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var scheduleOpen by remember(loan.id) { mutableStateOf(false) }
    val scheduleRows = remember(installments, summary) {
        installments.ifEmpty { summary.schedule.map { row -> com.khodroyar.app.data.db.LoanInstallmentEntity(
            id = "legacy-${loan.id}-${row.index}", loanId = loan.id, number = row.index, amount = row.amount,
            dueDate = row.dueDate, paidDate = if (row.paid) row.dueDate else "",
        ) } }
    }
    val paidRows = scheduleRows.filter { it.paidDate.isNotBlank() }
    val openRows = scheduleRows.filter { it.paidDate.isBlank() }
    val totalAmount = scheduleRows.sumOf { it.amount }
    val paidAmount = paidRows.sumOf { it.amount }
    val remainingAmount = openRows.sumOf { it.amount }
    val progress = if (scheduleRows.isEmpty()) 0f else paidRows.size.toFloat() / scheduleRows.size.toFloat()
    val next = openRows.minByOrNull { it.dueDate }

    var open by rememberSaveable(loan.id) { mutableStateOf(false) }
    // 6.5.0 «تسویه کامل»: hold the row 5 s. A colour sweep fills the card while the finger stays down; lifting,
    // scrolling or moving away cancels and rewinds it. Short taps (open/close) never start it, and a settled loan
    // ignores it. On completion every open installment, the final one included, is recorded as paid today.
    val settled = openRows.isEmpty()
    val sweep = remember(loan.id) { androidx.compose.animation.core.Animatable(0f) }
    var holding by remember(loan.id) { mutableStateOf(false) }
    var settling by remember(loan.id) { mutableStateOf(false) }
    var swallowTap by remember(loan.id) { mutableStateOf(false) }
    val holdScope = rememberCoroutineScope()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val toast = LocalToast.current
    val sweepColor = MaterialTheme.colorScheme.primaryContainer
    val settle: () -> Unit = {
        settling = true
        holdScope.launch {
            val closed = runCatching { repository.settleLoan(loan.id) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrDefault(-1)
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            toast.show(when {
                closed > 0 -> "«${loan.title.ifBlank { "وام" }}» تسویه شد · ${money(closed)} قسط پرداخت‌شده ثبت شد"
                closed == 0 -> "این وام قبلاً تسویه شده است"
                else -> "تسویه انجام نشد"
            })
            holding = false
            sweep.animateTo(0f, androidx.compose.animation.core.tween(450))
            settling = false
        }
    }
    val holdToSettle = if (settled) Modifier else Modifier
        .pointerInput(loan.id, openRows.size) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                swallowTap = false // a stale flag from a cancelled hold never eats this new tap
                val run = holdScope.launch {
                    kotlinx.coroutines.delay(400) // a normal tap is over by now
                    holding = true
                    swallowTap = true
                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    sweep.animateTo(1f, androidx.compose.animation.core.tween(4600, easing = androidx.compose.animation.core.LinearEasing))
                    settle()
                }
                val slop = viewConfiguration.touchSlop
                while (true) {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed || (change.position - down.position).getDistance() > slop) break
                }
                if (run.isActive && !settling) {
                    run.cancel()
                    holding = false
                    holdScope.launch { sweep.animateTo(0f, androidx.compose.animation.core.tween(250)) }
                }
            }
        }
        .semantics {
            customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("تسویه کامل وام") { settle(); true })
        }
    // B-07 row: progress ring, title + term, remaining and installment count, next due date. Tapping opens the
    // full breakdown, schedule and actions underneath (nothing from the old loan card was dropped).
    Row(
        Modifier.fillMaxWidth()
            .drawBehind {
                val p = sweep.value
                if (p > 0f) {
                    val w = size.width * p
                    val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - w else 0f
                    drawRoundRect(sweepColor, topLeft = androidx.compose.ui.geometry.Offset(x, 0f),
                        size = androidx.compose.ui.geometry.Size(w, size.height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()))
                }
            }
            .then(holdToSettle)
            .clickable(onClickLabel = if (open) "بستن" else "جزئیات وام") {
                if (swallowTap) swallowTap = false else open = !open
            }
            .padding(vertical = 12.dp).testTag("loan-row-${loan.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ProgressRing(progress, size = 52.dp, stroke = 5.dp, color = ringColor) {
            Text("${(progress * 100).toInt()}٪", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(loan.title.ifBlank { "وام" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text("${money(scheduleRows.size)} ماهه", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            if (holding) Text(
                "نگه دارید تا تسویه کامل… ${money(kotlin.math.ceil((1f - sweep.value) * 4.6f + 0.001f).toInt().coerceIn(0, 5))}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("loan-settle-hint-${loan.id}"))
            else Text("مانده ${amount(remainingAmount.toDouble())}  |  قسط ${money(paidRows.size)} از ${money(scheduleRows.size)}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        if (next != null) Column(horizontalAlignment = Alignment.Start) {
            Text("قسط بعد", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(shortDayLabel(next.dueDate), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        } else TonePill("تسویه", tone = Tone.POSITIVE)
    }
    if (open) Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(
            LoanPlans.parse(loan.notes)?.takeIf { !it.isLegacy }?.let { plan ->
                "${loan.date} · ${plan.kind.label} · اصل ${amount(loan.totalAmount)} · ${if (plan.kind.feeBased) "کارمزد" else "سود"} ${loan.interestPercent.trimNumber()}٪"
            } ?: "${loan.date} · اصل ${amount(loan.totalAmount)} · سود ${loan.interestPercent.trimNumber()}٪",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!settled) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.TouchApp, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp))
            Text("برای تسویهٔ کامل، کارت وام را ۵ ثانیه نگه دارید", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        Spacer(Modifier.height(8.dp))
        MoneyLine("مبلغ کل با سود", totalAmount.toDouble())
        MoneyLine("پرداخت‌شده", paidAmount.toDouble())
        MoneyLine("باقی‌مانده", remainingAmount.toDouble())
        next?.let { InfoRow("قسط بعدی", "${it.dueDate} · ${amount(it.amount)}") }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(7.dp),
            strokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
        Text(
            "${paidRows.size} از ${scheduleRows.size} قسط · ${(progress * 100).toInt()}٪",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { scheduleOpen = !scheduleOpen }) {
                Text(if (scheduleOpen) "بستن جدول اقساط" else "نمایش جدول اقساط")
            }
            TextButton(onClick = onDetails, modifier = Modifier.testTag("loan-details-${loan.id}")) {
                Icon(Icons.Outlined.Description, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("جزئیات کامل", "Full details"))
            }
        }
        if (scheduleOpen) {
            val today = Jalali.todayString()
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                scheduleRows.forEach { installment ->
                    val paid = installment.paidDate.isNotBlank()
                    val overdue = !paid && installment.dueDate < today
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = paid, onCheckedChange = { onToggle(installment.number) })
                        // Saved rows open their own details page; legacy (unsaved) rows have no id yet.
                        val stored = !installment.id.startsWith("legacy-")
                        Column(Modifier.weight(1f).then(if (stored) Modifier.clickable(onClickLabel = "جزئیات قسط") { onInstallmentDetails(installment) } else Modifier)
                            .padding(vertical = 4.dp)) {
                            Text("قسط ${installment.number} · ${installment.dueDate}", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            Text(when { paid -> "پرداخت‌شده · ${installment.paidDate}"; overdue -> "سررسید گذشته"; else -> "پرداخت‌نشده" },
                                color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall)
                        }
                        Text(amount(installment.amount.toDouble()), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        IconButton(onClick = { onEditInstallment(installment) }) { Icon(Icons.Outlined.Edit, "ویرایش قسط") }
                    }
                }
            }
        }
        RecordAttachmentsPanel(repository, "loan", loan.id)
        Spacer(Modifier.height(AppDimens.gap))
        Row(horizontalArrangement = Arrangement.spacedBy(AppDimens.gap)) {
            Button(
                onClick = onEdit,
                modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight),
                shape = FieldShape,
            ) {
                Icon(Icons.Outlined.Edit, null)
                Spacer(Modifier.width(8.dp))
                Text(tr("ویرایش", "Edit"))
            }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight),
                shape = FieldShape,
            ) {
                Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(8.dp))
                Text(tr("حذف", "Delete"), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** One bucket of the loan chart: a Jalali month with what is due and what came in. */
private data class LoanMonthPoint(
    val prefix: String,
    val label: String,
    val installmentAmount: Double,
    val receivedAmount: Double,
    val installmentCount: Int,
    val isCurrent: Boolean,
)

/**
 * Month-by-month loan picture: how much installment falls in each month, and which
 * months a loan was actually received (the highlighted dots). Window is three months
 * back and eight forward, which covers "what did I take, and what do I owe when".
 */
@Composable
private fun LoanMonthlyChart(repository: AppRepository, loans: List<LoanEntity>) {
    val today = remember { Jalali.todayString() }
    val points: List<LoanMonthPoint> = remember(loans, today) {
        val now = Jalali.parse(today)
        if (now == null) {
            emptyList()
        } else {
            val currentPrefix = Jalali.format(now.year, now.month, 1).substring(0, 7)
            val schedules = loans.map { loan -> loan to repository.loanSummary(loan).schedule }
            LoanChartLabels.window(today).map { prefix ->
                val monthNumber = prefix.substringAfter('/').toIntOrNull() ?: 1
                var due = 0.0
                var count = 0
                for ((_, schedule) in schedules) {
                    schedule.filter { it.dueDate.startsWith(prefix) }.forEach {
                        due += it.amount.toDouble()
                        count += 1
                    }
                }
                val received = loans.filter { it.date.startsWith(prefix) }.sumOf { it.totalAmount }
                LoanMonthPoint(
                    prefix = prefix,
                    label = Jalali.monthName(monthNumber),
                    installmentAmount = due,
                    receivedAmount = received,
                    installmentCount = count,
                    isCurrent = prefix == currentPrefix,
                )
            }
        }
    }

    if (points.isEmpty() || points.all { it.installmentAmount <= 0.0 && it.receivedAmount <= 0.0 }) {
        InsufficientData("داده‌ای برای نمودار وام وجود ندارد")
        return
    }

    val markers = points.indices.filter { points[it].receivedAmount > 0.0 }.toSet()
    val currentPoint = points.firstOrNull { it.isCurrent }

    SurfaceCard {
        Text(
            "قسط هر ماه",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "${amount(currentPoint?.installmentAmount ?: 0.0)} تومان در ${
                currentPoint?.let { Jalali.monthName(Jalali.parse(it.prefix + "/01")?.month ?: 1) } ?: ""
            }",
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(AppDimens.gutter))
        // Time always runs oldest→newest left to right (data order, never a mirrored RTL
        // axis); captions are month names only and are thinned so they never overlap.
        SmoothLineChart(
            labels = points.map { "${it.label} ${it.prefix.take(4)}" },
            axisLabels = points.map { LoanChartLabels.axis(it.prefix) },
            values = points.map { it.installmentAmount },
            markers = markers,
            masked = LocalPrivacyMode.current,
            valueText = { money(it) + " تومان" },
            timelineDirection = androidx.compose.ui.unit.LayoutDirection.Ltr,
            modifier = Modifier.testTag("loan-monthly-chart"),
        )
    }
}

/**
 * Loan form as a full-screen panel. It used to be a bottom sheet, which put the amount
 * fields directly under the keyboard.
 */
@Composable
private fun LoanForm(repository: AppRepository, editing: LoanEntity?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    // 6.8.0: the repayment plan lives in a marker line of the notes; the user only ever sees their own notes.
    val storedPlan = remember(editing?.id) { LoanPlans.parse(editing?.notes) }
    var title by remember { mutableStateOf(editing?.title ?: "") }
    var date by remember { mutableStateOf(editing?.date ?: Jalali.todayString()) }
    var principal by remember { mutableStateOf(editing?.totalAmount?.trimNumber()?.digitsOnly() ?: "") }
    var interest by remember { mutableStateOf(editing?.interestPercent?.trimNumber() ?: "0") }
    var count by remember { mutableStateOf(editing?.installmentsCount?.toString() ?: "12") }
    var notes by remember { mutableStateOf(LoanPlans.userNotes(editing?.notes)) }
    var kind by remember { mutableStateOf(storedPlan?.kind ?: LoanPlanKind.SIMPLE) }
    var feeMode by remember { mutableStateOf(storedPlan?.feeMode ?: FeeMode.YEARLY) }
    var grace by remember { mutableStateOf(storedPlan?.graceMonths?.takeIf { it > 0 }?.toString() ?: "") }
    var customFirstDue by remember { mutableStateOf(storedPlan?.firstDue?.isNotBlank() == true) }
    var firstDue by remember { mutableStateOf(storedPlan?.firstDue?.ifBlank { null } ?: Jalali.addMonths(editing?.date ?: Jalali.todayString(), 1)) }
    var firstAmount by remember { mutableStateOf(storedPlan?.firstAmount?.takeIf { it > 0 }?.toString() ?: "") }
    // A legacy loan's «قسط دلخواه» (fixed monthly) is the same thing as the bank's regular monthly amount.
    var regular by remember { mutableStateOf(storedPlan?.regularAmount?.takeIf { it > 0 }?.toString()
        ?: editing?.monthlyInstallment?.takeIf { it > 0 }?.trimNumber()?.digitsOnly() ?: "") }
    var every by remember { mutableStateOf(storedPlan?.periodicEvery?.takeIf { it > 0 }?.toString() ?: "") }
    var everyAmount by remember { mutableStateOf(storedPlan?.periodicAmount?.takeIf { it > 0 }?.toString() ?: "") }
    var bankOpen by remember { mutableStateOf(storedPlan?.hasCustomAmounts == true || customFirstDue) }

    val principalValue = principal.asDouble()
    val interestValue = interest.asDouble()
    val countValue = count.asInt().coerceAtLeast(1)
    val plan = LoanPlan(
        kind = kind, feeMode = feeMode, graceMonths = grace.asInt().coerceIn(0, 60),
        firstDue = if (customFirstDue && LoanPlans.validDate(firstDue)) firstDue else "",
        firstAmount = firstAmount.asDouble().toLong(), regularAmount = regular.asDouble().toLong(),
        periodicEvery = every.asInt().coerceIn(0, 120), periodicAmount = everyAmount.asDouble().toLong(),
    )
    // A simple loan whose only bank figure is a regular amount is exactly the pre-6.8.0 «قسط دلخواه».
    val legacyFixed = kind == LoanPlanKind.SIMPLE && plan.copy(regularAmount = 0).isLegacy
    val effectivePlan: LoanPlan? = if (legacyFixed) null else plan
    val preview = remember(date, principalValue, interestValue, countValue, effectivePlan, legacyFixed, regular) {
        val sched = LoanCalculator.schedule(date, principalValue, interestValue, countValue, emptyList(), plan = effectivePlan)
        val fixed = regular.asDouble().toLong()
        if (!legacyFixed || fixed <= 0 || sched.isEmpty()) sched
        else {
            val total = LoanCalculator.totalWithInterest(principalValue, interestValue)
            sched.mapIndexed { i, it -> it.copy(amount = if (i == sched.lastIndex) total - fixed * (sched.size - 1) else fixed) }
        }
    }
    val total = preview.sumOf { it.amount }.takeIf { preview.isNotEmpty() } ?: LoanCalculator.totalWithInterest(principalValue, interestValue)
    val firstInst = preview.firstOrNull()?.amount ?: 0L
    val typical = preview.drop(1).groupingBy { it.amount }.eachCount().maxByOrNull { it.value }?.key ?: firstInst
    val feeWord = if (kind.feeBased) "کارمزد" else "سود"

    fun applyPreset(p: LoanPreset) {
        kind = p.kind; feeMode = p.feeMode
        if (p.amount > 0) principal = p.amount.toLong().toString()
        count = p.months.toString(); interest = p.rate.trimNumber()
        grace = p.graceMonths.takeIf { it > 0 }?.toString() ?: ""
        if (title.isBlank() || LoanPlanKind.entries.any { title == it.label } || LoanPlans.CHILDBEARING.any { title == "وام فرزندآوری (${it.label})" }) {
            title = if (p.kind == LoanPlanKind.CHILDBEARING) "وام فرزندآوری (${p.label})" else p.kind.label
        }
    }

    fun save() {
        if (principalValue <= 0) { toast.show("مبلغ وام را وارد کنید"); return }
        if ((every.asInt() > 0) != (everyAmount.asDouble() > 0)) { toast.show("برای قسط‌های دوره‌ای هم «هر چند قسط» و هم مبلغ را وارد کنید"); return }
        val storedNotes = LoanPlans.encode(notes.trim(), effectivePlan)
        val monthly = if (legacyFixed) regular.asDouble() else 0.0
        scope.launch {
            if (editing == null) {
                repository.addLoan(title.trim().ifBlank { "وام" }, principalValue, interestValue, date, countValue, monthly, storedNotes)
                toast.show("وام ثبت شد")
            } else {
                repository.updateLoan(editing.id, title.trim().ifBlank { "وام" }, principalValue, interestValue, date, countValue, monthly, storedNotes)
                toast.show("وام ویرایش شد")
            }
            onClose()
        }
    }

    // 6.6.0 (round 11 board 3): one card with paired fields, installment chips, and the dark preview hero.
    // 6.8.0: + the loan type (bank presets), the fee mode and the bank's own figures.
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .clearFocusOnTap()
                .padding(horizontal = AppDimens.screenPadding)
                .padding(top = AppDimens.gutter, bottom = AppDimens.gutter)
                .testTag("loan-form"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            R11Card {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShapeIcon(Icons.Outlined.AccountBalance, tone = Tone.PRIMARY, shape = ExpressiveShapes.Cookie9, size = 38.dp)
                    Column(Modifier.weight(1f)) {
                        Text(if (editing != null) "ویرایش وام" else "ثبت وام جدید", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("نوع وام را انتخاب کنید تا اقساط مثل جدول بانک حساب شود", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(10.dp))
                R11ChipRow("نوع:", Modifier.testTag("loan-kind")) {
                    R11Chip(LoanPlanKind.SIMPLE.label, kind == LoanPlanKind.SIMPLE, Modifier.testTag("loan-kind-simple")) { kind = LoanPlanKind.SIMPLE }
                    R11Chip(LoanPlans.MARRIAGE.label, kind == LoanPlanKind.MARRIAGE, Modifier.testTag("loan-kind-marriage")) { applyPreset(LoanPlans.MARRIAGE) }
                    R11Chip(LoanPlanKind.CHILDBEARING.label, kind == LoanPlanKind.CHILDBEARING, Modifier.testTag("loan-kind-childbearing")) { applyPreset(LoanPlans.CHILDBEARING.first()) }
                    R11Chip(LoanPlans.QARZ.label, kind == LoanPlanKind.QARZ, Modifier.testTag("loan-kind-qarz")) {
                        kind = LoanPlanKind.QARZ; if (interestValue <= 0.0) interest = "4"
                    }
                    R11Chip(LoanPlans.MURABAHA.label, kind == LoanPlanKind.MURABAHA, Modifier.testTag("loan-kind-murabaha")) {
                        kind = LoanPlanKind.MURABAHA; if (interestValue <= 0.0) interest = "23"
                    }
                }
                if (kind == LoanPlanKind.CHILDBEARING) {
                    Spacer(Modifier.height(6.dp))
                    R11ChipRow("فرزند:", Modifier.testTag("loan-child")) {
                        LoanPlans.CHILDBEARING.forEachIndexed { i, p ->
                            R11Chip(p.label, principalValue == p.amount && countValue == p.months, Modifier.testTag("loan-child-${i + 1}")) { applyPreset(p) }
                        }
                    }
                }
                val hint = when (kind) {
                    LoanPlanKind.MARRIAGE -> LoanPlans.MARRIAGE.hint
                    LoanPlanKind.CHILDBEARING -> "کارمزد حداکثر ۴٪، ${money(grace.asInt())} ماه تنفس پیش از اولین قسط، بدون نیاز به سپرده."
                    LoanPlanKind.QARZ -> "قرض‌الحسنه: به‌جای سود، کارمزد (معمولاً ۴٪) گرفته می‌شود."
                    LoanPlanKind.MURABAHA -> "مرابحه و تسهیلات عادی: اقساط مساوی (فرمول اقساط بانکی) با نرخ سالانه، معمولاً ۲۳٪."
                    LoanPlanKind.SIMPLE -> null
                }
                if (hint != null) Text(hint, Modifier.padding(top = 6.dp).testTag("loan-kind-hint"),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                R11TextTile("عنوان وام", title, { title = it }, placeholder = "مثلاً وام خرید خودرو")
                Spacer(Modifier.height(AppDimens.gap))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.weight(1f)) { MoneyField("مبلغ اصل وام", principal, { principal = it }) }
                    Box(Modifier.weight(1f)) { JalaliDateField("تاریخ دریافت", date, { date = it }) }
                }
                Spacer(Modifier.height(AppDimens.gap))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { NumberField(if (kind.feeBased) "کارمزد سالانه" else "درصد سود", interest, { interest = it }, suffix = "٪") }
                    Box(Modifier.weight(1f)) { NumberField("تعداد اقساط", count, { count = it }) }
                    if (kind.feeBased) Box(Modifier.weight(1f)) {
                        NumberField("ماه تنفس", grace, { grace = it }, Modifier.testTag("loan-grace"), suffix = "ماه", imeAction = ImeAction.Done)
                    }
                }
                Spacer(Modifier.height(8.dp))
                R11ChipRow("اقساط:") {
                    (if (kind == LoanPlanKind.MARRIAGE) listOf(12, 36, 60, 120) else listOf(12, 24, 36, 60)).forEach { n ->
                        R11Chip("${money(n)} ماه", countValue == n && count.isNotBlank(), Modifier.testTag("loan-count-$n")) { count = n.toString() }
                    }
                }
                if (kind.feeBased) {
                    Spacer(Modifier.height(6.dp))
                    R11ChipRow("دریافت کارمزد:", Modifier.testTag("loan-fee")) {
                        FeeMode.entries.forEach { m ->
                            R11Chip(m.label, feeMode == m, Modifier.testTag("loan-fee-${m.wire}")) { feeMode = m }
                        }
                    }
                }
                Spacer(Modifier.height(AppDimens.gap))
                R11TextTile("یادداشت وام", notes, { notes = it }, placeholder = "اختیاری", singleLine = false)
            }

            // The bank's own table: when given, these figures are the schedule (the bank's table is final).
            R11Card(Modifier.testTag("loan-bank")) {
                Row(Modifier.fillMaxWidth().clickable { bankOpen = !bankOpen }.testTag("loan-bank-toggle"), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.ReceiptLong, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("ارقام جدول بانک (اختیاری)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("تاریخ و مبلغ قسط اول، قسط ماهانه و قسط‌های بزرگ‌تر دوره‌ای", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(if (bankOpen) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, null)
                }
                if (bankOpen) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("تاریخ اولین قسط با جدول بانک", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = customFirstDue, onCheckedChange = { customFirstDue = it }, modifier = Modifier.testTag("loan-first-due-switch"))
                    }
                    if (customFirstDue) JalaliDateField("تاریخ اولین قسط", firstDue, { firstDue = it }, Modifier.testTag("loan-first-due"))
                    Spacer(Modifier.height(AppDimens.gap))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                        Box(Modifier.weight(1f)) { MoneyField("مبلغ قسط اول", firstAmount, { firstAmount = it }, Modifier.testTag("loan-first-amount")) }
                        Box(Modifier.weight(1f)) { MoneyField("قسط ماهانه", regular, { regular = it }, Modifier.testTag("loan-regular")) }
                    }
                    Spacer(Modifier.height(AppDimens.gap))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                        Box(Modifier.weight(0.8f)) { NumberField("هر چند قسط", every, { every = it.filter(Char::isDigit) }, Modifier.testTag("loan-every"), suffix = "قسط") }
                        Box(Modifier.weight(1.2f)) {
                            MoneyField("مبلغ آن قسط", everyAmount, { everyAmount = it }, Modifier.testTag("loan-every-amount"), imeAction = ImeAction.Done)
                        }
                    }
                    if (every.asInt() > 0) Text("قسط‌های ${listOf(1, 2, 3).joinToString("، ") { money(1 + it * every.asInt()) }} و … با این مبلغ",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            }

            val hero = heroColors()
            R11Hero(Modifier.testTag("loan-preview")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Calculate, null, Modifier.size(18.dp), tint = hero.muted)
                    Spacer(Modifier.width(6.dp))
                    Text("پیش‌نمایش محاسبه", Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.titleSmall)
                    R11HeroPill("${money(countValue)} قسط", accent = true)
                }
                Text(if (firstInst != typical) "قسط ماهانه (قسط اول ${amount(firstInst.toDouble())})" else "مبلغ هر قسط",
                    color = hero.muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(amount(typical.toDouble()), color = hero.text, fontWeight = FontWeight.Bold, maxLines = 1,
                        style = MaterialTheme.typography.displaySmall.copy(fontSize = 32.sp, lineHeight = 42.sp), modifier = Modifier.testTag("loan-preview-amount"))
                    Spacer(Modifier.width(6.dp))
                    Text("تومان", color = hero.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 6.dp))
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LoanPreviewStat(feeWord, amount(total - principalValue), Modifier.weight(1f).fillMaxHeight())
                    LoanPreviewStat("اولین سررسید", preview.firstOrNull()?.dueDate ?: "—", Modifier.weight(1f).fillMaxHeight())
                    LoanPreviewStat("آخرین سررسید", preview.lastOrNull()?.dueDate ?: "—", Modifier.weight(1f).fillMaxHeight())
                }
                // The first instalments, so the user can compare them with the bank's table line by line.
                if (preview.size > 1 && (kind != LoanPlanKind.SIMPLE || plan.hasCustomAmounts)) {
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.testTag("loan-preview-rows")) {
                        val shown = (preview.take(3) + preview.filter { it.index in setOf(12, 13, 14) }).distinctBy { it.index }
                        shown.forEach { inst ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text("قسط ${money(inst.index)} · ${inst.dueDate}", Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.labelMedium)
                                Text(amount(inst.amount.toDouble()), color = hero.text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        R11BottomBar(
            caption = "مبلغ کل با $feeWord", amountText = amount(total.toDouble()),
            onCancel = onClose, onSave = { save() }, saveTag = "loan-save", cancelTag = "loan-cancel",
        )
    }
}

@Composable
private fun LoanPreviewStat(label: String, value: String, modifier: Modifier) {
    val hero = heroColors()
    Surface(modifier, shape = RoundedCornerShape(14.dp), color = Color.White.copy(alpha = 0.10f)) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label, color = hero.muted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, color = hero.text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/* ------------------------------------------------- personal purchases / income */

@Composable
private fun PurchasesSection(
    repository: AppRepository,
    year: Int,
    quickDate: String? = null,
    onQuickDone: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    var selectedYear by remember { mutableStateOf(year) }
    var selectedMonth by remember { mutableStateOf(Jalali.today().month) }
    var purchaseMonthPicker by remember { mutableStateOf(false) }
    if (purchaseMonthPicker) JalaliDrillPickerDialog(initialYear = selectedYear, initialMonth = selectedMonth, pickDay = false,
        title = tr("انتخاب ماه", "Choose a month"), onDismiss = { purchaseMonthPicker = false }) { y, m, _ ->
        selectedYear = y; selectedMonth = m; purchaseMonthPicker = false
    }
    val yearPrefix = "$selectedYear/"
    val total by remember(yearPrefix) { repository.personalExpenseTotal(yearPrefix) }.collectAsState(initial = 0.0)
    val monthPrefix = "$selectedYear/${selectedMonth.toString().padStart(2, '0')}"
    val prevYear = if (selectedMonth == 1) selectedYear - 1 else selectedYear
    val prevMonth = if (selectedMonth == 1) 12 else selectedMonth - 1
    val prevPrefix = "$prevYear/${prevMonth.toString().padStart(2, '0')}"
    val monthExpenses by remember(monthPrefix) { repository.personalExpenses(monthPrefix) }.collectAsState(initial = emptyList())
    val prevExpenses by remember(prevPrefix) { repository.personalExpenses(prevPrefix) }.collectAsState(initial = emptyList())
    val yearMonths by remember(selectedYear) { repository.expenseMonths(selectedYear) }.collectAsState(initial = emptyList())
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var showForm by remember { mutableStateOf(quickDate != null) }
    var editing by remember { mutableStateOf<com.khodroyar.app.data.db.PersonalExpenseEntity?>(null) }
    var details by remember { mutableStateOf<RecordKey?>(null) }

    if (showForm || editing != null) {
        val existing = editing
        LedgerForm(
            title = if (existing != null) "ویرایش خرید شخصی" else "ثبت خرید شخصی",
            icon = Icons.Outlined.ShoppingBag,
            categories = PurchaseCategory.entries.map { it.wire to it.label },
            initialDate = existing?.date ?: quickDate,
            initialCategory = existing?.category,
            initialTitle = existing?.title,
            initialAmount = existing?.amount,
            initialKm = existing?.km ?: 0.0,
            initialNotes = existing?.notes.orEmpty(),
            showExtraFields = true,
            categoryIcon = { purchaseIcon(PurchaseCategory.fromWire(it)) },
            onClose = {
                showForm = false; editing = null
                if (quickDate != null) onQuickDone()
            },
            onSave = { date, category, label, value, km, notes ->
                scope.launch {
                    if (existing != null) {
                        repository.updatePersonalExpense(existing.copy(date = date, category = category, title = label, amount = value, km = km, notes = notes.take(500)))
                        toast.show("خرید ویرایش شد")
                    } else {
                        repository.addPersonalExpense(date, category, label, value, km, notes.take(500))
                        toast.show("خرید شخصی ثبت شد")
                    }
                    showForm = false
                    editing = null
                    if (quickDate != null) onQuickDone()
                }
            },
        )
        return
    }

    val chart = appAccents.chart
    val legendColors = listOf(1, 0, 2, 5, 4, 3).map { chart[it % chart.size] }
    val monthName = Jalali.monthName(selectedMonth)
    val byCategory = remember(monthExpenses) {
        monthExpenses.groupBy { PurchaseCategory.fromWire(it.category) }.mapValues { (_, rows) -> rows.sumOf { it.amount } }
            .entries.sortedByDescending { it.value }
    }
    val monthTotal = byCategory.sumOf { it.value }
    val growth = remember(monthExpenses, prevExpenses) {
        val before = prevExpenses.groupBy { PurchaseCategory.fromWire(it.category) }.mapValues { (_, rows) -> rows.sumOf { it.amount } }
        monthExpenses.groupBy { PurchaseCategory.fromWire(it.category) }.mapValues { (_, rows) -> rows.sumOf { it.amount } }
            .map { (cat, now) -> cat to now - (before[cat] ?: 0.0) }.maxByOrNull { it.second }?.takeIf { it.second > 0 }
    }
    val yearCount = yearMonths.sumOf { it.count }
    // Index of the month booklet in the list below (header, donut, [growth], title, [latest], booklet).
    val bookIndex = 3 + (if (growth != null) 1 else 0) + (if (monthExpenses.isNotEmpty()) 1 else 0)
    val activeMonths = yearMonths.count { it.count > 0 }

    Box(Modifier.fillMaxSize()) {
        // 5.9.1: the section header is the first item of the one scrolling list, so it never stays frozen
        // on screen while the booklet scrolls beneath it.
        LazyColumn(
            Modifier.fillMaxSize().testTag("purchases-list"),
            state = listState,
            contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            /* ----------------------------------------------- B-08: year total + month pill */
            item(key = "purchases-header") {
                Column(Modifier.fillMaxWidth().testTag("purchases-header")) {
                    Text("جمع خریدهای $selectedYear", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(amount(total), style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp, lineHeight = 48.sp),
                            fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                        Text("تومان", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp))
                    }
                    Row(Modifier.fillMaxWidth().testTag("purchases-year-row"), verticalAlignment = Alignment.CenterVertically) {
                        Text(buildString {
                            append("${money(yearCount)} خرید")
                            if (activeMonths > 0) append("  |  میانگین ماه فعال ${amount(total / activeMonths)}")
                        }, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(8.dp))
                        MonthPill(monthName,
                            onPrevious = { if (selectedMonth == 1) { selectedMonth = 12; selectedYear -= 1 } else selectedMonth -= 1 },
                            onNext = { if (selectedMonth == 12) { selectedMonth = 1; selectedYear += 1 } else selectedMonth += 1 },
                            onPickMonth = { purchaseMonthPicker = true })
                    }
                }
            }
            /* ------------------------------------------------- category donut of the month */
            item(key = "purchases-donut") {
                PaperCard(Modifier.testTag("purchases-donut"), contentPadding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        val parts = byCategory.mapIndexed { i, e -> ChartPart(e.key.label, e.value, legendColors[i % legendColors.size]) }
                        Donut(parts, Modifier.size(132.dp), stroke = 18.dp) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(monthName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(compactMillions(monthTotal), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(if (monthTotal >= 1_000_000) "میلیون" else "تومان", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (parts.isEmpty()) Text(tr("در این ماه خریدی ثبت نشده است.", "No purchases this month."),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            parts.take(5).forEach { part ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(10.dp).background(part.color, RoundedCornerShape(50)))
                                    Spacer(Modifier.width(8.dp))
                                    Text(part.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(percentLabel(part.value / monthTotal), style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            /* ------------------------------------------------- biggest growth vs last month */
            growth?.let { (category, delta) ->
                item(key = "purchases-growth") {
                    Surface(onClick = { scope.launch { listState.animateScrollToItem(bookIndex) } }, shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().testTag("purchases-growth")) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ShapeIcon(Icons.AutoMirrored.Outlined.TrendingUp, tone = Tone.WARNING, shape = ExpressiveShapes.Cookie9, size = 44.dp)
                            Column(Modifier.weight(1f)) {
                                Text("بیشترین رشد نسبت به ${Jalali.monthName(prevMonth)}", style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${category.label}  +${amount(delta)} تومان", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Outlined.ChevronLeft, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            /* ------------------------------------------------- this month's latest purchases */
            item(key = "purchases-month-title") {
                SectionRow("خریدهای $monthName", action = if (monthExpenses.isNotEmpty()) "همه (${money(monthExpenses.size)})" else null,
                    onAction = { scope.launch { listState.animateScrollToItem(bookIndex) } })
            }
            if (monthExpenses.isNotEmpty()) item(key = "purchases-latest") {
                val tones = listOf(Tone.POSITIVE, Tone.PRIMARY, Tone.POSITIVE, Tone.WARNING, Tone.SECONDARY)
                PaperCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    monthExpenses.sortedWith(compareByDescending<com.khodroyar.app.data.db.PersonalExpenseEntity> { it.date }.thenByDescending { it.timestamp })
                        .take(3).forEachIndexed { index, expense ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            val category = PurchaseCategory.fromWire(expense.category)
                            Row(Modifier.fillMaxWidth().clickable { details = RecordKey(RecordKind.EXPENSE, expense.id) }.padding(vertical = 10.dp)
                                .testTag("purchase-latest-${expense.id}"), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                ShapeIcon(purchaseIcon(category), tone = tones[category.ordinal % tones.size], shape = ExpressiveShapes.Cookie9, size = 42.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(expense.title.ifBlank { category.label }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${category.label}  |  ${shortDayLabel(expense.date)}", style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                NegativeAmount(expense.amount)
                            }
                        }
                }
            }
            // 5.9.0: month booklet; per-module search removed (global search still covers purchases).
            item(key = "purchases-book") {
                MonthBookBrowser(
                    kind = RecordKind.EXPENSE,
                    year = selectedYear,
                    onYearChange = { selectedYear = it },
                    months = repository::expenseMonths,
                    totalLabel = tr("جمع خریدها", "Purchases"),
                    tagPrefix = "purchases",
                ) { prefix ->
                    val monthRows by remember(prefix) { repository.personalExpenses(prefix) }.collectAsState(initial = null)
                    val list = monthRows
                    when {
                        list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        list.isEmpty() -> MonthEmpty(tr("در این ماه خریدی ثبت نشده است.", "No purchases this month."))
                        else -> list.forEach { expense ->
                            val category = PurchaseCategory.fromWire(expense.category).label
                            RecordListRow(
                                kind = RecordKind.EXPENSE,
                                title = expense.title.ifBlank { category },
                                subtitle = listOf(RecordDetails.weekdayDate(expense.date), category).joinToString(" · "),
                                amountText = amount(expense.amount),
                                onClick = { details = RecordKey(RecordKind.EXPENSE, expense.id) },
                                modifier = Modifier.testTag("purchase-row-${expense.id}"),
                            )
                        }
                    }
                }
            }
        }
        RoundFab(tr("ثبت خرید", "Add purchase"), Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("purchase-add")) { showForm = true }
    }
    details?.let { key ->
        val goneText = tr("این رکورد دیگر وجود ندارد", "This record no longer exists")
        RecordDetailsPage(
            repository = repository,
            key = key,
            onDismiss = { details = null },
            onEdit = {
                scope.launch {
                    val row = repository.expenseById(key.id)
                    if (row == null) toast.show(goneText)
                    else { details = null; editing = row }
                }
            },
        )
    }
}

@Composable
private fun IncomesSection(repository: AppRepository, year: Int, openForm: Boolean = false) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    var selectedYear by remember { mutableStateOf(year) }
    val yearPrefix = "$selectedYear/"
    val incomes by repository.personalIncomes(yearPrefix).collectAsState(initial = emptyList())
    val total by repository.personalIncomeTotal(yearPrefix).collectAsState(initial = 0.0)
    var showForm by remember { mutableStateOf(openForm) }
    var editing by remember { mutableStateOf<com.khodroyar.app.data.db.PersonalIncomeEntity?>(null) }
    var details by remember { mutableStateOf<RecordKey?>(null) }
    var pendingDelete by remember { mutableStateOf<com.khodroyar.app.data.db.PersonalIncomeEntity?>(null) }

    if (showForm || editing != null) {
        val existing = editing
        LedgerForm(
            title = if (existing != null) "ویرایش درآمد شخصی" else "ثبت درآمد شخصی",
            icon = Icons.Outlined.Payments,
            categories = PersonalIncomeCategory.entries.map { it.wire to it.label },
            initialDate = existing?.date,
            initialCategory = existing?.category,
            initialTitle = existing?.title,
            initialAmount = existing?.amount,
            categoryIcon = ::incomeIcon,
            onClose = { showForm = false; editing = null },
            onSave = { date, category, label, value, _, _ ->
                scope.launch {
                    if (existing != null) {
                        repository.updatePersonalIncome(existing.copy(date = date, category = category, title = label, amount = value))
                        toast.show("درآمد ویرایش شد")
                    } else {
                        repository.addPersonalIncome(date, category, label, value)
                        toast.show("درآمد شخصی ثبت شد")
                    }
                    showForm = false
                    editing = null
                }
            },
        )
        return
    }

    // 6.6.0 (round 11 board 5): round year arrows, a hero with the year total + stacked bar + legend,
    // a category filter and a list of cookie-icon rows with green amounts; FAB «ثبت درآمد».
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var filterMenu by remember { mutableStateOf(false) }
    val chart = appAccents.chart
    val byCategory = remember(incomes) {
        PersonalIncomeCategory.entries.map { c -> c to incomes.filter { PersonalIncomeCategory.fromWire(it.category) == c }.sumOf { it.amount } }
    }
    val shown = remember(incomes, filter) { if (filter == null) incomes else incomes.filter { PersonalIncomeCategory.fromWire(it.category).wire == filter } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("incomes-list"),
            contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(AppDimens.gap),
        ) {
            item(key = "incomes-header") {
                LedgerYearHeader("درآمدهای شخصی", "سال $selectedYear · ${amount(total)} تومان", selectedYear,
                    onYear = { selectedYear = it }, tag = "incomes")
            }
            item(key = "incomes-hero") {
                val hero = heroColors()
                R11Hero(Modifier.testTag("incomes-hero")) {
                    Text("جمع درآمد $selectedYear", color = hero.muted, style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(amount(total), color = hero.text, fontWeight = FontWeight.Bold, maxLines = 1,
                            style = MaterialTheme.typography.displaySmall.copy(fontSize = 32.sp, lineHeight = 42.sp))
                        Spacer(Modifier.width(6.dp))
                        Text("تومان", color = hero.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 6.dp))
                    }
                    Text("${money(incomes.size)} مورد", color = hero.muted, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(10.dp))
                    StackedBar(byCategory.mapIndexed { i, (c, v) -> ChartPart(c.label, v, chart[i % chart.size]) }, height = 10.dp)
                    Spacer(Modifier.height(8.dp))
                    R11ChipRow {
                        byCategory.forEachIndexed { i, (c, v) ->
                            if (v > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(Modifier.size(8.dp).background(chart[i % chart.size], androidx.compose.foundation.shape.CircleShape))
                                Text("${c.label} ${percentLabel(if (total > 0) v / total else 0.0, 0)}", color = hero.text, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            item(key = "incomes-filter") {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("درآمدهای ثبت‌شده", "Recorded income"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f))
                    Box {
                        R11Chip(filter?.let { PersonalIncomeCategory.fromWire(it).label } ?: "همه دسته‌ها", false,
                            Modifier.testTag("incomes-filter"), icon = Icons.Outlined.FilterList) { filterMenu = true }
                        DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                            DropdownMenuItem(text = { Text("همه دسته‌ها") }, onClick = { filter = null; filterMenu = false })
                            PersonalIncomeCategory.entries.forEach { c ->
                                DropdownMenuItem(text = { Text(c.label) }, leadingIcon = { Icon(incomeIcon(c.wire), null) },
                                    onClick = { filter = c.wire; filterMenu = false })
                            }
                        }
                    }
                }
            }
            if (shown.isEmpty()) {
                item(key = "incomes-empty") { EmptyState("درآمدی ثبت نشده", "", Icons.Outlined.Payments) }
            } else {
                items(shown, key = { it.id }) { income ->
                    val cat = PersonalIncomeCategory.fromWire(income.category)
                    LedgerRow(
                        title = income.title.ifBlank { cat.label },
                        subtitle = "${income.date} · ${cat.label}",
                        amountText = "+${amount(income.amount)}",
                        onClick = { details = RecordKey(RecordKind.INCOME, income.id) },
                        onEdit = { details = null; editing = income },
                        onDelete = { pendingDelete = income },
                        icon = incomeIcon(income.category),
                        positive = true,
                    )
                }
            }
        }
        RoundFab(tr("ثبت درآمد", "Add income"), Modifier.align(Alignment.BottomStart).padding(16.dp).testTag("incomes-add")) { showForm = true }
    }
    details?.let { key ->
        val goneText = tr("این رکورد دیگر وجود ندارد", "This record no longer exists")
        RecordDetailsPage(
            repository = repository,
            key = key,
            onDismiss = { details = null },
            onEdit = {
                scope.launch {
                    val row = repository.incomeById(key.id)
                    if (row == null) toast.show(goneText)
                    else { details = null; editing = row }
                }
            },
        )
    }
    pendingDelete?.let { income ->
        ConfirmDialog(
            title = tr("حذف درآمد", "Delete income"),
            message = "${income.date} · ${income.title.ifBlank { PersonalIncomeCategory.fromWire(income.category).label }} · ${amount(income.amount)} تومان",
            confirmLabel = tr("حذف", "Delete"), destructive = true,
            onConfirm = {
                scope.launch {
                    repository.deletePersonalIncome(income.id)
                    toast.show("درآمد حذف شد")
                    pendingDelete = null
                }
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

/** Section title plus the year switcher, rendered as a normal (scrolling) list item. */
@Composable
private fun LedgerYearHeader(title: String, subtitle: String, year: Int, onYear: (Int) -> Unit, tag: String) {
    Column(Modifier.fillMaxWidth().testTag("$tag-header")) {
        ScreenHeader(title, subtitle)
        Spacer(Modifier.height(AppDimens.gap))
        Row(
            Modifier.fillMaxWidth().testTag("$tag-year-row"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalIconButton(onClick = { onYear(year - 1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "سال قبل") }
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Text("سال $year", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            FilledTonalIconButton(onClick = { onYear(year + 1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "سال بعد") }
        }
    }
}

@Composable
private fun LedgerRow(title: String, subtitle: String, amountText: String, onClick: () -> Unit, onEdit: (() -> Unit)? = null, onDelete: () -> Unit,
                      icon: androidx.compose.ui.graphics.vector.ImageVector? = null, positive: Boolean = false) {
    Surface(
        shape = FieldShape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = AppDimens.rowMinHeight)
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                ShapeIcon(icon, tone = if (positive) Tone.POSITIVE else Tone.PRIMARY, shape = ExpressiveShapes.Cookie9, size = 38.dp)
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                amountText,
                color = if (positive) appAccents.positive else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (positive) FontWeight.Bold else null,
                maxLines = 1,
            )
            if (onEdit != null) {
                IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, "ویرایش") }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, "حذف", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** Ledger entry as a full-screen panel with wrapping category chips. */
@Composable
private fun LedgerForm(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    categories: List<Pair<String, String>>,
    initialDate: String? = null,
    initialCategory: String? = null,
    initialTitle: String? = null,
    initialAmount: Double? = null,
    initialKm: Double = 0.0,
    initialNotes: String = "",
    showExtraFields: Boolean = false,
    categoryIcon: (String) -> androidx.compose.ui.graphics.vector.ImageVector = { icon },
    onClose: () -> Unit,
    onSave: (date: String, category: String, title: String, amount: Double, km: Double, notes: String) -> Unit,
) {
    var date by remember { mutableStateOf(initialDate ?: Jalali.todayString()) }
    var category by remember {
        mutableStateOf(initialCategory?.takeIf { c -> categories.any { it.first == c } } ?: categories.first().first)
    }
    var label by remember { mutableStateOf(initialTitle ?: "") }
    var value by remember {
        mutableStateOf(if (initialAmount != null && initialAmount > 0) initialAmount.trimNumber().digitsOnly() else "")
    }
    var km by remember { mutableStateOf(initialKm.takeIf { it > 0 }?.trimNumber()?.digitsOnly() ?: "") }
    var notes by remember { mutableStateOf(initialNotes) }
    val categoryLabel = categories.firstOrNull { it.first == category }?.second.orEmpty()

    // 6.6.0 (round 11 boards 4–5): every category visible as wrapping icon chips (no sideways scroll),
    // date chips, the big amount field, title, then notes + related km side by side.
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .clearFocusOnTap()
                .padding(horizontal = AppDimens.screenPadding)
                .padding(top = AppDimens.gutter, bottom = AppDimens.gutter)
                .testTag("ledger-form"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            R11SectionLabel(title, icon = icon)
            R11SectionLabel("دسته‌بندی", hint = categoryLabel)
            R11ChipRow {
                categories.forEach { (wire, catLabel) ->
                    R11Chip(catLabel, category == wire, Modifier.testTag("ledger-cat-$wire"), icon = categoryIcon(wire)) { category = wire }
                }
            }
            R11SectionLabel("تاریخ", icon = Icons.Outlined.Event)
            R11DateChips(date, { date = it }, tagPrefix = "ledger-date")
            R11BigField("مبلغ", value, { value = it }, Modifier.testTag("ledger-amount"))
            R11TextTile("عنوان", label, { label = it }, Modifier.testTag("ledger-title"), imeAction = if (showExtraFields) ImeAction.Next else ImeAction.Done)
            if (showExtraFields) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    R11TextTile("یادداشت / توضیحات", notes, { notes = it }, Modifier.weight(1.4f), placeholder = "اختیاری", singleLine = false)
                    R11TextTile("کیلومتر مرتبط", km, { km = it.digitsOnly().take(9) }, Modifier.weight(1f), placeholder = "اختیاری",
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = ImeAction.Done)
                }
            }
        }
        R11BottomBar(
            caption = "$categoryLabel  |  $date",
            amountText = value.asDouble().takeIf { it > 0 }?.let { amount(it) },
            onCancel = onClose, onSave = { onSave(date, category, label.trim(), value.asDouble(), km.asDouble(), notes.trim()) },
            saveTag = "ledger-save", cancelTag = "ledger-cancel",
        )
    }
}

private fun incomeIcon(wire: String) = when (PersonalIncomeCategory.fromWire(wire)) {
    PersonalIncomeCategory.BONUS -> Icons.Outlined.EmojiEvents
    PersonalIncomeCategory.GIFT -> Icons.Outlined.Redeem
    PersonalIncomeCategory.EXTRA_WORK -> Icons.Outlined.Work
    PersonalIncomeCategory.OTHER -> Icons.Outlined.Payments
}

@Composable
private fun LoanCashFlowForecast(loans: List<LoanEntity>, repository: AppRepository) {
    val today = remember { Jalali.todayString() }
    val months = remember(loans, today) {
        val start = Jalali.parse(today) ?: return@remember emptyList()
        (0 until 6).map { offset ->
            val y = start.year
            val m = start.month + offset
            val year = y + (m - 1) / 12
            val month = ((m - 1) % 12) + 1
            val prefix = "%04d/%02d".format(year, month)
            var total = 0L
            var count = 0
            loans.forEach { loan ->
                val summary = repository.loanSummary(loan)
                summary.schedule.forEach { inst ->
                    if (!inst.paid && inst.dueDate.startsWith(prefix)) {
                        total += inst.amount
                        count += 1
                    }
                }
            }
            Triple(prefix, count, total)
        }
    }
    SurfaceCard {
        if (months.all { it.second == 0 }) {
            Text(
                tr("قسط باز سررسید در ۶ ماه آینده نیست.", "No open installments in the next 6 months."),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            months.forEach { (prefix, count, total) ->
                if (count > 0) {
                    InfoRow(
                        prefix,
                        tr("$count قسط · ${amount(total.toDouble())} تومان", "$count · ${amount(total.toDouble())}"),
                    )
                } else {
                    InfoRow(prefix, tr("—", "—"))
                }
            }
            val sum = months.sumOf { it.third }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            InfoRow(tr("جمع ۶ ماه", "6-month total"), "${amount(sum.toDouble())} تومان")
        }
    }
}
