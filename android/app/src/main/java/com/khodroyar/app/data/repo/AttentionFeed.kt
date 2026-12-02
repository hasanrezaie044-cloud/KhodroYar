package com.khodroyar.app.data.repo

import com.khodroyar.app.core.analytics.AttentionItem
import com.khodroyar.app.core.analytics.AttentionRules
import com.khodroyar.app.core.analytics.MaintenanceForecast
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.notifications.Notifications
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.conflate

/**
 * Gathers the inputs of the in-app notification centre (6.0.0). Read-only: nothing is written,
 * nothing leaves the device, and the reminder switches only control *push* notifications —
 * the centre always lists what is due.
 */
suspend fun AppRepository.attentionItems(today: String = Jalali.todayString()): List<AttentionItem> {
    val items = ArrayList<AttentionItem>()
    val settings = settingsNow

    // Periodic maintenance (same rules as the daily reminder worker).
    runCatching {
        val rates = ratesFor(Jalali.currentYear())
        val pace = drivingPace(today).first()
        val tracked = listOf(
            Triple("oil-change", "تعویض روغن", rates.oilChangeKmInterval),
            Triple("timing-belt", "تسمه تایم", rates.timingBeltKmInterval),
            Triple("spark-plug", "شمع", rates.sparkPlugKmInterval),
            Triple("brake-pad", "لنت ترمز", rates.brakePadKmInterval),
            Triple("fuel-filter", "فیلتر بنزین", rates.fuelFilterKmInterval),
        )
        for ((wire, label, interval) in tracked) {
            if (interval <= 0 && settings.nextKmFor(wire) <= 0) continue
            val due = maintenanceDue(wire, label, interval, settings.vehicleCurrentKm,
                nextKmOverride = settings.nextKmFor(wire), baseCurrentKm = settings.currentKmFor(wire))
            val configured = due.nextKm > 0 && (due.baseCurrentKm > 0 || settings.nextKmFor(wire) > 0)
            val eta = MaintenanceForecast.eta(due.remainingKm, pace, today, configured)
            AttentionRules.maintenance(wire, label, due, eta?.days, Notifications.TARGET_MAINTENANCE)?.let(items::add)
        }
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    // Next unpaid instalment of every loan.
    runCatching {
        for (loan in loansOnce()) {
            val next = loanSummary(loan).nextInstallment ?: continue
            val days = Jalali.daysBetween(today, next.dueDate)
            AttentionRules.installment(loan.id, loan.title, next.index, next.amount, next.dueDate, days,
                Notifications.TARGET_FINANCE)?.let(items::add)
        }
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    // Vehicle documents.
    listOf(
        Triple("body", "بیمه بدنه", settings.bodyInsuranceDate),
        Triple("third-party", "بیمه شخص ثالث", settings.vehicleInsuranceDate),
        Triple("inspection", "معاینه فنی", settings.inspectionDate),
    ).forEach { (key, label, date) ->
        val days = if (Jalali.parse(date) == null) null else Jalali.daysBetween(today, date)
        AttentionRules.document(key, label, date, days, Notifications.TARGET_INSURANCE)?.let(items::add)
    }

    AttentionRules.backup(settings.lastBackupAt, settings.backupIntervalDays, System.currentTimeMillis(),
        Notifications.TARGET_BACKUP)?.let(items::add)

    return AttentionRules.sort(items)
}

/** Re-evaluated whenever a relevant table or setting changes. */
fun AppRepository.attentionFeed(): Flow<List<AttentionItem>> =
    merge(maintenanceInputsChanged().map { }, loans().map { }, settings.map { })
        .onStart { emit(Unit) }
        .conflate()
        .map { attentionItems() }
