package com.khodroyar.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.analytics.*
import com.khodroyar.app.core.finance.MaintenanceType
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.appAccents

/**
 * Board 18 periodic row: cookie icon, name, km status, a progress bar in the status colour, and «انجام شد» when
 * the service is overdue (it records the replacement). The ETA line and the target editor stay available.
 */
@Composable
internal fun MaintenanceForecastCard(
    type: MaintenanceType, due: Analytics.ServiceDue, pace: DrivingPace?, today: String,
    configured: Boolean, onRecord: () -> Unit, onSettings: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val tone = when { configured && due.isOverdue -> Tone.ERROR; configured && due.isDueSoon -> Tone.WARNING; else -> Tone.POSITIVE }
    val color = when (tone) { Tone.ERROR -> scheme.error; Tone.WARNING -> toneColors(Tone.WARNING).content; else -> appAccents.positive }
    val eta = MaintenanceForecast.eta(due.remainingKm, pace, today, configured)
    val remaining = due.remainingKm
    val progress = when {
        !configured || remaining == null || due.intervalKm <= 0 -> 0f
        due.isOverdue -> 1f
        else -> ((due.intervalKm - remaining) / due.intervalKm).toFloat().coerceIn(0f, 1f)
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("maintenance-${type.wire}")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShapeIcon(when (type) {
                MaintenanceType.OIL_CHANGE -> Icons.Outlined.OilBarrel
                MaintenanceType.SPARK_PLUG -> Icons.Outlined.Bolt
                MaintenanceType.BRAKE_PAD -> Icons.Outlined.DiscFull
                MaintenanceType.FUEL_FILTER -> Icons.Outlined.FilterAlt
                else -> Icons.Outlined.Build
            }, tone = tone, size = 40.dp)
            Column(Modifier.weight(1f)) {
                Text(type.label, style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
                Text(listOfNotNull(
                    when {
                        !configured -> tr("موعد تنظیم نشده", "Target not configured")
                        remaining == null -> tr("کیلومتر خودرو مشخص نیست", "Current odometer is missing")
                        due.isOverdue -> "${money(kotlin.math.abs(remaining))} " + tr("کم از موعد گذشته", "km overdue")
                        else -> "${money(remaining)} " + tr("کم مانده", "km left")
                    },
                    due.intervalKm.takeIf { configured && it > 0 }?.let { "هر ${money(it)} کم" },
                ).joinToString("  |  "), style = MaterialTheme.typography.labelMedium, color = if (configured && due.isOverdue) color else scheme.onSurfaceVariant,
                    maxLines = 1)
            }
            if (configured && due.isOverdue) {
                Button(onClick = onRecord, shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.heightIn(min = 36.dp).testTag("maintenance-record-${type.wire}")) {
                    Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(tr("انجام شد", "Done"))
                }
            } else IconButton(onClick = onRecord, modifier = Modifier.testTag("maintenance-record-${type.wire}")) {
                Icon(Icons.Outlined.AddTask, tr("ثبت تعویض", "Record replacement"))
            }
            IconButton(onClick = onSettings, modifier = Modifier.size(40.dp)) { Icon(Icons.Outlined.Tune, tr("تنظیم موعد", "Set target"), Modifier.size(20.dp)) }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).background(scheme.surfaceContainerHighest, CircleShape)) {
            if (progress > 0f) Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(color, CircleShape))
        }
        if (eta != null) Text(tr("حدود", "About") + " ${eta.days} " + tr("روز", "days") + "  |  ${eta.date}", style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp).testTag("maintenance-eta-${type.wire}"))
    }
}
