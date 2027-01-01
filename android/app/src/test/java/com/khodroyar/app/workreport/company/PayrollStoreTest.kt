package com.khodroyar.app.workreport.company

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** 8.0.0: the payroll lines of each month persist, survive a restart, round-trip through the backup JSON. */
class PayrollStoreTest {
    private fun dir() = Files.createTempDirectory("payroll").toFile()

    @Test fun savesPerMonthAndReloadsInAFreshInstance() {
        val d = dir()
        val store = PayrollStore.forApp(d)
        val mordad = PayrollSheet("1405/05")
            .with(PayrollField.SALARY, PayrollEntry(999_318_596, PayrollSource.MANUAL))
            .with(PayrollField.INSURANCE, PayrollEntry(27_699_434, PayrollSource.MANUAL))
            .with(PayrollField.LOAN_FUND, PayrollEntry(3_000_000, PayrollSource.FINANCE, "قسط وام صندوق"))
        store.save(mordad)
        store.save(PayrollSheet("1405/06").with(PayrollField.BONUS, PayrollEntry(5_000_000)))
        val again = PayrollStore.forApp(d)
        val back = again.load("1405/05")
        assertEquals(mordad, back)
        assertEquals(999_318_596L, back.gross)
        assertEquals(30_699_434L, back.deductions)
        assertEquals(968_619_162L, back.net)
        assertEquals(PayrollSource.FINANCE, back.entries[PayrollField.LOAN_FUND]!!.source)
        assertEquals(setOf("1405/05", "1405/06"), again.all().keys)
        assertTrue(again.load("1405/07").isEmpty)
    }

    @Test fun clearingAMonthRemovesIt() {
        val store = PayrollStore.forApp(dir())
        store.save(PayrollSheet("1405/05").with(PayrollField.SALARY, PayrollEntry(1)))
        store.save(PayrollSheet("1405/05"))
        assertTrue(store.all().isEmpty())
    }

    @Test fun backupJsonRoundTripIgnoresComputedAndBadKeys() {
        val sheets = listOf(PayrollSheet("1405/05").with(PayrollField.SALARY, PayrollEntry(10)).with(PayrollField.FINE, PayrollEntry(2)))
        val json = JSONObject(PayrollStore.toJson(sheets).toString())
        json.getJSONObject("months").getJSONObject("1405/05").put("net", JSONObject().put("amount", 999))
        json.getJSONObject("months").put("../x", JSONObject())
        val back = PayrollStore.fromJson(json)
        assertEquals(setOf("1405/05"), back.keys)
        assertNull(back.getValue("1405/05").entries[PayrollField.NET])
        assertEquals(8L, back.getValue("1405/05").net)
    }
}
