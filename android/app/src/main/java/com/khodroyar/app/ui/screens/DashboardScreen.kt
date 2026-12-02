package com.khodroyar.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.analytics.Analytics
import com.khodroyar.app.core.analytics.AttentionItem
import com.khodroyar.app.core.analytics.AttentionKind
import com.khodroyar.app.core.analytics.AttentionLevel
import com.khodroyar.app.core.analytics.DailyTrends
import com.khodroyar.app.core.analytics.HomeGoalLine
import com.khodroyar.app.core.finance.MaintenanceType
import com.khodroyar.app.core.holidays.IranHolidays
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.db.PersonnelEntity
import com.khodroyar.app.data.db.ServiceTotals
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.data.repo.EntryReceipt
import com.khodroyar.app.notifications.TrafficCheckWorker
import com.khodroyar.app.traffic.TrafficRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.appAccents
import com.khodroyar.app.ui.theme.heroBrush

/**
 * 6.0.0 round-4 home (board 01): vehicle chips, the monthly-income hero with a wavy goal line and
 * three mini tiles, «نیاز به توجه», the 2×2 KPI grid, then shortcuts, the trend and personnel.
 * Yearly totals and recent records live in Reports.
 */
@Composable
fun DashboardScreen(
    repository: AppRepository,
    settings: AppSettings,
    onOpenReports: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenPersonnel: (PersonnelEntity) -> Unit,
    onEditPersonnel: (PersonnelEntity) -> Unit = onOpenPersonnel,
    onTogglePrivacy: () -> Unit,
    onOpenTraffic: () -> Unit = {},
    onAddService: () -> Unit = {},
    onOpenAssistant: () -> Unit = {},
    recentEntry: EntryReceipt? = null,
    onEditQuick: () -> Unit = {},
    onUndoQuick: () -> Unit = {},
    onRecordMaintenance: (MaintenanceType) -> Unit = {},
    onOpenMaintenance: () -> Unit = {},
    onOpenFuel: () -> Unit = {},
    attention: List<AttentionItem> = emptyList(),
    onOpenAttention: (AttentionItem) -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onOpenFinance: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val today = remember { Jalali.todayString() }
    val ymd = remember(today) { Jalali.parse(today) ?: Jalali.today() }
    val dailyTrendRows by remember(ymd.year) {
        repository.insights.trendDays(Jalali.format(ymd.year - 3, 1, 1), Jalali.format(ymd.year, 12, Jalali.monthLength(ymd.year, 12)))
    }.collectAsState(initial = emptyList())
    val personnel by repository.personnel().collectAsState(initial = emptyList())
    val holidayTitle = remember(today) { IranHolidays.titleFor(today) }
    val monthPrefix = remember(ymd) { "${ymd.year}/${ymd.month.toString().padStart(2, '0')}" }
    val monthSummary by remember(monthPrefix) { repository.serviceTotals(monthPrefix) }.collectAsState(initial = ServiceTotals())
    val monthFuel by remember(monthPrefix) { repository.fuelCost(monthPrefix) }.collectAsState(initial = 0.0)
    val monthLiters by remember(monthPrefix) { repository.fuelLiters(monthPrefix) }.collectAsState(initial = 0.0)
    val monthMaintenance by remember(monthPrefix) { repository.maintenanceCost(monthPrefix) }.collectAsState(initial = 0.0)
    val monthPurchases by remember(monthPrefix) { repository.personalExpenseTotal(monthPrefix) }.collectAsState(initial = 0.0)
    val monthPersonalIncome by remember(monthPrefix) { repository.personalIncomeTotal(monthPrefix) }.collectAsState(initial = 0.0)
    val loans by remember { repository.loans() }.collectAsState(initial = emptyList())
    val schedules = remember(loans) { loans.map { repository.loanSummary(it).schedule } }
    val monthInstallments = remember(schedules, monthPrefix) { schedules.flatten().filter { it.dueDate.startsWith(monthPrefix) } }
    val installmentsDue = monthInstallments.sumOf { it.amount }
    val paidCount = remember(schedules) { schedules.sumOf { s -> s.count { it.paid } } }
    val totalCount = remember(schedules) { schedules.sumOf { it.size } }
    val workDays = remember(dailyTrendRows, monthPrefix) { dailyTrendRows.count { it.date.startsWith(monthPrefix) && it.count > 0 } }
    // Same definition as «تراز این ماه» in Finance: income minus vehicle costs, purchases and instalments due.
    val balance = monthSummary.totalIncome + monthPersonalIncome - (monthFuel + monthMaintenance + monthPurchases + installmentsDue)
    val monthName = Jalali.monthName(ymd.month)
    val goal = settings.monthlyIncomeGoal
    var vehicleDialog by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.testTag("dashboard-list"),
            contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding, top = 2.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "home-chips") {
                VehicleChips(settings, onEditVehicle = { vehicleDialog = true }, onOdometer = onOpenMaintenance)
            }
            item(key = "home-hero") {
                MonthHero(
                    monthName = monthName, totals = monthSummary, workDays = workDays, goal = goal,
                    privacy = settings.privacyMode, onTogglePrivacy = onTogglePrivacy, onSetGoal = onOpenSettings,
                    holidayTitle = holidayTitle,
                )
            }
            if (attention.isNotEmpty()) item(key = "home-attention") {
                AttentionCard(attention, onOpenAttention, onOpenNotifications)
            }
            item(key = "home-grid") {
                val costPerKm = com.khodroyar.app.core.analytics.CostPerKm.of(monthFuel, monthMaintenance, monthSummary.totalKm)
                val trafficLevel = remember(settings.trafficLastLevels) {
                    TrafficCheckWorker.parseLevels(settings.trafficLastLevels)[TrafficRepository.CORRIDORS.first().id]
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        KpiTile(tr("سوخت", "Fuel") + " " + monthName, amount(monthFuel),
                            listOfNotNull("${money(monthLiters)} " + tr("لیتر", "L"),
                                costPerKm?.let { amount(it) + " " + tr("تومان/کم", "T/km") }).joinToString("  |  "),
                            Icons.Outlined.LocalGasStation, Modifier.weight(1f).fillMaxHeight().testTag("home-cost-per-km"),
                            tone = Tone.PRIMARY, shape = ExpressiveShapes.Cookie9, onClick = onOpenFuel)
                        KpiTile(tr("اقساط", "Instalments") + " " + monthName, amount(installmentsDue),
                            tr("${money(monthInstallments.size)} قسط  |  ${money(paidCount)} از ${money(totalCount)} پرداخت",
                                "${monthInstallments.size} due  |  $paidCount of $totalCount paid"),
                            Icons.Outlined.Payments, Modifier.weight(1f).fillMaxHeight(), tone = Tone.SECONDARY,
                            shape = ExpressiveShapes.Clover, onClick = onOpenFinance)
                    }
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val negative = balance < 0
                        KpiTile(tr("تراز ماه", "Month balance"),
                            if (negative) "\u200E\u2212" + amount(-balance) else amount(balance),
                            tr("درآمد منهای هزینه و اقساط", "Income minus costs and instalments"),
                            if (negative) Icons.Outlined.TrendingDown else Icons.Outlined.TrendingUp,
                            Modifier.weight(1f).fillMaxHeight(), tone = if (negative) Tone.ERROR else Tone.POSITIVE,
                            shape = ExpressiveShapes.Cookie4,
                            valueColor = if (negative) appAccents.negative else MaterialTheme.colorScheme.onSurface, onClick = onOpenFinance)
                        KpiTile(tr("ترافیک", "Traffic"), trafficLabel(trafficLevel),
                            if (trafficLevel == null) tr("برای بررسی مسیر لمس کنید", "Tap to check the route") else tr("مبارکه ← اصفهان", "Mobarakeh → Isfahan"),
                            Icons.Outlined.Traffic, Modifier.weight(1f).fillMaxHeight(),
                            tone = when (trafficLevel) { "HEAVY" -> Tone.ERROR; "MODERATE" -> Tone.WARNING; else -> Tone.POSITIVE },
                            shape = ExpressiveShapes.Sunny, onClick = onOpenTraffic)
                    }
                }
            }
            item(key = "home-shortcuts") {
                Shortcuts(onAddService, onOpenMaintenance, onOpenAssistant, onOpenCalendar)
            }
            recentEntry?.let { entry -> item(key = "home-recent") { RecentQuickEntryCard(entry, onEditQuick, onUndoQuick) } }
            if (!settings.privacyMode) {
                item(key = "home-trend") {
                    TrendSection(dailyRows = dailyTrendRows, today = today, onOpenReports = onOpenReports, monthlyGoal = goal)
                }
            }
            if (personnel.isNotEmpty()) {
                item(key = "home-personnel") { PersonnelBooklets(personnel, onOpen = onOpenPersonnel, onEdit = onEditPersonnel) }
            }
            item { Spacer(Modifier.height(1.dp).testTag("dashboard-end")) }
        }
    }
    if (vehicleDialog) VehicleDialog(settings, onDismiss = { vehicleDialog = false }) { name, plate ->
        repository.updateSettings { it.copy(vehicleName = name, vehiclePlate = plate) }
        vehicleDialog = false
    }
}

@Composable
private fun trafficLabel(level: String?): String = when (level) {
    "HEAVY" -> tr("سنگین", "Heavy")
    "MODERATE" -> tr("نیمه‌سنگین", "Moderate")
    "SMOOTH" -> tr("روان", "Smooth")
    else -> tr("بررسی مسیر", "Check route")
}

/* ------------------------------------------------------------- vehicle chips */

@Composable
private fun VehicleChips(settings: AppSettings, onEditVehicle: () -> Unit, onOdometer: () -> Unit) {
    val name = settings.vehicleName.ifBlank { tr("خودروی من", "My car") }
    val plate = parsePlate(settings.vehiclePlate)
    Row(Modifier.fillMaxWidth().testTag("home-vehicle-chips"), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        InfoChip(onClick = onEditVehicle, contentDescription = tr("خودرو: $name؛ ویرایش نام و پلاک", "Vehicle: $name; edit name and plate")) {
            Icon(Icons.Outlined.DirectionsCar, null, Modifier.size(18.dp))
            Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 96.dp))
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp))
        }
        if (plate != null) InfoChip(onClick = onEditVehicle, contentDescription = tr("پلاک ${settings.vehiclePlate}", "Plate ${settings.vehiclePlate}")) {
            IranPlate(plate[0], plate[1], plate[2], plate[3])
        }
        if (settings.vehicleCurrentKm > 0) InfoChip(onClick = onOdometer,
            contentDescription = tr("کیلومترشمار ${money(settings.vehicleCurrentKm)} کیلومتر", "Odometer ${money(settings.vehicleCurrentKm)} km")) {
            Icon(Icons.Outlined.Speed, null, Modifier.size(18.dp))
            Text(money(settings.vehicleCurrentKm) + " " + tr("کم", "km"), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
private fun VehicleDialog(settings: AppSettings, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(settings.vehicleName) }
    var plate by rememberSaveable { mutableStateOf(settings.vehiclePlate) }
    val plateOk = plate.isBlank() || parsePlate(plate) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { ShapeIcon(Icons.Outlined.DirectionsCar, shape = ExpressiveShapes.Cookie9, size = 44.dp) },
        title = { Text(tr("خودروی شما", "Your vehicle")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(24) }, label = { Text(tr("نام خودرو", "Vehicle name")) },
                    placeholder = { Text(tr("مثلاً تارا", "e.g. Tara")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(plate, { plate = it.take(16) }, label = { Text(tr("پلاک", "Plate")) },
                    placeholder = { Text("24 ص 358 11") }, singleLine = true, isError = !plateOk,
                    supportingText = { Text(if (plateOk) tr("دو رقم، حرف، سه رقم، کد استان", "Two digits, letter, three digits, region")
                        else tr("قالب پلاک درست نیست", "Plate format is not valid")) },
                    modifier = Modifier.fillMaxWidth())
                Text(tr("فقط روی همین گوشی ذخیره می‌شود و در پشتیبان رمزنگاری‌شده می‌آید.", "Stored on this phone only and included in the encrypted backup."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = plateOk, onClick = { onSave(name.trim(), plate.trim()) }) { Text(tr("ذخیره", "Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("انصراف", "Cancel")) } },
    )
}

/* ---------------------------------------------------------------- month hero */

@Composable
private fun MonthHero(
    monthName: String, totals: ServiceTotals, workDays: Int, goal: Double, privacy: Boolean,
    onTogglePrivacy: () -> Unit, onSetGoal: () -> Unit, holidayTitle: String?,
) {
    val hero = heroColors()
    GradientCard(brush = heroBrush(), contentPadding = 18.dp, modifier = Modifier.testTag("home-hero")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("درآمد سرویس‌های $monthName", "$monthName trip income"), Modifier.weight(1f), color = hero.muted,
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Surface(shape = RoundedCornerShape(50), color = hero.accent.copy(alpha = 0.14f), contentColor = hero.accent) {
                Text(tr("${money(totals.count)} سرویس", "${totals.count} trips"), Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            IconButton(onClick = onTogglePrivacy, modifier = Modifier.size(36.dp)) {
                Icon(if (privacy) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    if (privacy) tr("نمایش مبالغ", "Show amounts") else tr("پنهان کردن مبالغ", "Hide amounts"),
                    tint = hero.muted, modifier = Modifier.size(20.dp))
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 2.dp)) {
            Text(amount(totals.totalIncome), Modifier.testTag("month-income"), color = hero.text,
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp, lineHeight = 46.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tr("تومان", "Toman"), color = hero.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 6.dp))
        }
        if (goal > 0) {
            val progress = (totals.totalIncome / goal).toFloat()
            val percent = (progress * 100).toInt().coerceAtLeast(0)
            val remaining = (goal - totals.totalIncome).coerceAtLeast(0.0)
            Spacer(Modifier.height(10.dp))
            WavyProgress(progress, color = hero.accent, track = hero.track,
                contentDescription = tr("$percent درصد هدف ماه", "$percent percent of the monthly target"))
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(tr("${money(percent)}٪ هدف ماه", "$percent% of target"), color = hero.muted, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                Text(when {
                    privacy -> ""
                    remaining <= 0.0 -> tr("هدف ماه محقق شد", "Target reached")
                    else -> tr("${millions(remaining)} میلیون مانده", "${millions(remaining)}M to go")
                }, color = hero.muted, style = MaterialTheme.typography.labelSmall)
            }
        } else {
            TextButton(onClick = onSetGoal, contentPadding = PaddingValues(0.dp), modifier = Modifier.heightIn(min = 36.dp)) {
                Icon(Icons.Outlined.Flag, null, Modifier.size(16.dp), tint = hero.accent)
                Spacer(Modifier.width(6.dp))
                Text(tr("تعیین هدف درآمد ماهانه", "Set a monthly income target"), color = hero.accent, style = MaterialTheme.typography.labelLarge)
            }
        }
        holidayTitle?.takeIf { !privacy }?.let {
            Text(tr("تعطیل رسمی: $it", "Public holiday: $it"), color = Color(0xFFFFD6B1), style = MaterialTheme.typography.bodySmall,
                maxLines = 2, modifier = Modifier.padding(top = 6.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HeroMini(tr("کیلومتر", "Kilometres"), money(totals.totalKm), Icons.Outlined.Route, Modifier.weight(1f).fillMaxHeight())
            HeroMini(tr("ساعت", "Hours"), Analytics.formatHours(totals.totalHours), Icons.Outlined.Schedule, Modifier.weight(1f).fillMaxHeight())
            HeroMini(tr("روز کاری", "Work days"), money(workDays), Icons.Outlined.EventAvailable, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

private fun millions(value: Double): String {
    val m = Math.round(value / 100_000.0) / 10.0
    return if (m == Math.floor(m)) m.toLong().toString() else m.toString()
}

@Composable
private fun HeroMini(label: String, value: String, icon: ImageVector, modifier: Modifier) {
    val hero = heroColors()
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = hero.tile) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(icon, null, Modifier.size(14.dp), tint = hero.muted)
                Text(label, color = hero.muted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(value, color = hero.text, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp), fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/* ---------------------------------------------------------- needs attention */

/** «نیاز به توجه»: the three most pressing items of the notification centre, with a direct action. */
@Composable
private fun AttentionCard(items: List<AttentionItem>, onOpen: (AttentionItem) -> Unit, onAll: () -> Unit) {
    PaperCard(modifier = Modifier.testTag("home-attention-card"), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("نیاز به توجه", "Needs attention"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onAll) { Text(tr("همه", "All") + if (items.size > 3) " (${money(items.size)})" else "") }
        }
        items.take(3).forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            HomeAttentionRow(item) { onOpen(item) }
        }
    }
}

@Composable
private fun HomeAttentionRow(item: AttentionItem, onClick: () -> Unit) {
    val urgent = item.level == AttentionLevel.URGENT
    val tone = when {
        urgent -> Tone.ERROR
        item.kind == AttentionKind.INSTALLMENT -> Tone.SECONDARY
        item.kind == AttentionKind.BACKUP -> Tone.PRIMARY
        else -> Tone.WARNING
    }
    Surface(onClick = onClick, color = Color.Transparent, modifier = Modifier.fillMaxWidth().testTag("attention-${item.id}")) {
        Row(Modifier.heightIn(min = 64.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapeIcon(item.kind.icon, tone = tone, shape = ExpressiveShapes.Cookie6, size = 42.dp)
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // Colour is never the only signal: the state or the next action is always written.
            when {
                urgent && (item.days ?: 0) < 0 || urgent && item.kind == AttentionKind.MAINTENANCE ->
                    TonePill(tr("گذشته", "Overdue"), tone = Tone.ERROR, icon = Icons.Outlined.Error)
                item.kind == AttentionKind.DOCUMENT -> OutlinedButton(onClick = onClick, modifier = Modifier.heightIn(min = 36.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp)) { Text(tr("تمدید", "Renew")) }
                item.kind == AttentionKind.INSTALLMENT -> FilledTonalButton(onClick = onClick, modifier = Modifier.heightIn(min = 36.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp)) { Text(tr("پرداخت", "Pay")) }
                item.kind == AttentionKind.BACKUP -> FilledTonalButton(onClick = onClick, modifier = Modifier.heightIn(min = 36.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp)) { Text(tr("پشتیبان", "Back up")) }
                else -> TonePill(tr("به‌زودی", "Soon"), tone = Tone.WARNING)
            }
        }
    }
}

/* ----------------------------------------------------------------- shortcuts */

@Composable
private fun Shortcuts(onQuickAdd: () -> Unit, onMaintenance: () -> Unit, onAssistant: () -> Unit, onCalendar: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut(tr("ثبت سریع", "Quick add"), Icons.Outlined.Bolt, Tone.PRIMARY, ExpressiveShapes.Cookie9,
            Modifier.weight(1f).fillMaxHeight().testTag("home-quick-add"), onQuickAdd)
        Shortcut(tr("تعمیرات", "Repairs"), Icons.Outlined.Build, Tone.WARNING, ExpressiveShapes.Clover, Modifier.weight(1f).fillMaxHeight(), onMaintenance)
        Shortcut(tr("دستیار هوشمند", "Assistant"), Icons.Outlined.AutoAwesome, Tone.SECONDARY, ExpressiveShapes.Sunny,
            Modifier.weight(1f).fillMaxHeight(), onAssistant)
        Shortcut(tr("تقویم", "Calendar"), Icons.Outlined.CalendarMonth, Tone.POSITIVE, ExpressiveShapes.Cookie6, Modifier.weight(1f).fillMaxHeight(), onCalendar)
    }
}

@Composable
private fun Shortcut(label: String, icon: ImageVector, tone: Tone, shape: androidx.compose.ui.graphics.Shape, modifier: Modifier, onClick: () -> Unit) {
    val dark = com.khodroyar.app.ui.theme.LocalDarkTheme.current
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(if (dark) 18.dp else 14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = if (dark) null else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.heightIn(min = 84.dp).padding(horizontal = 4.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ShapeIcon(icon, tone = tone, shape = shape, size = 38.dp)
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

/* --------------------------------------------------------------- trend block */

/** Compact native controls; the time axis deliberately advances towards the right in Persian too. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrendSection(
    dailyRows: List<com.khodroyar.app.data.db.DailyTotals>,
    today: String,
    onOpenReports: () -> Unit,
    monthlyGoal: Double = 0.0,
) {
    var scale by rememberSaveable { mutableStateOf(Analytics.TrendScale.MONTH) }
    var metric by rememberSaveable { mutableStateOf(TrendMetric.INCOME) }
    var barView by rememberSaveable { mutableStateOf(false) }
    val points = remember(dailyRows, scale, today) { DailyTrends.points(dailyRows, scale, today) }
    val periodLabels = mapOf(
        Analytics.TrendScale.WEEK to tr("هفتگی", "Weekly"),
        Analytics.TrendScale.MONTH to tr("ماهانه", "Monthly"),
        Analytics.TrendScale.YEAR to tr("سالانه", "Yearly"),
    )
    val metricLabels = mapOf(TrendMetric.INCOME to tr("درآمد", "Income"), TrendMetric.KM to tr("کیلومتر", "Distance"),
        TrendMetric.HOURS to tr("ساعت", "Hours"), TrendMetric.COUNT to tr("تعداد", "Trips"))
    PaperCard(modifier = Modifier.testTag("home-trend")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("روند عملکرد", "Performance"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onOpenReports) { Text(tr("گزارش", "Reports")) }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            ChartChoice(Analytics.TrendScale.entries.toList(), scale, { periodLabels.getValue(it) }, { scale = it }, "home-period")
            ChartChoice(TrendMetric.entries.toList(), metric, { metricLabels.getValue(it) }, { metric = it }, "home-metric")
            Row {
                IconToggleButton(checked = !barView, onCheckedChange = { barView = false }, modifier = Modifier.testTag("home-line-toggle")) {
                    Icon(Icons.Outlined.ShowChart, tr("نمودار خطی", "Line chart"), tint = if (!barView) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconToggleButton(checked = barView, onCheckedChange = { barView = true }, modifier = Modifier.testTag("home-bar-toggle")) {
                    Icon(Icons.Outlined.BarChart, tr("نمودار ستونی", "Bar chart"), tint = if (barView) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // The monthly income target is only comparable with monthly (and, ×12, yearly) income.
        val goalLine = HomeGoalLine.of(monthlyGoal, metric == TrendMetric.INCOME, scale)
        val goalLabel = when (scale) {
            Analytics.TrendScale.YEAR -> tr("هدف سالانه (۱۲ × ماهانه)", "Yearly target (12 × monthly)")
            else -> tr("هدف ماهانه", "Monthly target")
        }
        if (points.count { !it.isEmpty } < 2) {
            InsufficientData(tr("دادهٔ کافی نیست", "Not enough data"))
        } else if (barView) {
            TrendBarChart(points, metric, modifier = Modifier.testTag("home-bar-chart"), barHeight = 180.dp,
                timelineDirection = LayoutDirection.Ltr, showPointSelector = false, goalValue = goalLine, goalLabel = goalLabel)
        } else {
            TrendLineChart(points, metric, modifier = Modifier.testTag("home-line-chart"), height = 180.dp,
                timelineDirection = LayoutDirection.Ltr, showPointSelector = false, goalValue = goalLine, goalLabel = goalLabel)
        }
    }
}

@Composable
private fun <T> ChartChoice(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, tag: String) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.testTag(tag).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(label(selected), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(label(option)) }, onClick = { onSelect(option); open = false },
                    trailingIcon = if (option == selected) { { Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)) } } else null)
            }
        }
    }
}
