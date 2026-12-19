package com.khodroyar.app.core.reports

import com.khodroyar.app.core.reports.ReportFixtures.range
import com.khodroyar.app.core.reports.ReportFixtures.service
import com.khodroyar.app.core.reports.ReportFixtures.services
import com.khodroyar.app.core.reports.ReportFixtures.tollRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6.8.0 (round 16): «ترکیبی» export — every service and mission in one day-by-day list. */
class ReportByDateExportTest {

    private fun text(c: ExportCell) = (c as? ExportCell.Text)?.value
    private fun num(c: ExportCell) = when (c) { is ExportCell.Money -> c.value; is ExportCell.Num -> c.value; else -> null }

    @Test fun oneDayHoldsAllItsTypesConsecutivelyInTheAgreedOrder() {
        val day = listOf(
            service("n1", "1405/09/02", "night", 3.0, 30.0, 900_000, start = "20:00"),
            service("f1", "1405/09/02", "fixed", 8.0, 80.0, 2_000_000, start = "07:00"),
            service("r1", "1405/09/02", "request", 2.0, 20.0, 600_000, start = "12:00"),
            service("m1", "1405/09/01", "mission", 5.0, 50.0, 1_500_000),
        )
        val r = ReportBuilder.services(day, range, null, tollRate)
        assertEquals(listOf("m1", "f1", "r1", "n1"), ReportExport.chronological(r).map { it.service.id })
        val table = ReportExport.byDateTables(r).single()
        // m1, «جمع» 1 Azar, f1, r1, n1, «جمع» 2 Azar.
        assertEquals(6, table.rows.size)
        assertTrue(text(table.rows[1][1])!!.startsWith("جمع"))
        assertEquals("", text(table.rows[3][1]))                       // date written once per day
        assertTrue(text(table.rows[2][1])!!.contains("آذر"))
        assertEquals(3_500_000.0, num(table.rows[5].last()))           // day subtotal
        assertEquals(5_000_000.0, num(table.footer!!.last()))          // range total
        assertEquals(table.header.size, table.rows.first().size)
        assertEquals(table.compact!!.header.size, table.compact!!.rows.first().size)
    }

    @Test fun byDateDocumentCoversEveryServiceInTheRangeOnce() {
        val r = ReportBuilder.services(services, range, null, tollRate)
        val doc = ReportExport.build(ReportKind.BY_DATE, r, null, null, true, "همه")
        val table = doc.tables.single()
        val ids = ReportExport.chronological(r).map { it.service.id }
        assertEquals(ReportFixtures.inRangeServices.map { it.id }.sorted(), ids.sorted())
        val days = r.groups.flatMap { g -> g.lines }.map { it.service.date }.distinct().size
        assertEquals(ids.size + days, table.rows.size)
        assertEquals(r.total.income.toDouble(), num(table.footer!!.last()))
        assertEquals("by-date", ReportKind.BY_DATE.fileStem)
    }
}
