package com.khodroyar.app.ai.local

import com.khodroyar.app.ai.AIToolExposure
import com.khodroyar.app.ai.AgentScratchpad
import com.khodroyar.app.ai.AgentToolRegistry
import com.khodroyar.app.ai.FunctionMessage
import com.khodroyar.app.ai.ToolKind
import com.khodroyar.app.ai.ToolSpec

/**
 * 7.2.0 — picks the few tools a 2B on-device model sees for one request. Small models call tools far more reliably
 * with ≤ 6 short schemas than with the whole registry (and the prompt stays short enough for a quick first answer on
 * a phone CPU). Pure keyword scoring over the latest user message (follow-ups such as «آره ثبت کن» inherit the
 * previous topic); it only narrows WHICH registered tools are offered — validation, approval and execution are the
 * same as everywhere else in the app.
 */
object DomainRouter {
    const val MAX_TOOLS = 6

    enum class Domain(val tools: List<String>, val keywords: List<String>) {
        FUEL(listOf("analyze_fuel", "list_fuel", "add_fuel", "update_fuel", "delete_fuel"),
            listOf("بنزین", "سوخت", "لیتر", "مصرف", "باک", "گازوئیل", "cng", "سی ان جی", "پمپ", "fuel")),
        MAINTENANCE(listOf("get_vehicle_status", "predict_maintenance", "list_maintenance", "add_car_service", "add_repair", "update_maintenance", "delete_maintenance"),
            listOf("روغن", "تعویض", "تعمیر", "لنت", "تسمه", "شمع", "فیلتر", "لاستیک", "کارواش", "مکانیک", "قطعه", "باتری", "سرویس خودرو", "سرویس ماشین", "موعد سرویس", "نگهداری")),
        MILEAGE(listOf("get_vehicle_status", "predict_maintenance", "get_period_comparison"),
            listOf("کیلومتر", "کارکرد", "مسافت", "کیلومترشمار")),
        ANOMALY(listOf("detect_anomalies", "analyze_fuel", "find_service_duplicates"),
            listOf("غیرعادی", "غیر عادی", "عجیب", "مشکوک", "ناهنجار", "اشتباه", "ایراد", "بالا رفته", "زیاد شده", "افزایش", "تکراری")),
        INSURANCE(listOf("list_insurance", "get_active_reminders", "create_reminder", "update_insurance", "delete_insurance"),
            listOf("بیمه", "معاینه", "مدارک", "انقضا", "گواهینامه", "ثالث", "بدنه")),
        REMINDERS(listOf("get_active_reminders", "predict_maintenance", "create_reminder"),
            listOf("یادآور", "یادم بنداز", "یادآوری", "هشدار", "موعد", "سررسید")),
        LOANS(listOf("list_loans", "pay_installment"), listOf("قسط", "وام", "اقساط", "بدهی")),
        INCOME(listOf("list_income", "add_income", "get_totals", "get_monthly_report"), listOf("درآمد", "پاداش", "دریافتی")),
        FINANCE(listOf("get_totals", "get_monthly_report", "get_today_expenses", "list_expenses", "add_expense", "compare_financial_periods",
            "get_yearly_report", "create_financial_report", "update_expense", "delete_expense"),
            listOf("هزینه", "خرج", "پول", "تومان", "مالی", "خرید", "گزارش", "مخارج", "سود", "ضرر", "قهوه", "غذا", "خالص")),
        SERVICES(listOf("list_services", "add_service", "report_services_range", "search_services_range", "explain_service_price", "get_service_catalog"),
            listOf("سرویس", "مسافر", "سفر", "مسیر", "عوارض", "شیفت", "رفت و آمد")),
        AUTOMATION(listOf("list_automations", "get_automation_health", "create_expense_rule", "create_service_rule", "set_automation_enabled", "remove_automation_rule"),
            listOf("خودکار", "هر روز", "روزانه", "هفتگی", "ماهانه", "زمان‌بندی", "زمانبندی", "روزای کاری", "روزهای کاری")),
        MEMORY(listOf("recall_memory", "remember_fact", "forget_fact"),
            listOf("یادت باشه", "یادت بمونه", "به خاطر بسپار", "حافظه", "یادت هست", "فراموش کن")),
        SEARCH(listOf("search_records"), listOf("پیدا کن", "جستجو", "بگرد", "کجا ثبت")),
        /** Offered only while the hidden «مقایسهٔ کارکرد شرکت» is turned on (see AIToolExposure.hiddenTools). */
        COMPANY(listOf("compare_company_report"), listOf("گزارش شرکت", "کارکرد شرکت", "مقایسه با شرکت", "گزارش کارکرد")),
    }

    data class Route(val domains: List<Domain>, val tools: List<ToolSpec>, val forceTool: Boolean)

    private val WRITE_VERBS = listOf("ثبت", "اضافه", "بزن", "وارد کن", "بنویس", "حذف", "پاک کن", "ویرایش", "اصلاح", "تغییر", "پرداخت کردم", "پرداخت شد", "بساز", "فعال", "متوقف")
    private val QUESTION = listOf("چقدر", "چند", "کی ", "کدام", "کدوم", "چه", "؟", "?", "وضعیت", "نشان بده", "نشون بده", "بگو", "گزارش", "لیست", "فهرست", "تحلیل", "مقایسه", "پیش‌بینی", "پیش بینی", "بررسی")
    private val MULTI = listOf(" و بعد", "سپس", " بعدش", "همه را", "همه‌شان", "قدم به قدم", "مرحله")
    private val FALLBACK = listOf("search_records", "get_totals", "get_vehicle_status", "get_active_reminders")

    fun normalize(text: String): String = text.lowercase()
        .replace('ي', 'ی').replace('ك', 'ک').replace('\u200c', ' ').replace(Regex("\\s+"), " ").trim()

    /** Domains mentioned in [text], most specific first: a longer matched phrase («گزارش شرکت») outweighs a generic word («گزارش»). */
    fun score(text: String): List<Domain> {
        val t = normalize(text)
        return Domain.entries.map { d -> d to d.keywords.sumOf { k -> normalize(k).let { if (t.contains(it)) it.length else 0 } } }
            .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
    }

    fun writeIntent(text: String): Boolean = normalize(text).let { t -> WRITE_VERBS.any { t.contains(it) } }

    /** [messages] = the agent transcript; the last user message drives the route. */
    fun route(messages: List<FunctionMessage>): Route {
        val users = messages.filter { it.role == "user" }.map { it.content }
        val last = users.lastOrNull().orEmpty()
        var domains = score(last)
        // A short follow-up («آره، ثبتش کن»، «ماه قبل چی؟») keeps the topic of the previous request.
        if (domains.isEmpty() && normalize(last).length <= 40) domains = users.dropLast(1).asReversed().take(3).firstNotNullOfOrNull { u -> score(u).takeIf { it.isNotEmpty() } } ?: emptyList()
        // A hidden feature (the company comparison while it is off) is not a topic the model can be steered to.
        domains = domains.filter { d -> d.tools.any { n -> AgentToolRegistry.find(n)?.let(AIToolExposure::visible) == true } }
        val write = writeIntent(last)
        val names = LinkedHashSet<String>()
        domains.forEach { d ->
            val ordered = d.tools.sortedBy { name ->
                val kind = AgentToolRegistry.find(name)?.kind ?: ToolKind.READ
                if (write) (if (kind == ToolKind.READ) 1 else 0) else (if (kind == ToolKind.READ) 0 else 1)
            }
            names += ordered.take(if (d == domains.first()) 4 else 2)
        }
        names.removeAll { name -> AgentToolRegistry.find(name)?.let { !AIToolExposure.visible(it) } ?: true }
        if (names.isEmpty()) names += FALLBACK
        val multi = normalize(last).let { t -> MULTI.any { t.contains(it.trim()) } } || domains.size >= 3
        val tools = names.mapNotNull(AgentToolRegistry::find).take(MAX_TOOLS).toMutableList()
        if (multi) listOf(AgentScratchpad.PLAN, AgentScratchpad.MARK).mapNotNull(AgentToolRegistry::find).forEach { tools += it }
        val t = normalize(last)
        val force = domains.isNotEmpty() && (write || QUESTION.any { t.contains(it.trim()) })
        return Route(domains, tools, force)
    }
}
