package com.khodroyar.app.ui.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Main destinations deliberately mirror the user's daily flow, not the database tables.
 *
 * 6.0.0 bottom bar (approved design): خانه، تاریخچه، ثبت (centre)، گزارش، ابزارها.
 * - [CALENDAR] keeps its stored name (saved state, notification targets, the assistant) but is now
 *   the unified «تاریخچه»; the month calendar is one of its two views.
 * - [TOOLS] is the tools hub that replaced the side drawer.
 * - [SETTINGS] is no longer a tab: it opens from the top bar and from the tools hub.
 */
enum class AppDestination(val title: String, val englishTitle: String, val icon: ImageVector, val selectedIcon: ImageVector) {
    HOME("خانه", "Home", Icons.Outlined.Home, Icons.Filled.Home),
    SERVICES("ثبت سرویس", "Add Service", Icons.Outlined.AddCircle, Icons.Filled.AddCircle),
    CALENDAR("تاریخچه", "History", Icons.Outlined.History, Icons.Filled.History),
    REPORTS("گزارش", "Reports", Icons.Outlined.BarChart, Icons.Filled.BarChart),
    SETTINGS("تنظیمات", "Settings", Icons.Outlined.Settings, Icons.Filled.Settings),
    TOOLS("ابزارها", "Tools", Icons.Outlined.Apps, Icons.Filled.Apps);

    companion object {
        /** Order of the bottom bar; under RTL the first item sits on the right. */
        val bottomBar: List<AppDestination> = listOf(HOME, CALENDAR, SERVICES, REPORTS, TOOLS)
    }
}

/** Secondary tools, opened from the «ابزارها» hub tab (6.0.0) and from shortcuts on home. */
enum class ToolDestination(val title: String, val englishTitle: String, val subtitle: String, val englishSubtitle: String, val icon: ImageVector) {
    FUEL("سوخت", "Fuel", "ثبت سوخت‌گیری و هزینه", "Fuel entries and costs", Icons.Outlined.LocalGasStation),
    FINANCE("مالی، وام و اقساط", "Finance & Loans", "نمای کلی، وام‌ها، خرید و درآمد شخصی", "Loans, purchases and personal income", Icons.Outlined.AccountBalanceWallet),
    MAINTENANCE("تعمیرات و نگهداری", "Maintenance", "تعویض روغن، لاستیک، لنت و…", "Oil, tires, brakes and more", Icons.Outlined.Build),
    RATES("نرخ‌ها", "Rates", "نرخ کیلومتر، ساعت، سوخت و عوارضی", "Km, hour, fuel and toll rates", Icons.Outlined.Percent),
    INSURANCE("بیمه و مدارک", "Insurance", "بیمه بدنه، شخص ثالث و مدارک خودرو", "Body, third-party insurance and documents", Icons.Outlined.Shield),
    TRAFFIC("دستیار ترافیک", "Traffic Assistant", "وضعیت ترافیک مسیرهای کاری", "Traffic on your work routes", Icons.Outlined.DirectionsCar),
    AI_ASSISTANT("دستیار هوشمند", "Smart Assistant", "گفتگو و مدیریت اطلاعات با هوش مصنوعی", "Chat and manage your records with AI", Icons.Outlined.AutoAwesome),
    // Big round PART B: separate offline report reader; it does not touch the assistants.
    VISION_REPORT("گزارش‌خوان هوشمند آفلاین", "Offline Report Reader", "خواندن جدول گزارش با مدل روی گوشی", "Read report tables on-device", Icons.Outlined.DocumentScanner),
}
