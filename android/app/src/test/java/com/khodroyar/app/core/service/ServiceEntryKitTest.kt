package com.khodroyar.app.core.service

import com.khodroyar.app.core.rates.Rates
import com.khodroyar.app.core.rates.ServiceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 6.7.0 round 15: the logic behind the seven new service-entry methods (pure, no Android). */
class ServiceEntryKitTest {
    private val today = "1405/09/20"

    @Test fun modesRoundTripAndDefaultToTheWizard() {
        ServiceEntryMode.entries.forEach { assertEquals(it, ServiceEntryMode.fromWire(it.wire)) }
        assertEquals(ServiceEntryMode.WIZARD, ServiceEntryMode.fromWire(null))
        assertEquals(ServiceEntryMode.WIZARD, ServiceEntryMode.fromWire("unknown"))
        assertEquals(9, ServiceEntryMode.entries.size)
        assertEquals(ServiceEntryMode.entries.size, ServiceEntryMode.entries.map { it.wire }.toSet().size)
    }

    @Test fun keypadTimes() {
        assertEquals("08:00", KeypadInput.time("8"))
        assertEquals("08:15", KeypadInput.time("815"))
        assertEquals("17:30", KeypadInput.time("۱۷۳۰"))
        assertEquals("00:05", KeypadInput.time("0005"))
        assertNull(KeypadInput.time(""))
        assertNull(KeypadInput.time("2460"))
        assertNull(KeypadInput.time("2500"))
        assertNull(KeypadInput.time("12345"))
    }

    @Test fun keypadPresses() {
        assertEquals("1", KeypadInput.press("", '1', decimal = true))
        assertEquals("7", KeypadInput.press("0", '7', decimal = true))
        assertEquals("0.", KeypadInput.press("", '.', decimal = true))
        assertEquals("2.", KeypadInput.press("2.", '.', decimal = true))
        assertEquals("2", KeypadInput.press("2", '.', decimal = false))
        assertEquals("12", KeypadInput.press("125", '⌫', decimal = true))
        assertEquals("1234567", KeypadInput.press("1234567", '8', decimal = true))
    }

    @Test fun durationIsNeverDerivedFromStartAndEnd() {
        val d = ServiceDraft(date = today, startTime = "08:00", endTime = "17:00")
        assertEquals(0.0, d.hoursValue(), 0.0)
        assertEquals(0.0, ServiceTextParser.parse("از 08:00 تا 17:00", today).hoursValue(), 0.0)
    }

    @Test fun draftTypeDetectionMatchesTheWizardRule() {
        assertEquals(ServiceType.FIXED, ServiceDraft(today, startTime = "09:00").type(isHoliday = false))
        assertEquals(ServiceType.REQUEST, ServiceDraft(today, startTime = "09:00", requestNumber = "123").type(false))
        assertEquals(ServiceType.HOLIDAY, ServiceDraft(today, startTime = "09:00").type(isHoliday = true))
        assertEquals(ServiceType.NIGHT, ServiceDraft(today).type(false))
        assertEquals(ServiceType.MISSION, ServiceDraft(today, manualType = ServiceType.MISSION, startTime = "09:00").type(false))
    }

    @Test fun draftIncomeUsesTheSharedCalculator() {
        val rates = Rates(nightKm = 1000.0, hour = 50_000.0)
        val d = ServiceDraft(today, km = "100", hours = "2")
        assertTrue(d.income(ServiceType.NIGHT, rates) > 0)
        assertEquals(d.income(ServiceType.NIGHT, rates), d.copy(km = "۱۰۰", hours = "۲").income(ServiceType.NIGHT, rates))
    }

    @Test fun draftValidation() {
        assertNull(ServiceDraft(today, startTime = "08:00", hours = "2:30", km = "12.5", tollCount = "2").problem())
        assertEquals("تاریخ سرویس معتبر نیست", ServiceDraft("1405/13/40").problem())
        assertEquals("کیلومتر معتبر نیست", ServiceDraft(today, km = "abc").problem())
        assertEquals("ساعت کارکرد معتبر نیست", ServiceDraft(today, hours = "2:75").problem())
    }

    @Test fun multiDayPlan() {
        val picked = listOf("1405/09/03", "1405/09/01", "1405/09/01", "bad")
        assertEquals(listOf("1405/09/01", "1405/09/03"), MultiDayPlan.days(picked))
        assertEquals(listOf("1405/09/03"), MultiDayPlan.conflicts(picked, setOf("1405/09/03", "1405/09/10")))
        assertEquals(MultiDayPlan.MAX_DAYS, MultiDayPlan.days((1..30).map { "1405/01/" + it.toString().padStart(2, '0') } + (1..30).map { "1405/02/" + it.toString().padStart(2, '0') }).size)
    }

    @Test fun liveServiceState() {
        val live = LiveService("1405/09/20", "07:45")
        assertEquals(live, LiveService.decode(live.encode()))
        assertNull(LiveService.decode(null))
        assertNull(LiveService.decode("1405/09/20"))
        assertNull(LiveService.decode("1405/99/20|07:45"))
        assertNull(LiveService.decode("1405/09/20|xx"))
    }

    @Test fun parsesATypicalSms() {
        val d = ServiceTextParser.parse(
            "سرویس شماره درخواست 4587\nتاریخ ۱۴۰۵/۰۹/۱۸ از ساعت ۰۷:۳۰ تا ۱۶:۱۵\nمبدأ: مبارکه\nمقصد: اصفهان\n۸۵ کیلومتر، ۲ عوارضی\nکارکرد: ۸",
            today,
        )
        assertEquals("1405/09/18", d.date)
        assertEquals("07:30", d.startTime)
        assertEquals("16:15", d.endTime)
        assertEquals("مبارکه", d.origin)
        assertEquals("اصفهان", d.destination)
        assertEquals("85", d.km)
        assertEquals("2", d.tollCount)
        assertEquals("4587", d.requestNumber)
        assertEquals("8", d.hours)
    }

    @Test fun parsesAShortNote() {
        val d = ServiceTextParser.parse("دیروز مأموریت از مبارکه به فرودگاه اصفهان 120 کیلومتر 6 ساعت، 8 تا 14", today)
        assertEquals("1405/09/19", d.date)
        assertEquals(ServiceType.MISSION, d.manualType)
        assertEquals("مبارکه", d.origin)
        assertEquals("فرودگاه اصفهان", d.destination)
        assertEquals("120", d.km)
        assertEquals("6", d.hours)
        assertEquals("08:00", d.startTime)
        assertEquals("14:00", d.endTime)
    }

    @Test fun unknownTextLeavesFieldsEmpty() {
        val d = ServiceTextParser.parse("سلام، فردا تماس بگیرید", today)
        assertEquals(today, d.date)
        assertEquals("", d.km)
        assertEquals("", d.hours)
        assertEquals("", d.startTime)
        assertEquals("", d.origin)
        assertNull(d.manualType)
    }

    @Test fun theEntryScreenOffersEveryMethodAndKeepsTheExistingOnes() {
        val main = listOf("src/main", "app/src/main", "android/app/src/main").map(::File).first { it.isDirectory }
        val src = main.resolve("java/com/khodroyar/app/ui/screens/entry/ServiceEntryMethods.kt").readText()
        ServiceEntryMode.entries.forEach { assertTrue("${it.name} is not handled", Regex("ServiceEntryMode\\.${it.name}\\s*->").containsMatchIn(src)) }
        val wizard = main.resolve("java/com/khodroyar/app/ui/screens/ServiceWizardScreen.kt").readText()
        assertTrue(Regex("ServiceWizardBody\\s*\\(").containsMatchIn(wizard))
        assertTrue(Regex("ServiceFormScreen\\s*\\(").containsMatchIn(wizard))
        // Saving goes through the repository (income, suggestions and odometer stay in one place).
        assertTrue(Regex("repository\\.addService\\s*\\(").containsMatchIn(src))
    }
}
