package com.khodroyar.app.core.analytics

import org.junit.Assert.*
import org.junit.Test

class AttentionRulesTest {
    @Test fun installmentsAppearInsideTheWindowAndBecomeUrgentInTheLastThreeDays() {
        assertNull(AttentionRules.installment("l", "وام", 4, 5_440_000, "1405/09/30", 11, "finance"))
        val soon = requireNotNull(AttentionRules.installment("l", "وام مسکن", 4, 5_440_000, "1405/09/20", 9, "finance"))
        assertEquals(AttentionLevel.SOON, soon.level)
        assertTrue(soon.body.contains("5,440,000"))
        assertEquals(AttentionLevel.URGENT, AttentionRules.installment("l", "", 4, 1, "1405/09/12", 3, "finance")!!.level)
        val overdue = requireNotNull(AttentionRules.installment("l", "", 4, 1, "1405/09/01", -2, "finance"))
        assertEquals(AttentionLevel.URGENT, overdue.level)
        assertTrue(overdue.body.contains("روز گذشته"))
        assertTrue(overdue.title.contains("وام"))
    }

    @Test fun documentsNeedAValidDateAndExpiredOnesAreUrgent() {
        assertNull(AttentionRules.document("body", "بیمه بدنه", "", null, "insurance"))
        assertNull(AttentionRules.document("body", "بیمه بدنه", "1406/01/01", 31, "insurance"))
        assertEquals(AttentionLevel.SOON, AttentionRules.document("body", "بیمه بدنه", "1405/10/01", 20, "insurance")!!.level)
        val expired = requireNotNull(AttentionRules.document("inspection", "معاینه فنی", "1405/08/01", -10, "insurance"))
        assertEquals(AttentionLevel.URGENT, expired.level)
        assertTrue(expired.body.startsWith("منقضی"))
    }

    @Test fun maintenanceOnlyWhenDueSoonOrOverdue() {
        fun due(remaining: Double?, overdue: Boolean, soon: Boolean) =
            Analytics.ServiceDue("تعویض روغن", 0.0, 10_000, 150_325.0, remaining, overdue, soon)
        assertNull(AttentionRules.maintenance("oil-change", "تعویض روغن", due(4_000.0, false, false), null, "maintenance"))
        assertNull(AttentionRules.maintenance("oil-change", "تعویض روغن", due(null, true, false), null, "maintenance"))
        val soon = requireNotNull(AttentionRules.maintenance("oil-change", "تعویض روغن", due(500.0, false, true), 6, "maintenance"))
        assertEquals(AttentionLevel.SOON, soon.level)
        assertTrue(soon.body.contains("500"))
        val over = requireNotNull(AttentionRules.maintenance("oil-change", "تعویض روغن", due(-325.0, true, false), null, "maintenance"))
        assertEquals(AttentionLevel.URGENT, over.level)
        assertTrue(over.body.contains("325") && !over.body.contains("-"))
    }

    @Test fun backupReminderFollowsTheInterval() {
        val day = 86_400_000L
        val now = 100 * day
        assertNull(AttentionRules.backup(now - 3 * day, 14, now, "backup"))
        assertEquals(AttentionLevel.SOON, AttentionRules.backup(now - 15 * day, 14, now, "backup")!!.level)
        assertEquals(AttentionLevel.URGENT, AttentionRules.backup(now - 30 * day, 14, now, "backup")!!.level)
        assertEquals(AttentionLevel.URGENT, AttentionRules.backup(0L, 0, now, "backup")!!.level)
    }

    @Test fun urgentItemsComeFirstThenNearestDate() {
        val a = AttentionItem("a", AttentionKind.DOCUMENT, AttentionLevel.SOON, "a", "", 5, "x")
        val b = AttentionItem("b", AttentionKind.INSTALLMENT, AttentionLevel.URGENT, "b", "", 2, "x")
        val c = AttentionItem("c", AttentionKind.BACKUP, AttentionLevel.URGENT, "c", "", null, "x")
        val d = AttentionItem("d", AttentionKind.DOCUMENT, AttentionLevel.SOON, "d", "", 1, "x")
        assertEquals(listOf("b", "c", "d", "a"), AttentionRules.sort(listOf(a, b, c, d)).map { it.id })
    }
}
