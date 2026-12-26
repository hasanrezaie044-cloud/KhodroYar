package com.khodroyar.app.core.records

import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.db.InsuranceEntity

/**
 * The three vehicle documents that have a push reminder (Settings › تاریخ‌های انقضا).
 *
 * Until 6.9.2 the reminder and the home attention card read ONLY the Settings date, while
 * «بیمه و مدارک» stores its own records. Renewing a policy there (or adding the new policy as
 * a new record) never reached the reminder, which kept reporting the old date as expired.
 *
 * Now both places are one source of truth for these three documents: the effective expiry is
 * the LATEST valid date among the Settings date and every record of the same kind. A renewal
 * always moves the date forward, so "latest wins" can never hide a real expiry that the user
 * entered later; an old expired record next to a renewed one no longer raises an alarm.
 */
enum class VehicleDocument(val key: String, val label: String) {
    BODY("body", "بیمه بدنه"),
    THIRD_PARTY("third-party", "بیمه شخص ثالث"),
    INSPECTION("inspection", "معاینه فنی");

    companion object {
        /** Classifies the free-text record type; anything else (licence, card…) is not one of the three. */
        fun of(type: String): VehicleDocument? {
            val t = type.replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", "").replace(" ", "")
            return when {
                "ثالث" in t -> THIRD_PARTY
                "بدنه" in t -> BODY
                "معاینه" in t -> INSPECTION
                else -> null
            }
        }
    }
}

object VehicleDocumentDates {
    /** A date the reminder can use: yyyy/mm/dd with a real month and day. */
    fun valid(date: String): Jalali.Ymd? =
        Jalali.parse(date)?.takeIf { it.year in 1300..1600 && it.month in 1..12 && it.day in 1..31 }

    /** The latest valid date of [dates] in canonical form, or "" when none is valid. */
    fun latest(dates: Iterable<String>): String =
        dates.mapNotNull { valid(it) }
            .maxWithOrNull(compareBy<Jalali.Ymd>({ it.year }, { it.month }, { it.day }))
            ?.toString().orEmpty()

    /** Effective expiry of [document]: Settings date and matching records, latest wins. */
    fun effective(document: VehicleDocument, settingsDate: String, records: List<InsuranceEntity>): String {
        val fromRecords = records.filter { VehicleDocument.of(it.type) == document }.map { it.expiryDate }
        val best = latest(fromRecords + settingsDate)
        // Keep the user's own text when nothing is valid, so a malformed date is still visible as-is.
        return best.ifBlank { settingsDate }
    }

    /**
     * The Settings date to store after a record changed: moves forward only, never backwards,
     * and never invents a date. Returns null when Settings already holds the effective date.
     */
    fun forwardedSettingsDate(document: VehicleDocument, settingsDate: String, records: List<InsuranceEntity>): String? {
        val effective = effective(document, settingsDate, records)
        val current = valid(settingsDate)
        val next = valid(effective) ?: return null
        if (current != null && compareValuesBy(current, next, { it.year }, { it.month }, { it.day }) >= 0) return null
        return effective
    }
}
