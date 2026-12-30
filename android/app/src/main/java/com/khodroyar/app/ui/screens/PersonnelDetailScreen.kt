package com.khodroyar.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.records.RecordKey
import com.khodroyar.app.core.records.RecordKind
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import kotlinx.coroutines.launch

/** One month of the booklet: services and km with this person (fixed-amount types carry no km). */
internal data class PersonnelMonth(val year: Int, val month: Int, val count: Int, val km: Double)

/** Pure aggregation for board 29, from the services linked to one person. */
internal object PersonnelStats {
    fun km(s: ServiceEntity): Double = if (ServiceType.fromWire(s.type) in ServiceType.FIXED_AMOUNT_TYPES) 0.0 else s.km

    fun month(services: List<ServiceEntity>, year: Int, month: Int): PersonnelMonth {
        val inMonth = inMonth(services, year, month)
        return PersonnelMonth(year, month, inMonth.size, inMonth.sumOf(::km))
    }

    /** The services of one booklet month (same `yyyy/MM/` rule as [month]), in the order the DAO returned them. */
    fun inMonth(services: List<ServiceEntity>, year: Int, month: Int): List<ServiceEntity> {
        val prefix = "$year/${month.toString().padStart(2, '0')}/"
        return services.filter { it.date.startsWith(prefix) }
    }

    /** The booklet for [year], newest month first: up to the current month this year, all twelve for past years. */
    fun booklet(services: List<ServiceEntity>, year: Int, today: Jalali.Ymd): List<PersonnelMonth> {
        val last = when {
            year < today.year -> 12
            year == today.year -> today.month
            else -> 0
        }
        return (last downTo 1).map { month(services, year, it) }
    }

    fun years(services: List<ServiceEntity>, today: Jalali.Ymd): List<Int> =
        (services.mapNotNull { Jalali.parse(it.date)?.year } + today.year).distinct().sortedDescending()

    /** «از فروردین ۱۴۰۵»: the month of the first linked service, or null when there is none. */
    fun since(services: List<ServiceEntity>): Jalali.Ymd? = services.mapNotNull { Jalali.parse(it.date) }
        .minWithOrNull(compareBy({ it.year }, { it.month }, { it.day }))
}

/**
 * Board 29 «جزئیات پرسنل»: cookie avatar, name and role, the month's numbers, a horizontally scrolling
 * month booklet with a year picker, and the latest services with this person. Services are the ones linked
 * to this person (DB v9). Editing still writes back to the same row through `AppRepository.updatePersonnel`.
 */
@Composable
fun PersonnelDetailScreen(
    repository: AppRepository,
    personnelId: String,
    startEditing: Boolean = false,
    onBack: () -> Unit = {},
    onEditService: ((ServiceEntity) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val people by repository.personnel().collectAsState(initial = emptyList())
    val person = remember(people, personnelId) { people.firstOrNull { it.id == personnelId } }
    val services by remember(personnelId) { repository.servicesForPersonnel(personnelId) }.collectAsState(initial = emptyList())
    val today = remember { Jalali.today() }

    var editing by remember(personnelId) { mutableStateOf(startEditing) }
    var showCard by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var openRecord by remember { mutableStateOf<RecordKey?>(null) }
    var year by remember { mutableStateOf(today.year) }
    var selectedMonth by remember { mutableStateOf(today.month) }
    var name by remember(person?.id) { mutableStateOf(person?.name ?: "") }
    var code by remember(person?.id) { mutableStateOf(person?.personnelCode ?: "") }
    var costCenter by remember(person?.id) { mutableStateOf(person?.costCenter ?: "") }
    var phone by remember(person?.id) { mutableStateOf(person?.phone ?: "") }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp).testTag("personnel-back")) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("بازگشت", "Back"))
            }
            Spacer(Modifier.weight(1f))
            if (person != null) {
                IconButton(onClick = { editing = !editing }, modifier = Modifier.testTag("personnel-edit")) {
                    Icon(Icons.Outlined.Edit, tr("ویرایش اطلاعات", "Edit"))
                }
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.testTag("personnel-more")) {
                        Icon(Icons.Outlined.MoreVert, tr("بیشتر", "More"))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("کارت و اطلاعات ثبت‌شده") }, leadingIcon = { Icon(Icons.Outlined.Badge, null) },
                            onClick = { menu = false; showCard = true }, modifier = Modifier.testTag("personnel-card-open"))
                        if (person.phone.isNotBlank()) DropdownMenuItem(text = { Text("تماس") }, leadingIcon = { Icon(Icons.Outlined.Call, null) },
                            onClick = {
                                menu = false
                                runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${person.phone}"))) }
                                    .onFailure { toast.show("برنامهٔ تماس پیدا نشد") }
                            })
                    }
                }
            }
        }

        if (person == null) {
            EmptyState("این رکورد پرسنلی پیدا نشد", "", Icons.Outlined.PersonOff)
            return@Column
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).clearFocusOnTap()
                .padding(horizontal = AppDimens.screenPadding).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(AppDimens.gap),
        ) {
            // 1) Cookie avatar, name and role.
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                ShapeIcon(Icons.Filled.Person, tone = Tone.POSITIVE, shape = ExpressiveShapes.Cookie9, size = 88.dp)
                Spacer(Modifier.height(10.dp))
                Text(person.name.ifBlank { "—" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() }.testTag("personnel-name"))
                val since = PersonnelStats.since(services)
                val role = listOfNotNull(
                    "سرنشین",
                    person.personnelCode.takeIf { it.isNotBlank() }?.let { "کد $it" },
                    since?.let { "از ${Jalali.monthName(it.month)} ${it.year}" },
                ).joinToString("  |  ")
                Text(role, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }

            if (editing) EditPersonnelForm(name, code, costCenter, phone,
                onName = { name = it }, onCode = { code = it }, onCostCenter = { costCenter = it }, onPhone = { phone = it },
                onSave = {
                    if (name.isBlank()) { toast.show("نام را وارد کنید"); return@EditPersonnelForm }
                    scope.launch {
                        // Update in place — never an insert, so no duplicate row.
                        repository.updatePersonnel(person.id, name.trim(), code.trim(), costCenter.trim(), phone.trim())
                        editing = false
                        toast.show("اطلاعات پرسنلی به‌روزرسانی شد")
                    }
                },
                onCancel = {
                    name = person.name; code = person.personnelCode; costCenter = person.costCenter; phone = person.phone
                    editing = false
                })

            // 2) Stats: services and km in the selected month, and all services with this person.
            val shown = PersonnelStats.month(services, year, selectedMonth)
            val monthLabel = Jalali.monthName(selectedMonth)
            Row(Modifier.fillMaxWidth().testTag("personnel-stats"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PersonnelStat(money(shown.count), "سرویس $monthLabel", Modifier.weight(1f))
                PersonnelStat(money(shown.km), "کیلومتر $monthLabel", Modifier.weight(1f))
                PersonnelStat(money(services.size), "کل سرویس‌ها", Modifier.weight(1f))
            }

            // 3) Month booklet (horizontal scroll) with the year picker.
            val years = remember(services, today) { PersonnelStats.years(services, today) }
            val booklet = remember(services, year, today) { PersonnelStats.booklet(services, year, today) }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("دفترچهٔ ماه‌ها", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                YearPicker(year, years) { picked ->
                    year = picked
                    selectedMonth = if (picked == today.year) today.month else 12
                }
            }
            LazyRow(Modifier.fillMaxWidth().testTag("personnel-months"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(booklet, key = { "${it.year}-${it.month}" }) { m ->
                    val active = m.month == selectedMonth
                    Surface(
                        onClick = { selectedMonth = m.month },
                        shape = RoundedCornerShape(18.dp),
                        color = if (active) scheme.primary else scheme.surfaceContainerLowest,
                        contentColor = if (active) scheme.onPrimary else scheme.onSurface,
                        border = if (active) null else BorderStroke(1.dp, scheme.outlineVariant),
                        modifier = Modifier.width(88.dp).testTag("personnel-month-${m.month}"),
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                            Text(Jalali.monthName(m.month), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                            Spacer(Modifier.height(6.dp))
                            Text(money(m.count), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("سرویس", style = MaterialTheme.typography.labelSmall,
                                color = if (active) scheme.onPrimary.copy(alpha = 0.8f) else scheme.onSurfaceVariant)
                        }
                    }
                }
            }

            // 4) The services with this person in the selected booklet month (e.g. «دی»), not just the latest ones.
            val monthServices = remember(services, year, selectedMonth) { PersonnelStats.inMonth(services, year, selectedMonth) }
            Text("سرویس‌های ${Jalali.monthName(selectedMonth)} $year با ایشان",
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 6.dp).testTag("personnel-recent-title"))
            if (services.isEmpty()) {
                Text("هنوز سرویسی به این شخص پیوند داده نشده است.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("personnel-recent-empty"))
            } else if (monthServices.isEmpty()) {
                Text("در ${Jalali.monthName(selectedMonth)} سرویسی با ایشان ثبت نشده است.", style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant, modifier = Modifier.testTag("personnel-recent-empty"))
            } else PaperCard(Modifier.testTag("personnel-recent"), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                monthServices.forEachIndexed { index, s ->
                    if (index > 0) HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))
                    PersonnelServiceRow(s, today) { openRecord = RecordKey(RecordKind.SERVICE, s.id) }
                }
            }
        }
    }

    if (showCard && person != null) AlertDialog(
        onDismissRequest = { showCard = false },
        confirmButton = { TextButton(onClick = { showCard = false }) { Text("بستن") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PersonnelBookletCard(person, Modifier.fillMaxWidth())
                InfoRow("نام و نام خانوادگی", person.name.ifBlank { "—" })
                InfoRow("کد پرسنلی", person.personnelCode.ifBlank { "—" })
                InfoRow("مرکز هزینه", person.costCenter.ifBlank { "—" })
                InfoRow("تلفن", person.phone.ifBlank { "—" })
            }
        },
    )
    openRecord?.let { key ->
        RecordDetailsPage(repository, key, onDismiss = { openRecord = null },
            onEdit = onEditService?.let { edit -> { k: RecordKey ->
                openRecord = null
                scope.launch { repository.service(k.id)?.let(edit) }
            } })
    }
}

@Composable
private fun PersonnelStat(value: String, label: String, modifier: Modifier) {
    PaperCard(modifier, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp)) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

/** «۱۴۰۵ ⌄» year dropdown shared by boards 18 and 29. */
@Composable
internal fun YearPicker(year: Int, years: List<Int>, tag: String = "personnel-year", onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.testTag(tag)) {
            Text(year.toString(), fontWeight = FontWeight.Bold)
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            years.forEach { y -> DropdownMenuItem(text = { Text(y.toString()) }, onClick = { open = false; onPick(y) }) }
        }
    }
}

@Composable
private fun PersonnelServiceRow(s: ServiceEntity, today: Jalali.Ymd, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val type = ServiceType.fromWire(s.type)
    val visual = WizardTypes.firstOrNull { it.first == type }
    val date = Jalali.parse(s.date)
    val dateLabel = when {
        date == today -> "امروز"
        date != null -> "${money(date.day)} ${Jalali.monthName(date.month)}" + if (date.year != today.year) " ${date.year}" else ""
        else -> s.date
    }
    val route = listOf(s.origin, s.destination).filter { it.isNotBlank() }.joinToString(" ← ")
    val km = PersonnelStats.km(s)
    Surface(onClick = onClick, color = androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.fillMaxWidth().testTag("personnel-service-${s.id}")) {
        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            ShapeIcon(visual?.second ?: Icons.Outlined.Route, tone = visual?.third ?: Tone.PRIMARY, size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(listOf(type.label, route).filter { it.isNotBlank() }.joinToString("  |  "), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(dateLabel, km.takeIf { it > 0 }?.let { "${money(it)} کم" }).joinToString("  |  "),
                    style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EditPersonnelForm(
    name: String, code: String, costCenter: String, phone: String,
    onName: (String) -> Unit, onCode: (String) -> Unit, onCostCenter: (String) -> Unit, onPhone: (String) -> Unit,
    onSave: () -> Unit, onCancel: () -> Unit,
) {
    FormSection("ویرایش اطلاعات", Icons.Outlined.Edit) {
        TextFieldR("نام و نام خانوادگی", name, onName)
        Spacer(Modifier.height(AppDimens.gap))
        TextFieldR("کد پرسنلی", code, onCode)
        Spacer(Modifier.height(AppDimens.gap))
        DigitsField("مرکز هزینه", costCenter, onCostCenter, maxLength = 12, showCounter = false)
        Spacer(Modifier.height(AppDimens.gap))
        DigitsField("تلفن", phone, onPhone, maxLength = 11, showCounter = false, imeAction = ImeAction.Done)
        Spacer(Modifier.height(AppDimens.gutter))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSave, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("personnel-save"),
                shape = FieldShape) { Text("ذخیره تغییرات") }
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight),
                shape = FieldShape) { Text(tr("انصراف", "Cancel")) }
        }
    }
}
