package com.khodroyar.app.ai.local

import com.khodroyar.app.ai.AIToolExposure
import com.khodroyar.app.ai.AgentToolRegistry
import com.khodroyar.app.ai.FunctionMessage
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class DomainRouterTest {
    private val defaultHidden = AIToolExposure.hiddenTools
    @After fun restore() { AIToolExposure.hiddenTools = defaultHidden }

    private fun route(vararg users: String) = DomainRouter.route(users.map { FunctionMessage("user", it) })
    private fun names(r: DomainRouter.Route) = r.tools.map { it.name }

    @Test fun everyRoutedToolNameIsARegisteredTool() {
        DomainRouter.Domain.entries.flatMap { it.tools }.forEach { assertNotNull(it, AgentToolRegistry.find(it)) }
    }

    @Test fun fuelQuestionGetsFuelReadToolsAndIsForcedToCallATool() {
        val r = route("مصرف بنزین این ماه چقدر بوده؟")
        assertEquals(DomainRouter.Domain.FUEL, r.domains.first())
        assertTrue(names(r).contains("analyze_fuel"))
        assertTrue(r.forceTool)
        assertTrue(r.tools.size <= DomainRouter.MAX_TOOLS)
    }

    @Test fun writeRequestPutsTheWriteToolFirst() {
        val r = route("یه هزینه قهوه ۴۵ هزار تومان ثبت کن")
        assertEquals(DomainRouter.Domain.FINANCE, r.domains.first())
        assertEquals("add_expense", names(r).first())
        assertTrue(r.forceTool)
    }

    @Test fun maintenanceInsuranceAndAnomalyTopicsAreRouted() {
        assertTrue(names(route("کی باید روغن عوض کنم؟")).contains("predict_maintenance"))
        assertTrue(names(route("بیمه بدنه کی تموم میشه؟")).contains("list_insurance"))
        assertTrue(names(route("هزینه غیرعادی داشتم؟")).contains("detect_anomalies"))
    }

    @Test fun shortFollowUpInheritsThePreviousTopic() {
        val r = route("مصرف سوخت ماه قبل چقدر بود؟", "آره ثبتش کن")
        assertEquals(DomainRouter.Domain.FUEL, r.domains.first())
    }

    @Test fun unknownTopicFallsBackToGeneralReadToolsWithoutForcing() {
        val r = route("یک شعر بگو")
        assertTrue(r.domains.isEmpty())
        assertEquals(listOf("search_records", "get_totals", "get_vehicle_status", "get_active_reminders"), names(r))
        assertFalse(r.forceTool)
    }

    @Test fun multiStepRequestAlsoOffersThePlanTools() {
        val r = route("اول هزینه‌های این ماه رو بگو و بعد یک یادآور بیمه بساز")
        assertTrue(names(r).any { it.contains("plan") })
    }

    @Test fun hiddenCompanyComparisonIsNeverRoutedButAppearsOnceTurnedOn() {
        AIToolExposure.hiddenTools = { setOf(AIToolExposure.COMPANY_TOOL) }
        val hidden = route("گزارش شرکت رو با سرویس‌هام مقایسه کن")
        assertFalse(names(hidden).contains(AIToolExposure.COMPANY_TOOL))
        assertFalse(hidden.domains.contains(DomainRouter.Domain.COMPANY))
        AIToolExposure.hiddenTools = { emptySet() }
        assertTrue(names(route("گزارش شرکت رو با سرویس‌هام مقایسه کن")).contains(AIToolExposure.COMPANY_TOOL))
    }

    @Test fun persianVariantsAreNormalised() {
        assertEquals("مصرف سوخت", DomainRouter.normalize("  مصرف\u200cسوخت ").replace("ي", "ی"))
        assertEquals(DomainRouter.Domain.FUEL, DomainRouter.score("مصرف سوخت").first())
    }
}
