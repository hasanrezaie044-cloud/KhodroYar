package com.khodroyar.app.vision

import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.core.text.PersianInput

/** Suggested type for a report-only row (the user confirms/changes it in the insert dialog). */
object VisionTypeGuess {
    fun guess(text: String): ServiceType {
        val t = PersianInput.latin(text)
        return when {
            "مأموریت" in t || "ماموریت" in t -> ServiceType.MISSION
            "تعطیل" in t -> ServiceType.HOLIDAY
            "شب" in t || "سحر" in t -> ServiceType.NIGHT
            else -> ServiceType.REQUEST
        }
    }
}
