package com.khodroyar.app.core.analytics

/**
 * 6.0.0 in-app notification centre and the home "needs attention" card.
 *
 * Everything is computed on the device from data that already exists (maintenance targets,
 * loan schedules, document expiry dates and the last backup time). There is no new table,
 * no server and no network: an item disappears as soon as the underlying record changes.
 *
 * The rules here are pure so they are JVM-tested; [com.khodroyar.app.data.repo.attentionItems]
 * only gathers the inputs.
 */
enum class AttentionKind { MAINTENANCE, INSTALLMENT, DOCUMENT, BACKUP }

enum class AttentionLevel { URGENT, SOON }

data class AttentionItem(
    val id: String,
    val kind: AttentionKind,
    val level: AttentionLevel,
    val title: String,
    val body: String,
    /** Days until the due date: negative = overdue, null when the item is not date-based. */
    val days: Int? = null,
    /** One of the `Notifications.TARGET_*` values, so a tap lands where a push notification would. */
    val target: String,
)

object AttentionRules {
    /** Window shown in-app; wider than the push thresholds so the user sees it coming. */
    const val INSTALLMENT_WINDOW_DAYS = 10
    const val DOCUMENT_WINDOW_DAYS = 30
    const val DEFAULT_BACKUP_INTERVAL_DAYS = 14

    fun dayLabel(days: Int): String = when {
        days < 0 -> "${Analytics.formatNumber((-days).toLong())} روز گذشته"
        days == 0 -> "امروز"
        days == 1 -> "فردا"
        else -> "${Analytics.formatNumber(days.toLong())} روز دیگر"
    }

    fun installment(loanId: String, loanTitle: String, index: Int, amount: Long, dueDate: String, days: Int, target: String): AttentionItem? {
        if (days > INSTALLMENT_WINDOW_DAYS) return null
        return AttentionItem(
            id = "installment-$loanId-$index",
            kind = AttentionKind.INSTALLMENT,
            level = if (days <= 3) AttentionLevel.URGENT else AttentionLevel.SOON,
            title = "قسط ${Analytics.formatNumber(index.toLong())}، ${loanTitle.ifBlank { "وام" }}",
            body = "${Analytics.formatNumber(amount)} تومان، $dueDate، ${dayLabel(days)}",
            days = days,
            target = target,
        )
    }

    fun document(key: String, label: String, date: String, days: Int?, target: String): AttentionItem? {
        if (days == null || days > DOCUMENT_WINDOW_DAYS) return null
        return AttentionItem(
            id = "document-$key",
            kind = AttentionKind.DOCUMENT,
            level = if (days <= 3) AttentionLevel.URGENT else AttentionLevel.SOON,
            title = label,
            body = if (days < 0) "منقضی شده، $date" else "پایان اعتبار $date، ${dayLabel(days)}",
            days = days,
            target = target,
        )
    }

    fun maintenance(typeWire: String, label: String, due: Analytics.ServiceDue, etaDays: Int?, target: String): AttentionItem? {
        val remaining = due.remainingKm ?: return null
        if (!due.isOverdue && !due.isDueSoon) return null
        return AttentionItem(
            id = "maintenance-$typeWire",
            kind = AttentionKind.MAINTENANCE,
            level = if (due.isOverdue) AttentionLevel.URGENT else AttentionLevel.SOON,
            title = label,
            body = if (due.isOverdue) "${Analytics.formatNumber(-remaining)} کیلومتر از موعد گذشته"
            else "${Analytics.formatNumber(remaining)} کیلومتر تا موعد" + (etaDays?.let { "، حدود ${Analytics.formatNumber(it.toLong())} روز" } ?: ""),
            days = etaDays,
            target = target,
        )
    }

    /** [lastBackupAt] is epoch millis, 0 = never. */
    fun backup(lastBackupAt: Long, intervalDays: Int, nowMillis: Long, target: String): AttentionItem? {
        val interval = if (intervalDays <= 0) DEFAULT_BACKUP_INTERVAL_DAYS else intervalDays
        val elapsed = if (lastBackupAt <= 0L) null else ((nowMillis - lastBackupAt) / 86_400_000L).toInt()
        if (elapsed != null && elapsed < interval) return null
        return AttentionItem(
            id = "backup",
            kind = AttentionKind.BACKUP,
            level = if (elapsed == null || elapsed >= interval * 2) AttentionLevel.URGENT else AttentionLevel.SOON,
            title = "پشتیبان‌گیری",
            body = if (elapsed == null) "هنوز نسخهٔ پشتیبان ساخته نشده است"
            else "${Analytics.formatNumber(elapsed.toLong())} روز از آخرین پشتیبان گذشته است",
            target = target,
        )
    }

    /** Urgent first, then the nearest due date; undated items keep their relative order. */
    fun sort(items: List<AttentionItem>): List<AttentionItem> =
        items.sortedWith(compareBy<AttentionItem> { it.level.ordinal }.thenBy { it.days ?: Int.MAX_VALUE })
}
