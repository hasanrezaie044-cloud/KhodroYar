package com.khodroyar.app.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6.8.0 (round 16): the shell back stack — «back» returns to the exact previous screen and its state. */
class NavBackStackTest {
    /** Simulates the shell: compute the key for a route, then report the composition. */
    private fun NavBackStack<String>.show(route: String): String {
        val key = stateKeyFor(route)
        onShown(route, route, key)
        return key
    }

    @Test fun forwardVisitsStackAndBackRestoresTheSameStateKey() {
        val nav = NavBackStack<String>()
        val home = nav.show("tab:HOME")
        nav.show("search")
        nav.show("edit:s1")
        assertEquals(listOf("tab:HOME", "search"), nav.routes())
        assertEquals("search", nav.pop())
        val searchAgain = nav.show("search")
        assertEquals("search#1", searchAgain)          // same saved state (typed query, scroll) comes back
        assertEquals("tab:HOME", nav.pop())
        assertEquals(home, nav.show("tab:HOME"))
        assertNull(nav.pop())
    }

    @Test fun aFreshForwardVisitNeverReusesAnOldDraft() {
        val nav = NavBackStack<String>()
        nav.show("tab:HOME")
        val first = nav.show("edit:s1")
        nav.pop(); nav.show("tab:HOME")
        val second = nav.show("edit:s1")
        assertNotEquals(first, second)
        assertTrue(nav.drainDropped().contains(first))
    }

    @Test fun arrivingOnAStackedRouteTruncatesInsteadOfGrowing() {
        val nav = NavBackStack<String>()
        nav.show("tab:HOME"); nav.show("search"); nav.show("person:p1"); nav.show("edit:s1")
        // The form closed itself by setting the overlay back to search (not via pop).
        assertEquals("search#1", nav.show("search"))
        assertEquals(listOf("tab:HOME"), nav.routes())
    }

    @Test fun bottomTabResetForgetsTheStack() {
        val nav = NavBackStack<String>()
        nav.show("tab:HOME"); nav.show("tool:FUEL"); nav.show("edit:s1")
        nav.reset(routeChanges = true)
        nav.show("tab:REPORTS")
        assertEquals(0, nav.size)
        assertNull(nav.pop())
        assertTrue(nav.drainDropped().isNotEmpty())
    }

    @Test fun depthIsBoundedAndOverflowIsReportedForCleanup() {
        val nav = NavBackStack<String>(maxDepth = 3)
        (1..6).forEach { nav.show("r$it") }
        assertEquals(3, nav.size)
        assertEquals(listOf("r3", "r4", "r5"), nav.routes())
        assertTrue(nav.drainDropped().containsAll(listOf("r1#1", "r2#1")))
        assertTrue(nav.drainDropped().isEmpty())     // each key is reported once
    }

    @Test fun recomposingTheSameRouteChangesNothing() {
        val nav = NavBackStack<String>()
        nav.show("tab:HOME"); nav.show("tab:HOME"); nav.show("tab:HOME")
        assertEquals(0, nav.size)
        assertEquals("tab:HOME#1", nav.stateKeyFor("tab:HOME"))
    }
}
