package com.khodroyar.app.core.records

import com.khodroyar.app.data.db.InsuranceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VehicleDocumentDatesTest {
    private fun record(type: String, expiry: String, id: String = type + expiry) =
        InsuranceEntity(id, type, expiry, 0.0, "", "", true, "0")

    @Test fun classifiesTheFreeTextTypes() {
        assertEquals(VehicleDocument.THIRD_PARTY, VehicleDocument.of("بیمه شخص ثالث"))
        assertEquals(VehicleDocument.THIRD_PARTY, VehicleDocument.of("بيمه ثالث")) // Arabic yeh
        assertEquals(VehicleDocument.BODY, VehicleDocument.of("بیمه بدنه"))
        assertEquals(VehicleDocument.INSPECTION, VehicleDocument.of("معاینهٔ فنی"))
        assertEquals(VehicleDocument.INSPECTION, VehicleDocument.of("معاینه فنی"))
        assertNull(VehicleDocument.of("گواهینامه"))
        assertNull(VehicleDocument.of("کارت خودرو"))
    }

    /** The reported bug: renewed in «بیمه و مدارک», the old Settings date kept alarming. */
    @Test fun renewalRecordedInInsuranceScreenWinsOverTheOldSettingsDate() {
        val records = listOf(record("بیمه شخص ثالث", "1406/08/20"))
        assertEquals("1406/08/20", VehicleDocumentDates.effective(VehicleDocument.THIRD_PARTY, "1405/08/20", records))
        assertEquals("1406/08/20", VehicleDocumentDates.forwardedSettingsDate(VehicleDocument.THIRD_PARTY, "1405/08/20", records))
    }

    @Test fun renewalAddedAsANewRecordNextToTheExpiredOneAlsoWins() {
        val records = listOf(record("بیمه شخص ثالث", "1405/08/20"), record("بیمه شخص ثالث", "1406/08/20"))
        assertEquals("1406/08/20", VehicleDocumentDates.effective(VehicleDocument.THIRD_PARTY, "", records))
    }

    @Test fun renewalInSettingsWinsOverAnOldRecord() {
        val records = listOf(record("بیمه شخص ثالث", "1405/08/20"))
        assertEquals("1406/08/20", VehicleDocumentDates.effective(VehicleDocument.THIRD_PARTY, "1406/08/20", records))
        assertNull("Settings is never moved backwards", VehicleDocumentDates.forwardedSettingsDate(VehicleDocument.THIRD_PARTY, "1406/08/20", records))
    }

    @Test fun documentsDoNotLeakIntoEachOther() {
        val records = listOf(record("بیمه بدنه", "1407/01/01"), record("گواهینامه", "1410/01/01"))
        assertEquals("1405/02/03", VehicleDocumentDates.effective(VehicleDocument.THIRD_PARTY, "1405/02/03", records))
        assertEquals("1405/02/03", VehicleDocumentDates.effective(VehicleDocument.INSPECTION, "1405/02/03", records))
        assertEquals("1407/01/01", VehicleDocumentDates.effective(VehicleDocument.BODY, "1405/02/03", records))
    }

    @Test fun comparesByDateNotByText() {
        // Unpadded and padded forms; text order would pick "1405/9/1" over "1405/10/01".
        assertEquals("1405/10/01", VehicleDocumentDates.latest(listOf("1405/9/1", "1405/10/01")))
    }

    @Test fun invalidOrMissingDatesAreNeverInvented() {
        assertEquals("", VehicleDocumentDates.effective(VehicleDocument.BODY, "", emptyList()))
        assertEquals("", VehicleDocumentDates.effective(VehicleDocument.BODY, "", listOf(record("بیمه بدنه", ""))))
        assertEquals("1405/01/01", VehicleDocumentDates.effective(VehicleDocument.BODY, "1405/01/01", listOf(record("بیمه بدنه", "1406/13/40"))))
        assertNull(VehicleDocumentDates.forwardedSettingsDate(VehicleDocument.BODY, "", listOf(record("بیمه بدنه", "bad"))))
        assertEquals("1406/02/02", VehicleDocumentDates.forwardedSettingsDate(VehicleDocument.BODY, "", listOf(record("بیمه بدنه", "1406/02/02"))))
    }
}
