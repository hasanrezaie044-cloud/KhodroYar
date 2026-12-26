package com.khodroyar.app.data.repo

import com.khodroyar.app.core.records.VehicleDocument
import com.khodroyar.app.core.records.VehicleDocumentDates
import com.khodroyar.app.data.db.InsuranceEntity
import com.khodroyar.app.data.prefs.AppSettings

/** Settings date of one of the three reminder documents. */
fun AppSettings.documentDate(document: VehicleDocument): String = when (document) {
    VehicleDocument.BODY -> bodyInsuranceDate
    VehicleDocument.THIRD_PARTY -> vehicleInsuranceDate
    VehicleDocument.INSPECTION -> inspectionDate
}

private fun AppSettings.withDocumentDate(document: VehicleDocument, date: String): AppSettings = when (document) {
    VehicleDocument.BODY -> copy(bodyInsuranceDate = date)
    VehicleDocument.THIRD_PARTY -> copy(vehicleInsuranceDate = date)
    VehicleDocument.INSPECTION -> copy(inspectionDate = date)
}

/** Effective expiry of every reminder document: Settings date and «بیمه و مدارک» records, latest wins. */
fun AppSettings.effectiveDocumentDates(records: List<InsuranceEntity>): Map<VehicleDocument, String> =
    VehicleDocument.entries.associateWith { VehicleDocumentDates.effective(it, documentDate(it), records) }

suspend fun AppRepository.effectiveDocumentDates(): Map<VehicleDocument, String> =
    settingsNow.effectiveDocumentDates(insurance.allOnce())

/**
 * After a renewal in «بیمه و مدارک», moves the matching Settings date forward so Settings shows
 * the same date as the reminder. Never moves a date backwards and never invents one.
 */
suspend fun AppRepository.syncDocumentDatesFromRecords() {
    val records = insurance.allOnce()
    val before = settingsNow
    if (VehicleDocument.entries.none { VehicleDocumentDates.forwardedSettingsDate(it, before.documentDate(it), records) != null }) return
    updateSettings { s ->
        VehicleDocument.entries.fold(s) { acc, doc ->
            VehicleDocumentDates.forwardedSettingsDate(doc, acc.documentDate(doc), records)?.let { acc.withDocumentDate(doc, it) } ?: acc
        }
    }
}
