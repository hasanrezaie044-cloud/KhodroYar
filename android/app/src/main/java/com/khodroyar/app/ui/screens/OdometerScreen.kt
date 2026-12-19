package com.khodroyar.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.finance.MaintenanceType
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens

/**
 * 6.8.0 (round 16, item 1): the page behind the Home km chip. It shows the current odometer
 * ([com.khodroyar.app.data.prefs.AppSettings.vehicleCurrentKm]) and updates it in place; Home, Maintenance,
 * the due-km reminders and the assistant all read that one setting, so the new value shows everywhere at once.
 */
@Composable
fun OdometerScreen(repository: AppRepository, onOpenMaintenance: () -> Unit, onDone: () -> Unit) {
    val toast = LocalToast.current
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)
    val current = settings.vehicleCurrentKm
    var text by rememberSaveable { mutableStateOf(if (current > 0) current.toLong().toString() else "") }
    val value = text.digitsOnly().toLongOrNull() ?: 0L
    val recentFuel by remember { repository.recentFuels(30) }.collectAsState(initial = emptyList())
    val lastFuelKm = remember(recentFuel) { recentFuel.filter { it.km > 0 }.maxByOrNull { it.date }?.km?.toLong() ?: 0L }
    val lower = current > 0 && value > 0 && value < current.toLong()

    fun save() {
        if (value <= 0L) { toast.show("کیلومتر فعلی را وارد کنید"); return }
        repository.updateSettings { it.copy(vehicleCurrentKm = value.toDouble()) }
        toast.show("کیلومتر فعلی ذخیره شد: ${money(value)} کیلومتر")
        onDone()
    }

    Column(Modifier.fillMaxSize().testTag("odometer-screen")) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).clearFocusOnTap()
                .padding(horizontal = AppDimens.screenPadding).padding(top = AppDimens.gutter, bottom = AppDimens.gutter),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val hero = heroColors()
            R11Hero(Modifier.testTag("odometer-current")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Speed, null, Modifier.size(18.dp), tint = hero.muted)
                    Spacer(Modifier.width(6.dp))
                    Text("کیلومتر فعلی خودرو", Modifier.weight(1f), color = hero.muted, style = MaterialTheme.typography.titleSmall)
                    R11HeroPill(settings.vehicleName.ifBlank { "خودروی من" })
                }
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
                    Text(if (current > 0) money(current) else "ثبت نشده", color = hero.text, fontWeight = FontWeight.Bold, maxLines = 1,
                        style = MaterialTheme.typography.displaySmall.copy(fontSize = 34.sp, lineHeight = 44.sp))
                    if (current > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text("کیلومتر", color = hero.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 6.dp))
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = hero.track)
                Text("همین عدد در خانه، نگهداری، یادآورهای سرویس و دستیار استفاده می‌شود.", color = hero.muted,
                    style = MaterialTheme.typography.labelMedium)
            }

            R11SectionLabel("به‌روزرسانی کیلومتر", icon = Icons.Outlined.Speed)
            R11BigField("کیلومتر جدید", text, { text = it.digitsOnly().take(9) }, Modifier.testTag("odometer-input"),
                suffix = "کیلومتر", imeAction = ImeAction.Done, maxDigits = 9)
            if (lastFuelKm > 0 && lastFuelKm.toDouble() != current) R11ChipRow("پیشنهاد:") {
                R11Chip("آخرین سوخت‌گیری: ${money(lastFuelKm)}", value == lastFuelKm, Modifier.testTag("odometer-from-fuel"),
                    icon = Icons.Outlined.LocalGasStation) { text = lastFuelKm.toString() }
            }
            if (lower) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.testTag("odometer-lower-warning")) {
                Icon(Icons.Outlined.WarningAmber, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                Text("این عدد از کیلومتر ثبت‌شدهٔ قبلی (${money(current)}) کمتر است؛ فقط برای اصلاح اشتباه ذخیره کنید.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }

            // What the new reading means for the configured maintenance items.
            val due = MaintenanceType.entries.mapNotNull { t ->
                val next = settings.nextKmFor(t.wire)
                if (next > 0) Triple(t.label, next, next - (if (value > 0) value.toDouble() else current)) else null
            }
            if (due.isNotEmpty()) {
                R11SectionLabel("موعد سرویس‌ها با این عدد", icon = Icons.Outlined.Build)
                R11Card(Modifier.testTag("odometer-due")) {
                    due.forEach { (label, next, left) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(if (left >= 0) "${money(left)} کیلومتر مانده" else "${money(-left)} کیلومتر گذشته",
                                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                                color = if (left < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        }
                        Text("موعد: ${money(next)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            R11ChipRow {
                R11Chip("نگهداری خودرو", false, Modifier.testTag("odometer-open-maintenance"), icon = Icons.Outlined.History) { onOpenMaintenance() }
            }
        }
        R11BottomBar(
            caption = if (value > 0) "کیلومتر جدید" else "کیلومتر فعلی را وارد کنید",
            amountText = if (value > 0) money(value) else null,
            unit = "کیلومتر",
            onCancel = onDone, onSave = { save() },
            saveLabel = "ذخیره کیلومتر", saveEnabled = value > 0,
            saveTag = "odometer-save", cancelTag = "odometer-cancel",
        )
    }
}
