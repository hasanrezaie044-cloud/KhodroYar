package com.khodroyar.app.ai.local

import org.junit.Assert.*
import org.junit.Test

class ResourceGuardTest {
    private val gb = 1024L * 1024 * 1024

    @Test fun galaxyS23FeClassPhoneGetsTheFullContextWhenMemoryIsFree() {
        val v = ResourceGuard.verdict(availBytes = 3 * gb, totalBytes = 8 * gb, lowMemory = false)
        assertTrue(v.ok); assertEquals(ResourceGuard.FULL_CTX, v.nCtx)
    }

    @Test fun tighterMemoryUsesTheSmallerContextInsteadOfRiskingOom() {
        val v = ResourceGuard.verdict(availBytes = 2 * gb, totalBytes = 8 * gb, lowMemory = false)
        assertTrue(v.ok); assertEquals(ResourceGuard.SMALL_CTX, v.nCtx)
    }

    @Test fun lowMemoryOrSmallPhonesRefuseWithAPersianReason() {
        val low = ResourceGuard.verdict(availBytes = 1 * gb, totalBytes = 8 * gb, lowMemory = false)
        assertFalse(low.ok); assertTrue(low.message.contains("حافظهٔ آزاد"))
        assertFalse(ResourceGuard.verdict(3 * gb, 8 * gb, lowMemory = true).ok)
        val small = ResourceGuard.verdict(availBytes = 3 * gb, totalBytes = 4 * gb, lowMemory = false)
        assertFalse(small.ok); assertTrue(small.message.contains("دستیار داخلی"))
    }

    @Test fun threadsStayOnBigCoresAndOutputBudgetIsBounded() {
        assertEquals(4, ResourceGuard.threads(8)); assertEquals(2, ResourceGuard.threads(4)); assertEquals(2, ResourceGuard.threads(1))
        assertTrue(ResourceGuard.maxTokens(true) < ResourceGuard.maxTokens(false))
        assertTrue(ResourceGuard.maxTokens(false) <= 512)
    }
}
