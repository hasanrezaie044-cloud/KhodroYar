package com.khodroyar.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.analytics.*
import com.khodroyar.app.core.finance.PurchaseCategory
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*

fun expenseGroupLabel(key: String): String = when (key) {
    "fuel" -> "سوخت"
    "maintenance" -> "تعمیر و نگهداری"
    else -> PurchaseCategory.fromWire(key.removePrefix("personal:")).label
}

/** Independent of the service-type filter: these are cash totals across all recorded categories. */
@Composable
internal fun FinancialComparisonSection(repository: AppRepository, from: String, to: String, today: String) {
    var expanded by remember { mutableStateOf(false) }
    val windows = remember(from, to, today) { runCatching { ReportWindow.forRange(from, to, today) }.getOrNull() }
    val window = windows?.first
    var comparison by remember { mutableStateOf<PeriodComparison?>(null) }
    LaunchedEffect(windows) {
        comparison = null
        if (windows != null) repository.comparison(windows.first, windows.second).collect { comparison = it }
    }
    // Board 10 «مقایسهٔ خالص»: this range against the previous equal-length range, as two bars.
    PaperCard(modifier = Modifier.testTag("financial-comparison")) {
        val data = comparison
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("مقایسهٔ خالص", "Net comparison"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            val pct = data?.takeIf { it.current.hasData && it.previous.hasData }?.let { PeriodInsights.percentChange(it.current.net, it.previous.net) }
            if (pct != null && !LocalPrivacyMode.current) {
                TonePill("${money(kotlin.math.abs(Math.round(pct)))}٪", tone = if (pct >= 0) Tone.POSITIVE else Tone.ERROR,
                    icon = if (pct >= 0) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward)
            } else window?.let { TonePill("${money(it.days)} ${tr("روز", "days")}", tone = Tone.NEUTRAL) }
        }
        Spacer(Modifier.height(12.dp))
        when {
            window == null -> Text(tr("بازهٔ معتبر و حداکثر ده‌ساله را انتخاب کنید.", "Choose a valid range of at most ten years."), color = MaterialTheme.colorScheme.error)
            data == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            !data.current.hasData && !data.previous.hasData -> Text(tr("برای این دو بازه ثبتی وجود ندارد.", "No records in these periods."))
            else -> {
                val top = maxOf(kotlin.math.abs(data.current.net), kotlin.math.abs(data.previous.net), 1.0)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ComparisonBar(tr("این بازه", "This range"), data.current.net, data.current.hasData, top, MaterialTheme.colorScheme.primary)
                    ComparisonBar(windowLabel(data.previousWindow), data.previous.net, data.previous.hasData, top,
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
                }
                if (!expanded && data.previous.hasData) data.increases.firstOrNull()?.let { rise ->
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.Info, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(tr("بیشترین رشد هزینه: ", "Largest cost rise: ") + expenseGroupLabel(rise.key) + " +${amount(rise.increase)} " + tr("تومان", "Toman"),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("comparison-details").fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (expanded) tr("بستن جزئیات", "Hide details") else tr("شاخص‌ها و تغییر هزینه", "Metrics and cost changes"))
                    Spacer(Modifier.width(6.dp)); Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                }
                if (expanded) {
                    HorizontalDivider(); Spacer(Modifier.height(12.dp))
                    InfoRow(tr("درآمد ثبت‌شده", "Recorded income"), amount(data.current.income) + " " + tr("تومان", "Toman"))
                    InfoRow(tr("هزینهٔ ثبت‌شده", "Recorded expenses"), amount(data.current.expense) + " " + tr("تومان", "Toman"))
                    InfoRow(tr("خالص خودرو / کیلومتر", "Vehicle net / km"), data.current.vehicleNetPerKm?.let { amount(it) + " " + tr("تومان", "Toman") } ?: "—")
                    InfoRow(tr("خالص خودرو / ساعت", "Vehicle net / hour"), data.current.vehicleNetPerHour?.let { amount(it) + " " + tr("تومان", "Toman") } ?: "—")
                    Text(tr("خالص خودرو: درآمد سرویس منهای سوخت و نگهداری", "Vehicle net: trip income minus fuel and maintenance"),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    if (data.increases.isEmpty()) Text(tr("افزایش هزینه‌ای در ثبت‌های این دو بازه دیده نشد.", "No recorded expense increase."), style = MaterialTheme.typography.bodySmall)
                    else {
                        Text(if (data.previous.hasData) tr("بیشترین افزایش هزینه", "Largest expense increases") else tr("بیشترین هزینهٔ ثبت‌شده", "Largest recorded expenses"), style = MaterialTheme.typography.titleSmall)
                        data.increases.forEach { change ->
                            InfoRow(expenseGroupLabel(change.key), "+${amount(change.increase)} " + tr("تومان", "Toman"), valueColor = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

/** «۱–۱۱ آبان»: a short label for a window inside one month, else the plain dates. */
@Composable
private fun windowLabel(window: ReportWindow): String {
    val a = Jalali.parse(window.start); val b = Jalali.parse(window.end)
    return if (a != null && b != null && a.year == b.year && a.month == b.month)
        "${a.day}–${b.day} ${Jalali.monthName(a.month)}" else "${window.start} — ${window.end}"
}

@Composable
private fun ComparisonBar(label: String, value: Double, hasData: Boolean, top: Double, color: androidx.compose.ui.graphics.Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.width(72.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        val fraction = if (hasData) (kotlin.math.abs(value) / top).toFloat().coerceIn(0.04f, 1f) else 0f
        Box(Modifier.weight(1f).height(10.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color, RoundedCornerShape(50)))
        }
        Text(if (!hasData) "—" else if (value < 0) "\u200E\u2212" + amount(-value) else amount(value),
            style = MaterialTheme.typography.titleSmall, maxLines = 1)
    }
}
