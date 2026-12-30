package com.khodroyar.app.ui.screens

import com.khodroyar.app.core.records.OdometerReading
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.notifications.NotificationMutes
import com.khodroyar.app.notifications.Notifications
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure rules behind the big round's PART A items (A4 odometer, A5 personnel month, A7 mute). */
class BigRoundPartATest {
    private fun service(id: String, date: String, km: Double = 10.0, type: String = "night") =
        ServiceEntity(id, date, type, "soren", km, 1.0, 1.0, "08:00", "09:00", "", "", "", "", 0, 0.0, 0.0, 0.0, 100_000L, "t")

    // ---------------------------------------------------------------- A5
    @Test fun personnelCardListsOnlyTheSelectedMonthNotTheLatestServices() {
        // DAO order: newest first.
        val services = listOf(
            service("bahman-2", "1404/11/03"), service("bahman-1", "1404/11/01"),
            service("dey-3", "1404/10/28"), service("dey-2", "1404/10/09"), service("dey-1", "1404/10/02"),
            service("azar-1", "1404/09/30"),
            service("dey-last-year", "1403/10/15"),
        )
        assertEquals(listOf("dey-3", "dey-2", "dey-1"), PersonnelStats.inMonth(services, 1404, 10).map { it.id })
        assertEquals(listOf("azar-1"), PersonnelStats.inMonth(services, 1404, 9).map { it.id })
        assertEquals(listOf("dey-last-year"), PersonnelStats.inMonth(services, 1403, 10).map { it.id })
        assertTrue(PersonnelStats.inMonth(services, 1404, 12).isEmpty())
        // Same month rule as the booklet counts: the list and the «دی» button can never disagree.
        for (month in 1..12) {
            assertEquals(PersonnelStats.month(services, 1404, month).count, PersonnelStats.inMonth(services, 1404, month).size)
        }
        // More than five services in a month are all shown (the old card stopped at the latest five).
        val many = (1..9).map { service("d$it", "1404/10/${it.toString().padStart(2, '0')}") }
        assertEquals(9, PersonnelStats.inMonth(many, 1404, 10).size)
    }

    // ---------------------------------------------------------------- A4
    @Test fun aFillUpOdometerReadingOnlyMovesTheOdometerForward() {
        assertTrue(OdometerReading.advances(current = 120_000.0, reading = 120_350.0))
        assertTrue(OdometerReading.advances(current = 0.0, reading = 5.0))
        assertFalse("equal reading: nothing to change", OdometerReading.advances(120_000.0, 120_000.0))
        assertFalse("a lower reading never lowers the odometer", OdometerReading.advances(120_000.0, 119_000.0))
        assertFalse("no reading", OdometerReading.advances(120_000.0, 0.0))
        assertFalse(OdometerReading.advances(120_000.0, Double.NaN))
        assertFalse(OdometerReading.advances(120_000.0, Double.POSITIVE_INFINITY))
    }

    // ---------------------------------------------------------------- A7
    @Test fun muteSilencesOnlyWhatItCovers() {
        val none = NotificationMutes.State()
        val all = NotificationMutes.State(muteAll = true)
        val oil = NotificationMutes.State(muted = setOf("maintenance-oil-change"))
        val oilKeys = NotificationMutes.keysFor(Notifications.ID_OIL, listOf("oil-change"))
        val twoParts = NotificationMutes.keysFor(Notifications.ID_OIL, listOf("oil-change", "timing-belt"))

        assertFalse(NotificationMutes.shouldSilence(none, oilKeys))
        assertTrue("global switch silences everything", NotificationMutes.shouldSilence(all, emptyList()))
        assertTrue(NotificationMutes.shouldSilence(all, oilKeys))
        assertTrue("the muted item alone is silent", NotificationMutes.shouldSilence(oil, oilKeys))
        assertFalse("a post that also covers an un-muted item still rings", NotificationMutes.shouldSilence(oil, twoParts))
        assertFalse("posts without item keys follow only the global switch", NotificationMutes.shouldSilence(oil, emptyList()))
        assertFalse("muting one item never silences another", NotificationMutes.shouldSilence(oil,
            NotificationMutes.keysFor(Notifications.ID_BODY_INSURANCE)))
    }

    @Test fun systemNotificationsMapToTheSameIdsAsTheCentreItems() {
        // Same ids as AttentionRules (maintenance-<wire>, document-<key>, backup, installment-<loan>-<n>).
        assertEquals(listOf("maintenance-oil-change", "maintenance-brake-pad"),
            NotificationMutes.keysFor(Notifications.ID_OIL, listOf("oil-change", "brake-pad", "oil-change")))
        assertEquals(listOf("document-body"), NotificationMutes.keysFor(Notifications.ID_BODY_INSURANCE))
        assertEquals(listOf("document-third-party"), NotificationMutes.keysFor(Notifications.ID_VEHICLE_INSURANCE))
        assertEquals(listOf("document-inspection"), NotificationMutes.keysFor(Notifications.ID_INSPECTION))
        assertEquals(listOf("backup"), NotificationMutes.keysFor(Notifications.ID_BACKUP))
        assertTrue(NotificationMutes.keysFor(Notifications.ID_DAILY).isEmpty())
        val state = NotificationMutes.State(muted = setOf("document-body"))
        assertTrue(state.isMuted("document-body")); assertFalse(state.isMuted("document-inspection"))
        assertEquals(3_000L, MUTE_HOLD_MS)
    }
}
