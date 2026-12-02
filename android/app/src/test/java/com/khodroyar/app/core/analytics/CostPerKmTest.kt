package com.khodroyar.app.core.analytics

import org.junit.Assert.*
import org.junit.Test

class CostPerKmTest {
    @Test fun dividesVehicleCostsByServiceKilometres() {
        assertEquals(2_500.0, CostPerKm.of(1_500_000.0, 1_000_000.0, 1_000.0)!!, 0.001)
        assertEquals(1_500.0, CostPerKm.of(1_500_000.0, Double.NaN, 1_000.0)!!, 0.001)
    }
    @Test fun noKilometresOrNoCostMeansNoKpi() {
        assertNull(CostPerKm.of(1_000.0, 0.0, 0.0))
        assertNull(CostPerKm.of(0.0, 0.0, 500.0))
        assertNull(CostPerKm.of(1_000.0, 0.0, Double.POSITIVE_INFINITY))
    }
}
