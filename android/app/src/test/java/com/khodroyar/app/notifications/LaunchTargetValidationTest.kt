package com.khodroyar.app.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaunchTargetValidationTest {
    @Test fun onlyTheAppsOwnTargetsAreAccepted() {
        for (t in listOf("traffic", "services", "backup", "settings", "home", "agent")) assertEquals(t, Notifications.validTarget(t))
        assertNull(Notifications.validTarget(null))
        assertNull(Notifications.validTarget(""))
        assertNull(Notifications.validTarget("https://evil.example"))
        assertNull(Notifications.validTarget("maintenance:../../etc"))
        assertNull(Notifications.validTarget("settings".repeat(20)))
    }
}
