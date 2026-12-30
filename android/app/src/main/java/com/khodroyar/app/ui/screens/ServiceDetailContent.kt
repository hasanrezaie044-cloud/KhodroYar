package com.khodroyar.app.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.analytics.Analytics
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.CarType
import com.khodroyar.app.core.rates.IncomeCalculator
import com.khodroyar.app.core.rates.Rates
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.records.RecordDetails
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.heroBrush

/**
 * Opens the service wizard pre-filled from an existing service (board 08 «ثبت مشابه»). Provided by the shell;
 * when absent (e.g. isolated UI tests) the button is simply not shown.
 */
val LocalOpenSimilarService = staticCompositionLocalOf<((ServiceEntity) -> Unit)?> { null }

/**
 * Board 08 «جزئیات یک سرویس»: cookie icon + type + date, the income hero with its breakdown, the detail rows.
 *
 * The breakdown is recomputed with the rates of the service's own year and is shown only when that
 * recomputation reproduces the stored income exactly; otherwise (rates changed after saving, or the income
 * was entered differently) only the stored amount is shown, so the page never presents a breakdown that
 * does not add up to what was saved.
 */
@Composable
internal fun ServiceDetailContent(s: ServiceEntity, rates: Rates?) {
    val scheme = MaterialTheme.colorScheme
    val type = ServiceType.fromWire(s.type)
    val visual = WizardTypes.firstOrNull { it.first == type }
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ShapeIcon(visual?.second ?: Icons.Outlined.Route, tone = visual?.third ?: Tone.PRIMARY, size = 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(type.label, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("record-details-title"))
            Text("${RecordDetails.weekdayDate(s.date)}  |  ${CarType.fromWire(s.carType).label}",
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1)
        }
    }

    val breakdown = remember(s, rates) {
        rates?.let { r ->
            IncomeCalculator.breakdown(type, s.km, s.hours, s.tollCount, s.missionFood, s.missionToll, s.missionFine,
                s.startTime.ifBlank { null }, s.endTime.ifBlank { null }, r)
        }
    }
    val verified = breakdown != null && breakdown.finalAmount == s.income
    val year = Jalali.parse(s.date)?.year
    val hero = heroColors()
    GradientCard(brush = heroBrush(), contentPadding = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("درآمد این سرویس", Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            if (verified && year != null) Surface(shape = RoundedCornerShape(50), color = hero.accent.copy(alpha = 0.16f), contentColor = hero.accent,
                modifier = Modifier.testTag("record-details-rate-year")) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Outlined.CheckCircle, null, Modifier.size(14.dp))
                    Text("محاسبه با نرخ $year", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
            Text(amount(s.income), color = hero.text, style = MaterialTheme.typography.displaySmall.copy(fontSize = 34.sp, lineHeight = 44.sp),
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).testTag("record-details-amount"))
            Spacer(Modifier.width(8.dp))
            Text("تومان", color = hero.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 8.dp))
        }
        if (verified && breakdown != null && rates != null) {
            val lines = buildList {
                if (breakdown.kmAmount != 0.0) {
                    val pct = if (breakdown.kmPercent != 0.0) " +${money(breakdown.kmPercent)}٪" else ""
                    add("کیلومتر ${money(s.km)} × ${money(breakdown.kmRate)}$pct" to breakdown.kmAmount)
                }
                if (breakdown.hourly.totalAmount != 0.0) add("ساعت کارکرد ${Analytics.formatHours(s.hours)}" to breakdown.hourly.totalAmount)
                if (s.tollCount > 0) add("عوارضی ${money(s.tollCount)} × ${money(rates.toll)}" to s.tollCount * rates.toll)
                if (type == ServiceType.MISSION) {
                    val mission = s.missionFood + s.missionToll + s.missionFine
                    if (mission != 0.0) add("اقلام مأموریت" to mission)
                }
            }
            if (lines.isNotEmpty()) Spacer(Modifier.height(8.dp))
            lines.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(amount(value), color = hero.text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }

    val time = buildList {
        if (s.startTime.isNotBlank() || s.endTime.isNotBlank()) add("${s.startTime.ifBlank { "—" }} تا ${s.endTime.ifBlank { "—" }}")
        if (s.hours > 0) add("${Analytics.formatHours(s.hours)} ساعت")
    }.joinToString("  |  ")
    val kmTolls = buildList {
        if (s.km > 0) add("${money(s.km)} کم")
        if (s.tollCount > 0) add("${money(s.tollCount)} عوارضی")
    }.joinToString("  |  ")
    val rows = listOfNotNull(
        s.origin.trim().takeIf { it.isNotEmpty() }?.let { Triple(Icons.Outlined.RadioButtonUnchecked, "مبدأ", it) },
        s.destination.trim().takeIf { it.isNotEmpty() }?.let { Triple(Icons.Outlined.Place, "مقصد", it) },
        time.takeIf { it.isNotEmpty() }?.let { Triple(Icons.Outlined.Schedule, "زمان", it) },
        kmTolls.takeIf { it.isNotEmpty() }?.let { Triple(Icons.Outlined.Speed, "کیلومتر / عوارضی", it) },
        s.passengers.trim().takeIf { it.isNotEmpty() }?.let { Triple(Icons.Outlined.Group, "سرنشین", it) },
        s.requestNumber.trim().takeIf { it.isNotEmpty() }?.let { Triple(Icons.Outlined.ConfirmationNumber, "شماره درخواست", it) },
        s.missionFood.takeIf { it != 0.0 }?.let { Triple(Icons.Outlined.Restaurant, "غذای مأموریت", "${amount(it)} تومان") },
        s.missionToll.takeIf { it != 0.0 }?.let { Triple(Icons.Outlined.Toll, "عوارض مأموریت", "${amount(it)} تومان") },
        s.missionFine.takeIf { it != 0.0 }?.let { Triple(Icons.Outlined.Gavel, "جریمهٔ مأموریت", "${amount(it)} تومان") },
        // Big round A1: the free-text «توضیحات» typed on the form.
        s.description.trim().takeIf { it.isNotEmpty() }?.let {
            Triple(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.Notes, "توضیحات", it)
        },
    )
    if (rows.isNotEmpty()) PaperCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        rows.forEachIndexed { index, (icon, label, value) ->
            if (index > 0) HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))
            ServiceDetailRow(icon, label, value)
        }
    }
}

@Composable
private fun ServiceDetailRow(icon: ImageVector, label: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Text(label, Modifier.width(104.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
    }
}

/** Board 08 action row: «ویرایش» (filled), «ثبت مشابه» (tonal, when available) and a round delete button. */
@Composable
internal fun ServiceDetailActions(editEnabled: Boolean, onEdit: () -> Unit, onSimilar: (() -> Unit)?, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppDimens.gap), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onEdit, enabled = editEnabled, shape = RoundedCornerShape(50),
            modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("record-details-edit")) {
            Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("ویرایش", maxLines = 1)
        }
        if (onSimilar != null) FilledTonalButton(onClick = onSimilar, shape = RoundedCornerShape(50),
            modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight).testTag("record-details-similar")) {
            Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("ثبت مشابه", maxLines = 1)
        }
        OutlinedIconButton(onClick = onDelete, shape = CircleShape, modifier = Modifier.size(AppDimens.buttonHeight).testTag("record-details-delete"),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Icon(Icons.Outlined.Delete, "حذف", tint = MaterialTheme.colorScheme.error)
        }
    }
}

/** Plain-text summary for the share sheet; only what the user sees on the page, sent only when they tap share. */
internal fun shareService(context: Context, s: ServiceEntity) {
    val type = ServiceType.fromWire(s.type).label
    val text = buildList {
        add("$type — ${RecordDetails.weekdayDate(s.date)}")
        if (s.origin.isNotBlank() || s.destination.isNotBlank()) add("${s.origin.ifBlank { "—" }} ← ${s.destination.ifBlank { "—" }}")
        if (s.startTime.isNotBlank() || s.endTime.isNotBlank()) add("زمان: ${s.startTime.ifBlank { "—" }} تا ${s.endTime.ifBlank { "—" }}")
        if (s.km > 0) add("کیلومتر: ${money(s.km)}")
        if (s.hours > 0) add("ساعت کارکرد: ${Analytics.formatHours(s.hours)}")
        if (s.requestNumber.isNotBlank()) add("شماره درخواست: ${s.requestNumber}")
        if (s.description.isNotBlank()) add("توضیحات: ${s.description.trim()}")
        add("درآمد: ${money(s.income)} تومان")
    }.joinToString("\n")
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
