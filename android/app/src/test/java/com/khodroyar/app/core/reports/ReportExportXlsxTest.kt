package com.khodroyar.app.core.reports

import com.khodroyar.app.core.reports.ReportFixtures.fuels
import com.khodroyar.app.core.reports.ReportFixtures.incomes
import com.khodroyar.app.core.reports.ReportFixtures.installments
import com.khodroyar.app.core.reports.ReportFixtures.loans
import com.khodroyar.app.core.reports.ReportFixtures.maintenance
import com.khodroyar.app.core.reports.ReportFixtures.purchases
import com.khodroyar.app.core.reports.ReportFixtures.range
import com.khodroyar.app.core.reports.ReportFixtures.services
import com.khodroyar.app.core.reports.ReportFixtures.tollRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/**
 * Writes the real XLSX bytes, reads them back and compares the totals rows with sums taken
 * directly from the fixture records (the "database").
 */
class ReportExportXlsxTest {

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val out = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                out[e.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        return out
    }

    /** Sheet name → list of rows, each row a list of raw cell strings (numbers or inline text). */
    private fun sheets(parts: Map<String, String>): Map<String, List<List<String>>> {
        val names = Regex("""<sheet name="([^"]+)"""").findAll(parts.getValue("xl/workbook.xml")).map { it.groupValues[1] }.toList()
        return names.mapIndexed { i, name ->
            val xml = parts.getValue("xl/worksheets/sheet${i + 1}.xml")
            val rows = Regex("""<row r="\d+">(.*?)</row>""").findAll(xml).map { row ->
                Regex("""<c r="[A-Z]+\d+"[^>]*?(?:/>|>(.*?)</c>)""").findAll(row.groupValues[1]).map { c ->
                    val body = c.groupValues[1]
                    Regex("""<v>(.*?)</v>""").find(body)?.groupValues?.get(1)
                        ?: Regex("""<t xml:space="preserve">(.*?)</t>""").find(body)?.groupValues?.get(1) ?: ""
                }.toList()
            }.toList()
            name to rows
        }.toMap()
    }

    private fun export(kind: ReportKind, details: Boolean = true): Map<String, List<List<String>>> {
        val s = ReportBuilder.services(services, range, null, tollRate)
        val i = ReportBuilder.income(services, incomes, range, null, tollRate)
        val e = ReportBuilder.expenses(purchases, fuels, maintenance, loans, installments, services, range, null, tollRate)
        val doc = ReportExport.build(kind, s, i, e, details, "نوع: همه")
        val bytes = ByteArrayOutputStream().also { ReportExport.workbook(doc).write(it) }.toByteArray()
        return sheets(unzip(bytes))
    }

    @Test fun servicesWorkbookTotalsMatchTheRecords() {
        val book = export(ReportKind.SERVICES)
        val expected = ReportFixtures.inRangeServices
        val summary = book.getValue("خلاصه سرویس‌ها")
        assertEquals(listOf("نوع سرویس", "تعداد", "ساعت کارکرد (دستی)", "کیلومتر", "تعداد عوارضی", "جانبیِ داخل درآمد", "درآمد (تومان)"), summary.first())
        val total = summary.last()
        assertEquals("جمع کل", total[0])
        assertEquals(expected.size.toDouble(), total[1].toDouble(), 0.0)
        assertEquals(36.25, total[2].toDouble(), 1e-9)
        assertEquals(expected.sumOf { it.km }, total[3].toDouble(), 1e-9)
        assertEquals(expected.sumOf { it.tollCount }.toDouble(), total[4].toDouble(), 0.0)
        assertEquals(360_000.0, total[5].toDouble(), 0.0)
        assertEquals(expected.sumOf { it.income }.toDouble(), total[6].toDouble(), 0.0)
        // Body rows add up to the totals row.
        val body = summary.drop(1).dropLast(1)
        assertEquals(total[6].toDouble(), body.sumOf { it[6].toDouble() }, 0.0)

        // One detail sheet per type; every record listed once with its manual hours.
        val night = book.getValue("شب")
        assertEquals(2 + 2, night.size) // header + 2 records + subtotal
        // Newest first, as on the Reports screen.
        assertEquals(listOf("1405/09/10", "1405/09/02"), listOf(night[1][1], night[2][1]))
        assertEquals("8.25", night[1][4])
        assertEquals("7.5", night[2][4])
        assertEquals((2_812_000 + 2_540_000).toDouble(), night.last()[13].toDouble(), 0.0)
        assertTrue(book.containsKey("legacy-x"))
    }

    @Test fun incomeAndExpenseWorkbooksStaySeparateAndMatchTheRecords() {
        val income = export(ReportKind.INCOME)
        val incomeTotal = income.getValue("درآمد").last()
        val expectedIncome = ReportFixtures.inRangeServices.sumOf { it.income } + 5_100_000.0
        assertEquals(expectedIncome, incomeTotal[3].toDouble(), 0.0)
        assertTrue(income.keys.none { it.startsWith("هزینه") })

        val expense = export(ReportKind.EXPENSE)
        val expenseTotal = expense.getValue("هزینه").last()
        assertEquals(28_650_000.0 + 8_666_667.0 + 1_470_000.0 + 2_150_000.0, expenseTotal[2].toDouble(), 0.0)
        val detail = expense.getValue("جزئیات هزینه")
        assertEquals(expenseTotal[2].toDouble(), detail.last()[5].toDouble(), 0.0)
        assertTrue(expense.keys.none { it == "درآمد" })
        // Tolls inside services are listed in their own sheet, not in the expense total.
        assertEquals(360_000.0, expense.getValue("هزینه‌های داخل سرویس").last()[4].toDouble(), 0.0)
    }

    @Test fun fullWorkbookHasSeparateIncomeAndExpenseSummaries() {
        val book = export(ReportKind.FULL)
        assertEquals("مشخصات", book.keys.first())
        val inc = book.getValue("جمع‌بندی درآمد").last()
        val exp = book.getValue("جمع‌بندی هزینه").last()
        assertEquals("جمع درآمد", inc[0]); assertEquals("جمع هزینه", exp[0])
        assertEquals(book.getValue("درآمد").last()[3], inc[1])
        assertEquals(book.getValue("هزینه").last()[2], exp[1])
        // Sheet names are unique and valid.
        assertEquals(book.keys.size, book.keys.toSet().size)
        assertTrue(book.keys.all { it.length <= 31 })
    }

    @Test fun summaryOnlyExportOmitsRecordSheets() {
        val book = export(ReportKind.SERVICES, details = false)
        assertEquals(listOf("مشخصات", "خلاصه سرویس‌ها"), book.keys.toList())
    }

    @Test fun pdfNotesAreSplitDeduplicatedAndWrapped() {
        val s = ReportBuilder.services(services, range, null, tollRate)
        val e = ReportBuilder.expenses(purchases, fuels, maintenance, loans, installments, services, range, null, tollRate)
        val doc = ReportExport.build(ReportKind.FULL, s, ReportBuilder.income(services, incomes, range, null, tollRate), e, false, "همه")
        val lines = ReportExport.noteLines(doc, 60)
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.all { it.length <= 60 })
        assertEquals(lines.size, lines.toSet().size)
        // Every word of every note survives the wrapping.
        val words = doc.tables.mapNotNull { it.note }.flatMap { it.split(' ') }.filter { it.isNotBlank() }.toSet()
        assertEquals(words, lines.flatMap { it.split(' ') }.toSet())
    }
}
