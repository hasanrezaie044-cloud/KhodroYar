package com.khodroyar.app.workreport

import org.junit.Assert.*
import org.junit.Test

class FiveTapDetectorTest {
    private var now = 0L
    private val detector = FiveTapDetector { now }
    private fun tapsAt(vararg times: Long): List<Boolean> = times.map { now = it; detector.tap() }

    @Test fun fiveQuickTapsToggleExactlyOnceOnTheFifth() {
        assertEquals(listOf(false, false, false, false, true), tapsAt(1000, 1200, 1400, 1600, 1800))
    }

    @Test fun fourTapsOrASlowTapNeverToggle() {
        assertFalse(tapsAt(1000, 1200, 1400, 1600).any { it })
        now = 0; val slow = FiveTapDetector { now }
        val r = listOf(1000L, 1300, 1600, 2300, 2500).map { now = it; slow.tap() } // 700 ms gap restarts the count
        assertFalse(r.any { it })
    }

    @Test fun gapBoundaryIsInclusiveAtSixHundredMilliseconds() {
        assertTrue(tapsAt(10_000, 10_600, 11_200, 11_800, 12_400).last())
        now = 0; val d = FiveTapDetector { now }
        val r = listOf(20_000L, 20_601, 21_202, 21_803, 22_404).map { now = it; d.tap() }
        assertFalse(r.any { it })
    }

    @Test fun extraTapsOfTheSameBurstCannotImmediatelyUndoTheToggle() {
        val r = tapsAt(1000, 1100, 1200, 1300, 1400, 1500, 1600, 1700, 1800, 1900)
        assertEquals(1, r.count { it })
        // After the cooldown a fresh burst toggles again.
        assertTrue(tapsAt(4000, 4100, 4200, 4300, 4400).last())
    }

    @Test fun constantsMatchTheDocumentedGesture() {
        assertEquals(5, FiveTapDetector.TAPS)
        assertEquals(600L, FiveTapDetector.MAX_GAP_MS)
        assertEquals(2_500L, FiveTapDetector.MAX_SPAN_MS)
        assertEquals(1_500L, FiveTapDetector.COOLDOWN_MS)
    }
}
