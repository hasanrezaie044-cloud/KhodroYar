package com.khodroyar.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.analytics.AttentionItem
import com.khodroyar.app.core.analytics.AttentionKind
import com.khodroyar.app.core.analytics.AttentionLevel
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.Rates
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.data.db.ServiceTotals
import com.khodroyar.app.notifications.TrafficCheckWorker
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.nav.ToolDestination
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.LocalDarkTheme

/**
 * 6.0.0 tools hub (board 12, the «ابزارها» tab): six module tiles with a live one-line summary and
 * a status pill where something is due, the assistant card, then calendar and backup.
 * Settings and search live in the tab header. The company work report stays a child of Reports.
 * 7.2.0: the company comparison is hidden unless the owner turns it on with five rapid taps on the small version line
 * at the very bottom (see [com.khodroyar.app.workreport.CompanyReportVisibility]); while on, it is listed here too.
 */
@Composable
fun ToolsHubScreen(
    activeTool: ToolDestination?,
    attentionCount: Int,
    onPick: (ToolDestination) -> Unit,
    onQuickAdd: () -> Unit,
    onCalendar: () -> Unit,
    onNotifications: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    repository: AppRepository? = null,
    settings: AppSettings = AppSettings(),
    attention: List<AttentionItem> = emptyList(),
    onBackup: () -> Unit = onSettings,
    onCompanyReport: () -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val companyVisible by remember { com.khodroyar.app.workreport.CompanyReportVisibility.flow(context) }.collectAsState()
    val detector = remember { com.khodroyar.app.workreport.FiveTapDetector() }
    val en = LocalLanguage.current == "en"
    val today = remember { Jalali.today() }
    val monthPrefix = remember(today) { "${today.year}/${today.month.toString().padStart(2, '0')}" }
    val monthName = Jalali.monthName(today.month)
    val summaries = repository?.let { toolSummaries(it, settings, attention, monthPrefix, monthName, today.year) } ?: emptyMap()

    Column(
        Modifier.fillMaxSize().testTag("tools-hub").verticalScroll(rememberScrollState())
            .padding(horizontal = AppDimens.screenPadding, vertical = AppDimens.gutter),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Board 12 order: fuel, finance | maintenance, insurance | rates, traffic.
        val tiles = listOf(ToolDestination.FUEL, ToolDestination.FINANCE, ToolDestination.MAINTENANCE,
            ToolDestination.INSURANCE, ToolDestination.RATES, ToolDestination.TRAFFIC) +
            ToolDestination.entries.filter { it !in boardOrder }
        tiles.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { item ->
                    val summary = summaries[item]
                    ToolTile(
                        title = if (en) item.englishTitle else item.title,
                        value = summary?.value ?: (if (en) item.englishSubtitle else item.subtitle),
                        supporting = summary?.supporting.orEmpty(),
                        pill = summary?.pill,
                        pillTone = summary?.pillTone ?: Tone.WARNING,
                        icon = toolIcon(item),
                        tone = toolTone(item),
                        shape = toolShape(item),
                        active = item == activeTool,
                        modifier = Modifier.weight(1f).fillMaxHeight().testTag("tool-${item.name}"),
                        onClick = { onPick(item) },
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        AssistantCard(Modifier.testTag("tool-${ToolDestination.AI_ASSISTANT.name}"),
            title = if (en) ToolDestination.AI_ASSISTANT.englishTitle else ToolDestination.AI_ASSISTANT.title,
            prompt = tr("«هزینهٔ هر کیلومترم در $monthName چقدر بود؟»", "“What did each kilometre cost me in $monthName?”"),
        ) { onPick(ToolDestination.AI_ASSISTANT) }
        HubRow(Icons.Outlined.CalendarMonth, tr("تقویم و تعطیلات", "Calendar & holidays"), "", onCalendar, "hub-calendar")
        HubRow(Icons.Outlined.DocumentScanner, if (en) ToolDestination.VISION_REPORT.englishTitle else ToolDestination.VISION_REPORT.title,
            if (en) ToolDestination.VISION_REPORT.englishSubtitle else ToolDestination.VISION_REPORT.subtitle,
            { onPick(ToolDestination.VISION_REPORT) }, "hub-vision-report")
        if (companyVisible) HubRow(Icons.Outlined.FactCheck, tr("مقایسهٔ کارکرد شرکت", "Company service counts"),
            tr("تاریخ و تعداد سرویس · آفلاین", "Dates and service counts · offline"), onCompanyReport, "hub-company-report")
        HubRow(Icons.Outlined.CloudDone, tr("پشتیبان‌گیری", "Backup"),
            "Documents/KhodroYar" + "  |  " + when {
                settings.autoBackupLastDate.isNotBlank() -> settings.autoBackupLastDate
                settings.lastBackupAt > 0 -> tr("ساخته شده", "done")
                else -> tr("هنوز ساخته نشده", "not yet")
            }, onBackup, "hub-backup")
        Spacer(Modifier.height(12.dp))
        // Discreet 5-tap spot: a plain version line, no ripple/role, nothing hints at a hidden feature.
        Text("خودرویار ${com.khodroyar.app.BuildConfig.VERSION_NAME}",
            modifier = Modifier.fillMaxWidth().testTag("hub-version")
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {
                    if (detector.tap()) {
                        val on = com.khodroyar.app.workreport.CompanyReportVisibility.toggle(context)
                        android.widget.Toast.makeText(context, if (on) "مقایسهٔ کارکرد شرکت فعال شد (گزارش‌ها و ابزارها)" else "مقایسهٔ کارکرد شرکت پنهان شد",
                            android.widget.Toast.LENGTH_SHORT).show()
                    }
                }.padding(vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

private val boardOrder = setOf(ToolDestination.FUEL, ToolDestination.FINANCE, ToolDestination.MAINTENANCE,
    ToolDestination.INSURANCE, ToolDestination.RATES, ToolDestination.TRAFFIC, ToolDestination.AI_ASSISTANT,
    ToolDestination.VISION_REPORT)

private data class ToolSummary(val value: String, val supporting: String, val pill: String? = null, val pillTone: Tone = Tone.WARNING)

/** Live one-liners for the tiles, from the same sources the home screen uses. */
@Composable
private fun toolSummaries(
    repository: AppRepository, settings: AppSettings, attention: List<AttentionItem>,
    monthPrefix: String, monthName: String, year: Int,
): Map<ToolDestination, ToolSummary> {
    val monthFuel by remember(monthPrefix) { repository.fuelCost(monthPrefix) }.collectAsState(initial = 0.0)
    val monthLiters by remember(monthPrefix) { repository.fuelLiters(monthPrefix) }.collectAsState(initial = 0.0)
    val monthTotals by remember(monthPrefix) { repository.serviceTotals(monthPrefix) }.collectAsState(initial = ServiceTotals())
    val yearMaintenance by remember(year) { repository.maintenanceCost("$year") }.collectAsState(initial = 0.0)
    val loans by remember { repository.loans() }.collectAsState(initial = emptyList())
    val rates by repository.activeRates.collectAsState(initial = Rates())
    val todayStr = remember { Jalali.todayString() }
    val next = remember(loans, todayStr) {
        loans.flatMap { repository.loanSummary(it).schedule }.filter { !it.paid }.minByOrNull { it.dueDate }
    }
    val sep = "  |  "
    val out = LinkedHashMap<ToolDestination, ToolSummary>()

    val per100 = if (monthTotals.totalKm > 0 && monthLiters > 0) monthLiters / monthTotals.totalKm * 100 else null
    out[ToolDestination.FUEL] = ToolSummary(
        per100?.let { "${money(Math.round(it * 10) / 10.0)} " + tr("لیتر در ۱۰۰", "L/100 km") }
            ?: (if (monthLiters > 0) "${money(monthLiters)} " + tr("لیتر", "L") else tr("ثبتی در این ماه نیست", "Nothing this month")),
        "$monthName$sep${amount(monthFuel)} " + tr("تومان", "T"),
    )
    out[ToolDestination.FINANCE] = next?.let { inst ->
        val d = Jalali.parse(inst.dueDate)
        ToolSummary(tr("قسط بعد: ", "Next: ") + (d?.let { "${it.day} ${Jalali.monthName(it.month)}" } ?: inst.dueDate),
            "${amount(inst.amount)} " + tr("تومان", "T"),
            pill = if (inst.overdue) tr("معوق", "Overdue") else null, pillTone = Tone.ERROR)
    } ?: ToolSummary(tr("قسط بازی نیست", "No open instalments"), tr("وام، خرید و درآمد شخصی", "Loans, purchases, income"))

    val maint = attention.filter { it.kind == AttentionKind.MAINTENANCE }
    val urgentMaint = maint.count { it.level == AttentionLevel.URGENT }
    out[ToolDestination.MAINTENANCE] = ToolSummary(amount(yearMaintenance), tr("هزینهٔ $year", "$year costs"),
        pill = when {
            urgentMaint > 0 -> tr("${money(urgentMaint)} فوری", "$urgentMaint urgent")
            maint.isNotEmpty() -> tr("${money(maint.size)} نزدیک", "${maint.size} soon")
            else -> null
        }, pillTone = if (urgentMaint > 0) Tone.ERROR else Tone.WARNING)

    val doc = attention.filter { it.kind == AttentionKind.DOCUMENT && it.days != null }.minByOrNull { it.days!! }
    out[ToolDestination.INSURANCE] = doc?.let {
        val days = it.days!!
        ToolSummary(
            if (days < 0) tr("${money(-days)} روز گذشته", "${-days} days overdue") else tr("${money(days)} روز تا انقضا", "$days days left"),
            it.title,
            pill = if (it.level == AttentionLevel.URGENT) tr("فوری", "Urgent") else tr("نزدیک", "Soon"),
            pillTone = if (it.level == AttentionLevel.URGENT) Tone.ERROR else Tone.WARNING)
    } ?: ToolSummary(tr("موردی نزدیک نیست", "Nothing due"), tr("بیمه بدنه، ثالث و معاینه", "Body, third party, inspection"))

    out[ToolDestination.RATES] = ToolSummary(
        if (rates.fixedRequestKm > 0) "${amount(rates.fixedRequestKm)} / " + tr("کیلومتر", "km") else tr("نرخ ثبت نشده", "No rate yet"),
        tr("سال مالی $year", "Fiscal year $year"))

    val trafficRoutes by remember { repository.trafficRoutes() }.collectAsState(initial = null)
    val firstRoute = trafficRoutes?.firstOrNull()
    val level = remember(settings.trafficLastLevels, firstRoute?.id) {
        firstRoute?.let { TrafficCheckWorker.parseLevels(settings.trafficLastLevels)[it.id] }
    }
    out[ToolDestination.TRAFFIC] = ToolSummary(
        when {
            trafficRoutes?.isEmpty() == true -> tr("مسیری نیست", "No routes")
            level == "HEAVY" -> tr("سنگین", "Heavy"); level == "MODERATE" -> tr("نیمه‌سنگین", "Moderate"); level == "SMOOTH" -> tr("روان", "Smooth")
            else -> tr("بررسی مسیر", "Check route")
        },
        firstRoute?.let { com.khodroyar.app.traffic.TrafficRoutes.split(it.title).second.ifBlank { com.khodroyar.app.traffic.TrafficRoutes.split(it.title).first } }
            ?: if (trafficRoutes == null) tr("مبارکه ← اصفهان", "Mobarakeh → Isfahan") else tr("مسیرهای ترافیک", "Traffic routes"),
        pill = if (level == "HEAVY") tr("سنگین", "Heavy") else null, pillTone = Tone.ERROR)
    return out
}

private fun toolIcon(t: ToolDestination): ImageVector = when (t) {
    ToolDestination.FUEL -> Icons.Outlined.LocalGasStation
    ToolDestination.FINANCE -> Icons.Outlined.AccountBalanceWallet
    ToolDestination.MAINTENANCE -> Icons.Outlined.Build
    ToolDestination.INSURANCE -> Icons.Outlined.Shield
    ToolDestination.RATES -> Icons.Outlined.Percent
    ToolDestination.TRAFFIC -> Icons.Outlined.Traffic
    ToolDestination.AI_ASSISTANT -> Icons.Outlined.AutoAwesome
    ToolDestination.VISION_REPORT -> Icons.Outlined.DocumentScanner
}

private fun toolTone(t: ToolDestination): Tone = when (t) {
    ToolDestination.FUEL -> Tone.PRIMARY
    ToolDestination.FINANCE -> Tone.SECONDARY
    ToolDestination.MAINTENANCE -> Tone.WARNING
    ToolDestination.INSURANCE -> Tone.ERROR
    ToolDestination.RATES -> Tone.POSITIVE
    ToolDestination.TRAFFIC -> Tone.POSITIVE
    ToolDestination.AI_ASSISTANT -> Tone.PRIMARY
    ToolDestination.VISION_REPORT -> Tone.SECONDARY
}

private fun toolShape(t: ToolDestination): Shape = when (t) {
    ToolDestination.FUEL -> ExpressiveShapes.Cookie9
    ToolDestination.FINANCE -> ExpressiveShapes.Clover
    ToolDestination.MAINTENANCE -> ExpressiveShapes.Sunny
    ToolDestination.INSURANCE -> ExpressiveShapes.Cookie6
    ToolDestination.RATES -> ExpressiveShapes.Cookie9
    ToolDestination.TRAFFIC -> ExpressiveShapes.Sunny
    ToolDestination.AI_ASSISTANT -> ExpressiveShapes.Cookie4
    ToolDestination.VISION_REPORT -> ExpressiveShapes.Clover
}

@Composable
private fun ToolTile(
    title: String, value: String, supporting: String, pill: String?, pillTone: Tone,
    icon: ImageVector, tone: Tone, shape: Shape, active: Boolean, modifier: Modifier, onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 132.dp).semantics { role = Role.Button },
        shape = RoundedCornerShape(if (dark) 26.dp else 20.dp),
        color = if (active) scheme.primaryContainer else scheme.surfaceContainerLowest,
        border = if (dark && !active) null else BorderStroke(1.dp, if (active) scheme.primary.copy(alpha = 0.4f) else scheme.outlineVariant),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ShapeIcon(icon, tone = tone, shape = shape, size = 44.dp)
                Spacer(Modifier.weight(1f))
                if (pill != null) TonePill(pill, tone = pillTone)
                // Board 12: a small "opens" arrow points up and outwards (mirrored in RTL).
                else Icon(Icons.AutoMirrored.Outlined.CallMade, null, Modifier.size(16.dp),
                    tint = scheme.onSurfaceVariant.copy(alpha = 0.7f))
            }
            Spacer(Modifier.height(14.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (active) scheme.onPrimaryContainer else scheme.onSurface)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = if (active) scheme.onPrimaryContainer else scheme.onSurface)
            if (supporting.isNotBlank()) Text(supporting, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant)
        }
    }
}

/** Board 12 assistant card: ink-indigo (light) / deep petrol (dark) with the round arrow button. */
@Composable
private fun AssistantCard(modifier: Modifier, title: String, prompt: String, onClick: () -> Unit) {
    val hero = heroColors()
    val dark = LocalDarkTheme.current
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(if (dark) 26.dp else 22.dp),
        color = com.khodroyar.app.ui.theme.LocalAppAccents.current.heroGradient.first()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapeIcon(Icons.Outlined.AutoAwesome, shape = ExpressiveShapes.Cookie9, size = 46.dp,
                container = hero.tile.copy(alpha = 0.16f), content = hero.accent)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = hero.text)
                Text(prompt, style = MaterialTheme.typography.bodySmall, color = hero.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Surface(shape = CircleShape, color = hero.accent, contentColor = com.khodroyar.app.ui.theme.LocalAppAccents.current.heroGradient.first(), modifier = Modifier.size(44.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(22.dp)) }
            }
        }
    }
}

@Composable
private fun HubRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit, tag: String) {
    PaperCard(modifier = Modifier.testTag(tag), contentPadding = PaddingValues(0.dp), onClick = onClick) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapeIcon(icon, tone = Tone.NEUTRAL, shape = ExpressiveShapes.Circle, size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
