package com.khodroyar.app.core.privacy

import org.junit.Assert.*
import org.junit.Test

class AppPrivacyPolicyTest {
    private val text = AppPrivacyPolicy.sections.joinToString("\n") { it.body }
    @Test fun materialPolicyChangeRequiresExplicitAcceptanceAgain() {
        assertEquals(8, AppPrivacyPolicy.VERSION) // 7.0.0: plain backups + offline report-reader model download
        assertTrue(AppPrivacyPolicy.INTRO.contains("پذیرش صریح"))
    }
    @Test fun policyDisclosesInternetUploadsAndNeverMakesTheRetiredOfflineOnlyClaim() {
        assertTrue(text.contains("FastOCR"))
        assertTrue(text.contains("تأیید همان ارسال"))
        assertTrue(text.contains("رمزنگاری"))
        assertFalse(text.contains("اپ به اینترنت متصل نمی‌شود"))
        assertFalse(text.contains("هیچ داده‌ای"))
        // 7.0.0 (big round A3/B): plain Documents backups and the on-request model download are disclosed.
        for (term in listOf("بدون رمز", "Documents/KhodroYar/Backups", "Hugging Face", "روی همین گوشی")) assertTrue(term, text.contains(term))
        assertFalse(text.contains("فقط روی همین نصب باز می‌شود"))
    }
    @Test fun freeAgentDisclosesModelProviderConsentAndVerifiedWriteBoundary() {
        for (term in listOf("OpenRouter", "ارائه‌دهندهٔ مدل", "رضایت جداگانه", "قیمت‌صفر", "منع جایگزینی پولی", "Android Keystore", "نتیجهٔ واقعی برنامه", "تأیید جداگانه", "ثبت دستی", "مجوز تازه", "ساختگی", "سقف مصرف", "تعویض خودکار", "اختیاری", "Groq", "دستیار آفلاین", "پس‌زمینه اجرا نمی‌شود", "تصویر انتخابی", "خارج از پشتیبان", "دوباره وارد شوند")) assertTrue(term, text.contains(term))
        for (retired in listOf("Gemini", "Claude", "Fireworks", "GPT", "GapGPT", "Cloudflare")) assertFalse(retired, text.contains(retired))
    }
    @Test fun inputOcrThirdPartyDecisionsAndUnofficialDocumentRisksAreCovered() {
        for (term in listOf("کیلومترشمار", "پیمایش", "فواصل نگهداری", "ارقام گزارش شرکت", "یادآورها", "مقایسه‌ها", "برآورد هزینه", "پیشنهادهای نگهداری",
            "ناقص یا اشتباه", "تمام تاریخ‌ها، تعدادها و اعداد", "اسناد رسمی شرکت", "فاکتور", "مدارک قانونی", "خارج از کنترل توسعه‌دهنده", "مسئولیت تصمیم‌های")) {
            assertTrue(term, text.contains(term))
        }
        assertTrue(text.contains("تا حد مجاز قانونی"))
    }
}
