package com.khodroyar.app.core.records

/** Big round A4: when a fill-up's odometer reading may move the vehicle's «کیلومتر فعلی». */
object OdometerReading {
    /** Only a real, larger reading advances the odometer; 0/blank, NaN or a lower/equal value never changes it. */
    fun advances(current: Double, reading: Double): Boolean = reading.isFinite() && reading > 0.0 && reading > current
}
