package com.khodroyar.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.finance.MaintenanceType
import com.khodroyar.app.core.finance.PersonalIncomeCategory
import com.khodroyar.app.core.finance.PurchaseCategory
import com.khodroyar.app.core.rates.FuelType
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.records.RecordKey
import com.khodroyar.app.core.records.RecordKind
import com.khodroyar.app.data.db.*
import com.khodroyar.app.ui.nav.ToolDestination
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens

/**
 * Offline global search across services, fuel, maintenance, personal purchases/incomes, loans, installments,
 * insurance/documents and personnel. 6.5.0: every hit is tappable and opens the details page of exactly that
 * record (people open their personnel page); editing from there goes to the form that owns the record.
 * Matching also understands labels (service / fuel / category names) and Persian or Arabic digits.
 */
@Composable
fun SearchScreen(
    repository: AppRepository,
    onEditService: (ServiceEntity) -> Unit,
    onOpenTool: (ToolDestination) -> Unit,
    onOpenPerson: (PersonnelEntity) -> Unit,
    onClose: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var detailKey by remember { mutableStateOf<RecordKey?>(null) }
    val services by repository.services().collectAsState(initial = emptyList())
    val fuels by repository.fuels().collectAsState(initial = emptyList())
    val maints by repository.maintenances().collectAsState(initial = emptyList())
    val expenses by repository.personalExpenses().collectAsState(initial = emptyList())
    val incomes by repository.personalIncomes().collectAsState(initial = emptyList())
    val people by repository.personnel().collectAsState(initial = emptyList())
    val loans by repository.loans().collectAsState(initial = emptyList())
    val installments by repository.allLoanInstallments().collectAsState(initial = emptyList())
    val insurance by repository.insurance.observeAll().collectAsState(initial = emptyList())

    val q = searchNormalize(query.trim())
    val results = remember(q, services, fuels, maints, expenses, incomes, people, loans, installments, insurance) {
        if (q.isEmpty()) emptyList()
        else buildList {
            fun hit(vararg parts: Any?) = searchNormalize(parts.filterNotNull().joinToString(" ")).contains(q)
            services.forEach { s ->
                if (hit(s.date, s.type, ServiceType.fromWire(s.type).label, s.origin, s.destination, s.passengers, s.requestNumber,
                        s.carType, s.startTime, s.endTime, s.income)) add(SearchHit.Service(s))
            }
            fuels.forEach { f ->
                if (hit(f.date, f.type, FuelType.fromWire(f.type).label, f.carType, f.liters, f.total)) add(SearchHit.Fuel(f))
            }
            maints.forEach { m ->
                if (hit(m.date, m.type, MaintenanceType.fromWire(m.type).label, m.typeText, m.description, m.carType, m.cost)) add(SearchHit.Maint(m))
            }
            expenses.forEach { e ->
                if (hit(e.date, e.category, PurchaseCategory.fromWire(e.category).label, e.title, e.amount)) add(SearchHit.Expense(e))
            }
            incomes.forEach { e ->
                if (hit(e.date, e.category, PersonalIncomeCategory.fromWire(e.category).label, e.title, e.amount)) add(SearchHit.Income(e))
            }
            val loanTitles = loans.associate { it.id to it.title.ifBlank { "وام" } }
            loans.forEach { l ->
                if (hit("وام", l.title, l.date, l.totalAmount, com.khodroyar.app.core.finance.LoanPlans.userNotes(l.notes))) add(SearchHit.Loan(l))
            }
            installments.forEach { i ->
                val title = loanTitles[i.loanId] ?: return@forEach // an orphan row has no loan to show
                if (hit("قسط", title, i.dueDate, i.paidDate, i.amount, i.notes)) add(SearchHit.Installment(i, title))
            }
            insurance.forEach { d ->
                if (hit("بیمه", d.type, d.company, d.policyNumber, d.expiryDate, d.cost)) add(SearchHit.Insurance(d))
            }
            people.forEach { p ->
                if (hit(p.name, p.personnelCode, p.costCenter, p.phone)) add(SearchHit.Person(p))
            }
        }.take(120)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = AppDimens.screenPadding)) {
        Spacer(Modifier.height(AppDimens.gutter))
        OutlinedTextField(
            colors = fieldColors(),
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().testTag("search-field"),
            singleLine = true,
            shape = FieldShape,
            label = { Text(tr("جستجو در همه رکوردها", "Search all records")) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, tr("پاک کردن", "Clear")) }
                }
            },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            when {
                q.isEmpty() -> ""
                results.isEmpty() -> tr("نتیجه‌ای پیدا نشد", "No results")
                else -> tr("${money(results.size)} نتیجه", "${results.size} results")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            modifier = Modifier.testTag("search-results"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            items(results, key = { it.key }) { hit ->
                val open: () -> Unit = {
                    when (hit) {
                        is SearchHit.Person -> onOpenPerson(hit.item)
                        else -> detailKey = hit.record
                    }
                }
                SurfaceCard {
                    Box(Modifier.fillMaxWidth().clickable(onClickLabel = tr("نمایش جزئیات", "Show details"), onClick = open)
                        .testTag("search-hit-${hit.key}")) {
                        when (hit) {
                            is SearchHit.Service -> HitRow(Icons.Outlined.Route,
                                "${hit.item.date} · ${ServiceType.fromWire(hit.item.type).label}",
                                listOf(hit.item.origin, hit.item.destination).filter { it.isNotBlank() }.joinToString(" ← ")
                                    .ifBlank { hit.item.passengers.ifBlank { "—" } },
                                amount(hit.item.income.toDouble()))
                            is SearchHit.Fuel -> HitRow(Icons.Outlined.LocalGasStation, "${hit.item.date} · ${FuelType.fromWire(hit.item.type).label}",
                                "${hit.item.liters.trimNumber()} لیتر", amount(hit.item.total))
                            is SearchHit.Maint -> HitRow(Icons.Outlined.Build,
                                "${hit.item.date} · ${hit.item.typeText.ifBlank { MaintenanceType.fromWire(hit.item.type).label }}",
                                hit.item.description.ifBlank { "تعمیر و نگهداری" }, amount(hit.item.cost))
                            is SearchHit.Expense -> HitRow(Icons.Outlined.ShoppingCart, "${hit.item.date} · ${hit.item.title}",
                                PurchaseCategory.fromWire(hit.item.category).label, amount(hit.item.amount))
                            is SearchHit.Income -> HitRow(Icons.Outlined.Payments, "${hit.item.date} · ${hit.item.title}",
                                PersonalIncomeCategory.fromWire(hit.item.category).label, amount(hit.item.amount))
                            is SearchHit.Loan -> HitRow(Icons.Outlined.AccountBalance, hit.item.title.ifBlank { "وام" },
                                "${hit.item.date} · ${money(hit.item.installmentsCount)} قسط", amount(hit.item.totalAmount))
                            is SearchHit.Installment -> HitRow(Icons.Outlined.EventRepeat,
                                "قسط ${money(hit.item.number)} · ${hit.loanTitle}",
                                if (hit.item.paidDate.isNotBlank()) "پرداخت ${hit.item.paidDate}" else "سررسید ${hit.item.dueDate}",
                                amount(hit.item.amount.toDouble()))
                            is SearchHit.Insurance -> HitRow(Icons.Outlined.Shield, hit.item.type,
                                listOf(hit.item.company, "انقضا ${hit.item.expiryDate}").filter { it.isNotBlank() }.joinToString(" · "),
                                amount(hit.item.cost))
                            is SearchHit.Person -> HitRow(Icons.Outlined.Person, hit.item.name,
                                listOf(hit.item.personnelCode, hit.item.phone).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "—" }, null)
                        }
                    }
                }
            }
        }
    }

    detailKey?.let { key ->
        RecordDetailsPage(
            repository = repository,
            key = key,
            onDismiss = { detailKey = null },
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

/** Case-, digit- and Arabic-letter-insensitive form used on both sides of a search match. */
internal fun searchNormalize(text: String): String = buildString(text.length) {
    text.lowercase().forEach { c ->
        append(when (c) {
            in '۰'..'۹' -> '0' + (c - '۰')
            in '٠'..'٩' -> '0' + (c - '٠')
            'ي', 'ى' -> 'ی'
            'ك' -> 'ک'
            '\u200c' -> ' '
            else -> c
        })
    }
}

@Composable
private fun HitRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, trailing: String?) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Text(trailing, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private sealed class SearchHit {
    abstract val key: String
    /** The details page this hit opens (people open their personnel page instead). */
    abstract val record: RecordKey?
    data class Service(val item: ServiceEntity) : SearchHit() { override val key get() = "s_${item.id}"; override val record get() = RecordKey(RecordKind.SERVICE, item.id) }
    data class Fuel(val item: FuelEntity) : SearchHit() { override val key get() = "f_${item.id}"; override val record get() = RecordKey(RecordKind.FUEL, item.id) }
    data class Maint(val item: MaintenanceEntity) : SearchHit() { override val key get() = "m_${item.id}"; override val record get() = RecordKey(RecordKind.MAINTENANCE, item.id) }
    data class Expense(val item: PersonalExpenseEntity) : SearchHit() { override val key get() = "e_${item.id}"; override val record get() = RecordKey(RecordKind.EXPENSE, item.id) }
    data class Income(val item: PersonalIncomeEntity) : SearchHit() { override val key get() = "i_${item.id}"; override val record get() = RecordKey(RecordKind.INCOME, item.id) }
    data class Loan(val item: LoanEntity) : SearchHit() { override val key get() = "l_${item.id}"; override val record get() = RecordKey(RecordKind.LOAN, item.id) }
    data class Installment(val item: LoanInstallmentEntity, val loanTitle: String) : SearchHit() {
        override val key get() = "q_${item.id}"; override val record get() = RecordKey(RecordKind.INSTALLMENT, item.id)
    }
    data class Insurance(val item: InsuranceEntity) : SearchHit() { override val key get() = "d_${item.id}"; override val record get() = RecordKey(RecordKind.INSURANCE, item.id) }
    data class Person(val item: PersonnelEntity) : SearchHit() { override val key get() = "p_${item.id}"; override val record: RecordKey? get() = null }
}
