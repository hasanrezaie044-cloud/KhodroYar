package com.khodroyar.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.CarType
import com.khodroyar.app.core.rates.IncomeCalculator
import com.khodroyar.app.core.rates.Rates
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.records.PersonnelLinks
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.prefs.ServicePresets
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import kotlinx.coroutines.launch

/** «انتخاب نوع» (6.5.0: on Home's «ثبت سریع»): what each of the eight type cookies opens. */
enum class QuickAddTarget(val label: String, val icon: ImageVector, val tone: Tone) {
    SERVICE("سرویس", Icons.Outlined.Route, Tone.PRIMARY),
    FUEL("سوخت", Icons.Outlined.LocalGasStation, Tone.SECONDARY),
    MAINTENANCE("تعمیر", Icons.Outlined.Build, Tone.WARNING),
    PURCHASE("خرید شخصی", Icons.Outlined.ShoppingBag, Tone.PRIMARY),
    INCOME("درآمد شخصی", Icons.Outlined.Savings, Tone.POSITIVE),
    INSTALLMENT("پرداخت قسط", Icons.Outlined.Payments, Tone.SECONDARY),
    INSURANCE("بیمه و مدرک", Icons.Outlined.Shield, Tone.ERROR),
    LOAN("وام جدید", Icons.Outlined.AccountBalance, Tone.NEUTRAL),
}

/** A one-touch service: the last saved service or a saved preset, re-dated to today. */
internal data class OneTouch(
    val key: String, val title: String, val icon: ImageVector, val type: ServiceType, val carType: String,
    val origin: String, val destination: String, val passengers: String, val km: Double, val hours: Double,
    val startTime: String, val endTime: String, val tollCount: Int,
    val missionFood: Double = 0.0, val missionToll: Double = 0.0, val missionFine: Double = 0.0,
    val personnelIds: String = "",
)

internal fun ServiceEntity.asOneTouch(title: String) = OneTouch("last", title, Icons.Outlined.Replay, ServiceType.fromWire(type), carType,
    origin, destination, passengers, km, hours, startTime, endTime, tollCount, missionFood, missionToll, missionFine, personnelIds)

/** The most recent service by date, then by save time. */
internal fun lastService(services: List<ServiceEntity>): ServiceEntity? =
    services.maxWithOrNull(compareBy<ServiceEntity>({ it.date }, { it.timestamp }))

/** Saves [t] as a NEW service dated today (no request number, photo or delivery state); returns the new id. */
internal suspend fun saveOneTouch(repository: AppRepository, t: OneTouch): String = repository.addService(
    date = Jalali.todayString(), type = t.type, carType = t.carType, km = t.km, hours = t.hours, workHours = t.hours,
    startTime = t.startTime, endTime = t.endTime, origin = t.origin, destination = t.destination, passengers = t.passengers,
    requestNumber = "", tollCount = t.tollCount, missionFood = t.missionFood, missionToll = t.missionToll, missionFine = t.missionFine,
    personnelIds = t.personnelIds,
)

internal fun oneTouchIncome(t: OneTouch, rates: Rates): Long = IncomeCalculator.calculate(
    t.type, t.km, t.hours, t.tollCount, t.missionFood, t.missionToll, t.missionFine, rates,
    t.startTime.ifBlank { null }, t.endTime.ifBlank { null },
)

/** 6.6.0: the Home «ثبت سریع» tile opens the registration options in this sheet (no «ثبت جدید» block on Home). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickRegistrationSheet(repository: AppRepository, onDismiss: () -> Unit, onFastEntry: () -> Unit, onPick: (QuickAddTarget) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surfaceContainerLowest, modifier = Modifier.testTag("home-quick-sheet")) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickRegistrationSection(repository, highlighted = false, onPick = onPick, onSaved = onDismiss)
            // The former direct action of this tile (quick expense with review / undo) stays one tap away.
            Surface(onClick = onFastEntry, shape = RoundedCornerShape(18.dp), color = scheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("quick-sheet-fast-entry")) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShapeIcon(Icons.Outlined.Bolt, tone = Tone.PRIMARY, size = 34.dp)
                    Column(Modifier.weight(1f)) {
                        Text("هزینهٔ فوری", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("عنوان و مبلغ، با بررسی و امکان برگشت", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/**
 * 6.5.0 «ثبت سریع» on Home: everything the old «ثبت جدید» sheet offered now lives here — the eight type cookies
 * (each opens the same form as before) and the one-touch cards (last service / presets, saved for today with the
 * wizard's income engine). The centre «ثبت» of the bottom bar brings the user to this section.
 */
@Composable
fun QuickRegistrationSection(repository: AppRepository, highlighted: Boolean, onPick: (QuickAddTarget) -> Unit, modifier: Modifier = Modifier,
                             onSaved: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val scheme = MaterialTheme.colorScheme
    val settings by repository.settings.collectAsState(initial = repository.settingsNow)
    val services by repository.services().collectAsState(initial = emptyList())
    val rates by repository.activeRates.collectAsState(initial = Rates.DEFAULT)
    val people by repository.personnel().collectAsState(initial = emptyList())
    val today = remember { Jalali.todayString() }
    val cards = remember(services, settings.servicePresetsJson, people) {
        val names = people.associate { it.id to it.name }
        buildList {
            lastService(services)?.let { add(it.asOneTouch(if (it.date == Jalali.addDays(today, -1)) "مثل دیروز" else "مثل آخرین سرویس")) }
            ServicePresets.parse(settings.servicePresetsJson).forEach { p ->
                val type = ServiceType.fromWireOrNull(p.type) ?: return@forEach
                add(OneTouch("preset-${p.id}", p.name, Icons.Outlined.Bookmark, type, p.carType.ifBlank { CarType.SOREN.wire },
                    p.origin, p.destination, p.passengers, p.km, p.hours, p.startTime, p.endTime, p.tollCount,
                    personnelIds = PersonnelLinks.idsForText(p.passengers, names)))
            }
        }
    }
    var saving by remember { mutableStateOf<String?>(null) }
    val border by androidx.compose.animation.animateColorAsState(
        if (highlighted) scheme.primary else scheme.outlineVariant, label = "quick-highlight")
    val dark = com.khodroyar.app.ui.theme.LocalDarkTheme.current
    Surface(modifier.fillMaxWidth().testTag("home-quick-section"), shape = RoundedCornerShape(if (dark) 22.dp else 18.dp),
        color = scheme.surfaceContainerLowest,
        border = androidx.compose.foundation.BorderStroke(if (highlighted) 2.dp else 1.dp, border)) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AddCircleOutline, null, Modifier.size(20.dp), tint = scheme.primary)
                Spacer(Modifier.width(6.dp))
                Text("ثبت سریع", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("چه چیزی را می‌خواهید ثبت کنید؟", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.height(8.dp))
            QuickAddTarget.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                    row.forEach { target ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                            .clickable(onClickLabel = target.label, role = androidx.compose.ui.semantics.Role.Button) { onPick(target) }
                            .padding(vertical = 8.dp).testTag("quick-add-type-${target.name.lowercase()}"),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ShapeIcon(target.icon, tone = target.tone, shape = cookieFor(target), size = 48.dp)
                            Text(target.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            if (cards.isNotEmpty()) {
                Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("با یک لمس", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Text("پریست‌ها و تکرار آخرین ثبت", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(cards, key = { it.key }) { card ->
                        OneTouchCard(card, oneTouchIncome(card, rates), busy = saving != null) {
                            saving = card.key
                            scope.launch {
                                val ok = runCatching { saveOneTouch(repository, card) }
                                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.isSuccess
                                saving = null
                                toast.show(if (ok) "سرویس «${card.type.label}» برای امروز ثبت شد" else "ثبت انجام نشد")
                                if (ok) onSaved()
                            }
                        }
                    }
                }
                if (cards.any { it.key == "last" }) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.TouchApp, null, Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text("نگه‌داشتن دکمهٔ «ثبت» = تکرار آخرین سرویس", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun cookieFor(target: QuickAddTarget): Shape = when (target.ordinal % 4) {
    0 -> ExpressiveShapes.Cookie9
    1 -> ExpressiveShapes.Sunny
    2 -> ExpressiveShapes.Cookie6
    else -> ExpressiveShapes.Cookie9
}

@Composable
private fun OneTouchCard(card: OneTouch, income: Long, busy: Boolean, onSave: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(22.dp), color = scheme.surfaceContainer, modifier = Modifier.width(212.dp).testTag("quick-add-card-${card.key}")) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShapeIcon(card.icon, tone = Tone.POSITIVE, size = 30.dp)
                Spacer(Modifier.width(8.dp))
                Text(card.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            val route = listOf(card.origin, card.destination).filter { it.isNotBlank() }.joinToString(" ← ")
            Text(listOf(card.type.label, route).filter { it.isNotBlank() }.joinToString("  |  "), style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val second = buildList {
                if (card.startTime.isNotBlank() || card.endTime.isNotBlank()) add("${card.startTime.ifBlank { "—" }} تا ${card.endTime.ifBlank { "—" }}")
                if (card.km > 0) add("${money(card.km)} کم")
                if (card.tollCount > 0) add("${money(card.tollCount)} عوارضی")
            }.joinToString("  |  ")
            if (second.isNotEmpty()) Text(second, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${amount(income)} ت", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
                Button(onClick = onSave, enabled = !busy, shape = RoundedCornerShape(50), contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.heightIn(min = 36.dp).testTag("quick-add-save-${card.key}")) {
                    Icon(Icons.Outlined.Bolt, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("ثبت")
                }
            }
        }
    }
}

/** Long-press on ＋: confirm, then save the last service again for today. */
@Composable
fun RepeatLastServiceDialog(repository: AppRepository, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val services by repository.services().collectAsState(initial = emptyList())
    val rates by repository.activeRates.collectAsState(initial = Rates.DEFAULT)
    val last = lastService(services)
    var busy by remember { mutableStateOf(false) }
    if (last == null) {
        AlertDialog(onDismissRequest = onDismiss, confirmButton = { TextButton(onClick = onDismiss) { Text("باشه") } },
            title = { Text("تکرار آخرین سرویس") }, text = { Text("هنوز سرویسی ثبت نشده است.") })
        return
    }
    val t = last.asOneTouch("")
    val route = listOf(t.origin, t.destination).filter { it.isNotBlank() }.joinToString(" ← ")
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("repeat-last-dialog"),
        title = { Text("تکرار آخرین سرویس") },
        text = { Text(listOf("${t.type.label} برای امروز", route, "${amount(oneTouchIncome(t, rates))} تومان").filter { it.isNotBlank() }.joinToString("\n")) },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val ok = runCatching { saveOneTouch(repository, t) }
                        .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.isSuccess
                    toast.show(if (ok) "سرویس «${t.type.label}» برای امروز ثبت شد" else "ثبت انجام نشد")
                    onDismiss()
                }
            }, modifier = Modifier.testTag("repeat-last-confirm")) { Text("ثبت") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
    )
}
