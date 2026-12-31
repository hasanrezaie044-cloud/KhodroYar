package com.khodroyar.app.core.privacy

import org.junit.Assert.*
import org.junit.Test

class AppPrivacyPolicyTest {
    private val text = AppPrivacyPolicy.sections.joinToString("\n") { it.body }
    @Test fun materialPolicyChangeRequiresExplicitAcceptanceAgain() {
        assertEquals(9, AppPrivacyPolicy.VERSION) // 7.2.0: offline Qwen assistant; online AI providers and online OCR removed
        assertTrue(AppPrivacyPolicy.INTRO.contains("پذیرش صریح"))
    }
    @Test fun sectionTitlesAreTheVersionNineSet() {
        assertEquals(listOf("ماهیت برنامه و اعتبار اسناد", "مسئولیت اطلاعات و نتایج", "خواندن گزارش و دقت", "حریم خصوصی و نگهداری",
            "دستیار هوشمند آفلاین", "یادآورها و ثبت خودکار", "سلب مسئولیت", "پذیرش و تغییر شرایط"), AppPrivacyPolicy.sections.map { it.title })
    }
    @Test fun policyDisclosesRemainingInternetUseAndNeverMakesTheRetiredOfflineOnlyClaim() {
        assertTrue(text.contains("نشان"))
        assertTrue(text.contains("رمزنگاری"))
        assertFalse(text.contains("اپ به اینترنت متصل نمی‌شود"))
        assertFalse(text.contains("هیچ داده‌ای"))
        // 7.0.0 (big round A3/B): plain Documents backups and the on-request model download are disclosed.
        for (term in listOf("بدون رمز", "Documents/KhodroYar/Backups", "Hugging Face", "روی همین گوشی", "GitHub")) assertTrue(term, text.contains(term))
        assertFalse(text.contains("فقط روی همین نصب باز می‌شود"))
    }
    @Test fun onlineOcrAndOnlineAiAreGoneAndTheOfflineAssistantIsDisclosed() {
        // 7.2.0: FastOCR is not offered any more; the retired providers are named only as removed.
        assertFalse(text.contains("FastOCR"))
        assertFalse(text.contains("تأیید همان ارسال"))
        for (term in listOf("هیچ سرویس OCR آنلاین", "Qwen", "دستیار داخلی", "همان فایل مدل گزارش‌خوان", "OpenRouter و Groq حذف", "پاک شده‌اند",
            "نتیجهٔ واقعی برنامه", "تأیید جداگانه", "گزارش‌خوان، دستیار صبر می‌کند", "آزاد می‌شود", "کلیدها هرگز در پشتیبان نیستند")) assertTrue(term, text.contains(term))
        for (retired in listOf("Gemini", "Claude", "Fireworks", "GPT", "GapGPT", "Cloudflare", "رضایت جداگانه", "قیمت‌صفر", "سقف مصرف")) assertFalse(retired, text.contains(retired))
    }
    @Test fun inputOcrThirdPartyDecisionsAndUnofficialDocumentRisksAreCovered() {
        for (term in listOf("کیلومترشمار", "پیمایش", "فواصل نگهداری", "ارقام گزارش شرکت", "یادآورها", "مقایسه‌ها", "برآورد هزینه", "پیشنهادهای نگهداری",
            "ناقص یا اشتباه", "تمام تاریخ‌ها، تعدادها و اعداد", "اسناد رسمی شرکت", "فاکتور", "مدارک قانونی", "خارج از کنترل توسعه‌دهنده", "مسئولیت تصمیم‌های")) {
            assertTrue(term, text.contains(term))
        }
        assertTrue(text.contains("تا حد مجاز قانونی"))
    }
}
