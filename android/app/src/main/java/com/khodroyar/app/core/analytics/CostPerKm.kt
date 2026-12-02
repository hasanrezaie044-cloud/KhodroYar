package com.khodroyar.app.core.analytics

/**
 * 6.0.0 home KPI: vehicle running cost per driven kilometre for a period
 * (fuel + maintenance) ÷ service kilometres. Personal purchases are not vehicle costs.
 */
object CostPerKm {
    fun of(fuelCost: Double, maintenanceCost: Double, km: Double): Double? {
        if (!km.isFinite() || km <= 0.0) return null
        val cost = fuelCost.takeIf { it.isFinite() && it > 0 }.orZero() + maintenanceCost.takeIf { it.isFinite() && it > 0 }.orZero()
        if (cost <= 0.0) return null
        return cost / km
    }
    private fun Double?.orZero() = this ?: 0.0
}
