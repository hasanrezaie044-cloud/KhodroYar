package com.khodroyar.app.workreport.company

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** 8.0.0: company-format «صورت حساب کارکرد» — mapping, month range, totals, payroll sums, pages and the XLSX. */
class CompanyFormTest {
    private val profile = CompanyProfile("شرکت آتیه تعاون سپاهان", "حسن", "رضائي خولنجاني", "245", "153ط41", "سورن")

    private fun svc(id: String, date: String, km: Double = 160.0, hours: Double = 10.0, type: String = "available",
                    toll: Int = 0, food: Double = 0.0, missionToll: Double = 0.0, req: String = "", start: String = "",
                    description: String = "", origin: String = "اصفهان", dest: String = "فولاد و بالمکس") =
        CompanyService(id, date, type, km, hours, start, origin, dest, req, toll, food, missionToll, 0, "t$id", description)

    private val rates: (Int) -> Double? = { y -> if (y == 1405) 75_000.0 else null }

    @Test fun shahrivarIsThirtyOneDaysAndOnlyItsServicesArePrinted() {
        val all = listOf(
            svc("a", "1405/05/31"), svc("b", "1405/06/01"), svc("c", "1405/06/31"), svc("d", "1405/07/01"),
        )
        val doc = CompanyFormBuilder.fromServices(all, 1405, 6, profile, rates, "1405/10/11")
        assertEquals("1405/06/01", doc.from)
        assertEquals("1405/06/31", doc.to)
        assertEquals(listOf("b", "c"), doc.rows.map { it.serviceId })
        assertEquals("شهریور ماه 1405", doc.monthTitle)
    }

    @Test fun esfandFollowsTheLeapYear() {
        // 1403 is a leap year (Esfand has 30 days); 1404 is not (29).
        assertEquals("1403/12/30", CompanyFormBuilder.monthOf(1403, 12).second)
        assertEquals("1404/12/29", CompanyFormBuilder.monthOf(1404, 12).second)
        assertEquals("1405/07/30", CompanyFormBuilder.monthOf(1405, 7).second)
    }

    @Test fun rowsAreInDateThenTimeOrderAndNumberedFromOne() {
        val doc = CompanyFormBuilder.fromServices(listOf(
            svc("x", "1405/05/11", start = "14:00"), svc("y", "1405/05/02"), svc("z", "1405/05/11", start = "07:30"),
        ), 1405, 5, profile, rates, "1405/06/17")
        assertEquals(listOf("y", "z", "x"), doc.rows.map { it.serviceId })
        assertEquals(listOf(1, 2, 3), doc.rows.map { it.ordinal })
    }

    @Test fun columnsComeFromTheRegisteredFieldsOnly() {
        val doc = CompanyFormBuilder.fromServices(listOf(
            svc("a", "1405/08/02", km = 160.0, hours = 9.0, toll = 2, food = 350_000.0, missionToll = 120_000.0, req = "1796",
                description = "سرویس فولاد · هتل: 1,500,000 · ثبت از گزارش‌خوان آفلاین (ردیف 1)"),
        ), 1405, 8, profile, rates, "1405/09/01")
        val r = doc.rows.single()
        assertEquals(160.0, r.km!!, 0.0)
        assertEquals(9.0, r.hours!!, 0.0)
        assertEquals(150_000L, r.highway)           // 2 × 75,000 (toll rate of 1405)
        assertEquals(1_500_000L, r.hotel)           // from the reader's «هتل: …» note
        assertEquals(350_000L, r.food)
        assertEquals(120_000L, r.toll)
        assertEquals("", r.serial)                  // no app field → empty, never invented
        assertEquals("1796", r.request)
        assertEquals("اصفهان", r.text(CompanyColumn.ORIGIN))
    }

    @Test fun aTollWithoutARateStaysEmptyAndIsCounted() {
        val doc = CompanyFormBuilder.fromServices(listOf(svc("a", "1406/01/05", toll = 1)), 1406, 1, profile, rates, "1406/02/01")
        assertNull(doc.rows.single().highway)
        assertEquals("", doc.rows.single().text(CompanyColumn.HIGHWAY))
        assertEquals(1, doc.unpricedTolls)
    }

    @Test fun leaveAndFixedSalaryAreNotTrips() {
        val doc = CompanyFormBuilder.fromServices(listOf(
            svc("a", "1405/05/02"), svc("b", "1405/05/03", type = "leave"), svc("c", "1405/05/04", type = "fixed-salary"),
        ), 1405, 5, profile, rates, "1405/06/17")
        assertEquals(1, doc.rows.size)
        assertEquals(2, doc.excluded)
    }

    @Test fun totalsMatchTheMordadSheet() {
        // Mordad 1405 as printed: 33 rows, 4900 km and 140 hours in «جمـع».
        val services = (1..19).map { svc("k$it", "1405/05/%02d".format(it), km = 160.0, hours = 0.0) } +
            (1..10).map { svc("h$it", "1405/05/%02d".format(it + 19), km = 160.0, hours = 14.0) } +
            (1..4).map { svc("s$it", "1405/05/%02d".format(it + 27), km = 65.0, hours = 0.0) }
        val doc = CompanyFormBuilder.fromServices(services, 1405, 5, profile, rates, "1405/06/17")
        assertEquals(33, doc.rows.size)
        assertEquals(4900.0, doc.total(CompanyColumn.KM), 0.0)
        assertEquals(140.0, doc.total(CompanyColumn.HOURS), 0.0)
        assertEquals(0.0, doc.total(CompanyColumn.FOOD), 0.0)
    }

    @Test fun payrollSumsReproduceTheCompanyArithmetic() {
        var sheet = PayrollSheet("1405/05")
        sheet = sheet.with(PayrollField.SALARY, PayrollEntry(999_318_596))
        sheet = sheet.with(PayrollField.BONUS, PayrollEntry(0))
        sheet = sheet.with(PayrollField.HIGHWAY, PayrollEntry(15_000_000, PayrollSource.TABLE))
        sheet = sheet.with(PayrollField.HEALTH, PayrollEntry(1_790_000))
        sheet = sheet.with(PayrollField.INSURANCE, PayrollEntry(25_909_434))
        assertEquals(999_318_596L, sheet.gross)          // «ع بزرگراه» is printed beside, not added
        assertEquals(27_699_434L, sheet.deductions)
        assertEquals(971_619_162L, sheet.net)
        assertEquals("971٬619٬162", CompanyText.grouped(sheet.net!!))
        assertNull(PayrollSheet("1405/05").net)           // nothing entered → nothing printed
    }

    @Test fun financeSuggestionsUseOnlyExistingRecords() {
        val s = PayrollFinance.suggest(
            month = "1405/05", serviceIncome = 48_000_000, serviceCount = 33,
            incomes = listOf(PayrollFinance.Income("1405/05/20", "bonus", "", 2_000_000.0), PayrollFinance.Income("1405/06/01", "bonus", "", 9.0),
                PayrollFinance.Income("1405/05/21", "gift", "", 5.0)),
            installments = listOf(
                PayrollFinance.Installment("وام صندوق شرکت", "1405/05/10", 3_000_000),
                PayrollFinance.Installment("وام ملی ازدواج", "1405/05/15", 1_000_000),
                PayrollFinance.Installment("تعاونی مصرف", "1405/05/15", 500_000),
                PayrollFinance.Installment("وام بانک", "1405/05/25", 700_000),
                PayrollFinance.Installment("وام صندوق شرکت", "1405/06/10", 3_000_000),
            ),
            highwayFromTable = 150_000,
        ).associateBy { it.field }
        assertEquals(48_000_000L, s[PayrollField.SALARY]!!.amount)
        assertEquals(2_000_000L, s[PayrollField.BONUS]!!.amount)
        assertEquals(3_000_000L, s[PayrollField.LOAN_FUND]!!.amount)
        assertEquals(1_000_000L, s[PayrollField.LOAN_NATIONAL]!!.amount)
        assertEquals(500_000L, s[PayrollField.COOP]!!.amount)
        assertEquals(700_000L, s[PayrollField.OTHER]!!.amount)
        assertEquals(PayrollSource.TABLE, s[PayrollField.HIGHWAY]!!.source)
        assertFalse(PayrollField.INSURANCE in s)          // no record for it → manual only
    }

    @Test fun pagesKeepRoomForTotalsAndPayroll() {
        assertEquals(1, CompanyFormLayout.pages(0).size)
        assertEquals(1, CompanyFormLayout.pages(CompanyFormLayout.LAST_ROWS).size)
        val two = CompanyFormLayout.pages(CompanyFormLayout.LAST_ROWS + 1)
        assertEquals(2, two.size)
        assertTrue(two.last().count() in 1..CompanyFormLayout.LAST_ROWS)
        val many = CompanyFormLayout.pages(100)
        assertEquals(100, many.sumOf { it.count() })
        assertTrue(many.dropLast(1).all { it.count() <= CompanyFormLayout.FULL_ROWS })
        assertTrue(many.last().count() <= CompanyFormLayout.LAST_ROWS)
        assertTrue("a sheet like Mordad (33 rows) is one page", CompanyFormLayout.pages(33).size == 1)
    }

    /** Records every drawing call so the page content can be checked without a device. */
    private class Recorder : FormPainter {
        val texts = mutableListOf<String>()
        var lines = 0
        override fun measure(text: String, size: Float, bold: Boolean) = text.length * size * 0.5f
        override fun text(text: String, x: Float, baseline: Float, size: Float, bold: Boolean, align: FormPainter.Align) {
            assertTrue("inside the page: $text", x in 0f..CompanyFormLayout.PAGE_W && baseline in 0f..CompanyFormLayout.PAGE_H)
            texts += text
        }
        override fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float) { lines++ }
    }

    @Test fun thePageCarriesHeaderTitlesRowsTotalsAndPayrollInPersianDigits() {
        val doc = CompanyFormBuilder.fromServices(listOf(svc("a", "1405/05/02", km = 140.0, hours = 0.0, req = "684")), 1405, 5, profile, rates, "1405/06/17",
            PayrollSheet("1405/05").with(PayrollField.SALARY, PayrollEntry(999_318_596)))
        val layout = CompanyFormLayout(doc)
        val rec = Recorder()
        layout.draw(0, rec)
        val all = rec.texts.joinToString("|")
        listOf("شرکت آتیه تعاون سپاهان", "تاریخ گزارش:", "۱۴۰۵/۰۶/۱۷", "کد راننده:", "۲۴۵", "شماره خودرو:", "۱۵۳ط۴۱",
            "صورت حساب: حسن", "رضائي خولنجاني", "مرداد", "ماه ۱۴۰۵", "صفحه: ۱", "ردیف", "مبداء", "مقصد", "کیلومتر", "دراختیار", "برزگراه",
            "هتل", "غذا", "سری", "درخواست", "۱۴۰۵/۰۵/۰۲", "اصفهان", "فولاد و بالمکس", "۱۴۰", "۶۸۴", "جمـــع", "حقوق:", "۹۹۹٬۳۱۸٬۵۹۶",
            "جمع نا خالص:", "جمع کسور:", "خالص دریافتی:", "کسربیمه:").forEach { assertTrue("missing «$it» in $all", all.contains(it)) }
        assertFalse("no Latin digits are printed", rec.texts.any { t -> t.any { it in '0'..'9' } })
        assertTrue(rec.lines > 20)
    }

    @Test fun xlsxHasTheSameColumnsRowsTotalsAndPrintSetup() {
        val doc = CompanyFormBuilder.fromServices(listOf(
            svc("a", "1405/05/02", km = 140.0, hours = 0.0, req = "684"), svc("b", "1405/05/05", km = 80.0, hours = 10.0, toll = 2),
        ), 1405, 5, profile, rates, "1405/06/17", PayrollSheet("1405/05").with(PayrollField.SALARY, PayrollEntry(999_318_596)))
        val parts = unzip(CompanyFormXlsx.bytes(doc))
        val sheet = parts.getValue("xl/worksheets/sheet1.xml")
        val wb = parts.getValue("xl/workbook.xml")
        assertTrue(sheet.contains("rightToLeft=\"1\""))
        assertTrue(sheet.contains("paperSize=\"9\" orientation=\"portrait\" fitToWidth=\"1\""))
        assertTrue(wb.contains("_xlnm.Print_Titles"))
        CompanyColumn.entries.forEach { c -> c.lines.forEach { assertTrue("title $it", sheet.contains(it)) } }
        listOf("شرکت آتیه تعاون سپاهان", "کد راننده: ۲۴۵", "شماره خودرو: ۱۵۳ط۴۱", "۱۴۰۵/۰۵/۰۲", "۱۴۰۵/۰۵/۰۵", "جمـــع", "در   مرداد   ماه ۱۴۰۵")
            .forEach { assertTrue("missing $it", sheet.contains(it)) }
        // Numbers stay numeric; the total row sums with formulas whose cached values are the real sums.
        assertTrue(sheet.contains("<c r=\"E5\" s=\"") && sheet.contains("<v>140</v>"))
        assertTrue(sheet.contains("<f>SUM(E5:E6)</f><v>220</v>"))
        assertTrue(sheet.contains("<f>SUM(F5:F6)</f><v>10</v>"))
        assertTrue(sheet.contains("<f>SUM(G5:G6)</f><v>150000</v>"))
        assertTrue(sheet.contains("<mergeCell ref=\"A7:D7\"/>"))
        assertTrue(sheet.contains("<v>999318596</v>"))
        val styles = parts.getValue("xl/styles.xml")
        assertTrue(styles.contains("style=\"medium\"") && styles.contains("style=\"thin\""))
        assertTrue(styles.contains("حقوق: "))
        assertTrue(parts.getValue("xl/worksheets/sheet2.xml").contains("تعداد عوارضی × نرخ عوارضی"))
    }

    @Test fun scanRowsAreMatchedToTheCompanyColumnsByTitle() {
        val headers = listOf("ردیف", "تاریخ", "مبداء", "مقصد", "کیلومتر", "ساعات در اختیار", "عوارض بزرگراه", "هتل", "غذا", "عوارض", "سری")
        val doc = CompanyFormBuilder.fromScan(headers, listOf(listOf("1", "۱۴۰۵/۰۸/۰۲", "اصفهان", "فولاد و بالمکس", "160", "9", "15000000", "0", "0", "0", "1796")),
            profile, "1405/10/11", "اسکن")
        val r = doc.rows.single()
        assertEquals("1405/08/02", r.date)
        assertEquals(15_000_000L, r.highway)
        assertEquals("1796", r.serial)
        assertEquals(8, doc.month)
        assertEquals(CompanyColumn.HOURS, CompanyFormBuilder.column("ساعات\nدراختیار"))
        assertNull(CompanyFormBuilder.column("وضعیت"))
    }

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val out = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) { val e = z.nextEntry ?: break; out[e.name] = z.readBytes().toString(Charsets.UTF_8) }
        }
        return out
    }
}
