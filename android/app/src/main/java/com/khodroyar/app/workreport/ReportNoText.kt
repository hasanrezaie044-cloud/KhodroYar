package com.khodroyar.app.workreport

/**
 * FastOCR answered `failed: no_text_detected` for one page. The service read the upload and
 * found nothing it could call text, so the parser never ran. This is a server-side verdict on
 * the uploaded picture (typically a camera photo with grey paper, a dark surround and a small
 * table), not a network or key problem, and re-sending the same bytes gives the same answer.
 *
 * The only things that can change the verdict are a different picture of the page: the
 * on-device scan (page crop, perspective, even lighting) or a better photo/scan. This class
 * holds what the UI needs to offer exactly that, for exactly the failing page.
 */
data class ReportNoText(
    val pageId: String,
    /** 1-based number of the page in this send. */
    val pageNumber: Int,
    /** True when the page sent was already the on-device scan. */
    val scanned: Boolean,
    /** How many earlier pages of this send were read successfully and kept. */
    val keptPages: Int = 0,
) {
    /** Can the one-tap "scan this page" recovery help? Not if the page already is a scan. */
    val canScan: Boolean get() = !scanned

    fun messageFa(): String = buildString {
        append("FastOCR در صفحهٔ ${PersianDigits.of(pageNumber)} هیچ متنی پیدا نکرد (no_text_detected). ")
        append("این پاسخِ خودِ سرویس دربارهٔ همین تصویر است، نه خطای اینترنت یا کلید؛ ارسال دوبارهٔ همین تصویر همین نتیجه را می‌دهد. ")
        if (canScan) {
            append("«اسکن همین صفحه» را بزنید تا حاشیهٔ تیره بریده، صفحه صاف و نور یکنواخت شود؛ کادر را تأیید کنید و بعد دوباره «خواندن آنلاین» را بزنید.")
        } else {
            append("این صفحه همین حالا هم اسکن‌شده بود؛ عکس نزدیک‌تر و صاف‌تر با نور یکنواخت (بدون سایه و فلش) بگیرید یا نسخهٔ اسکن/PDF را وارد کنید. ")
            append("می‌توانید متن صفحه را هم دستی وارد کنید.")
        }
        if (keptPages > 0) append(" متن ${PersianDigits.of(keptPages)} صفحهٔ قبلی که خوانده شد نگه داشته شد.")
    }

    companion object {
        fun from(failure: FastOcrReportReader.PageFailed, scanned: Boolean): ReportNoText? =
            if (!failure.noText) null
            else ReportNoText(failure.pageId, failure.pageNumber, scanned, failure.completed.pages.size)
    }
}

/** Tiny local helper so this pure class stays free of UI/Android dependencies. */
private object PersianDigits {
    private const val DIGITS = "۰۱۲۳۴۵۶۷۸۹"
    fun of(n: Int): String = n.toString().map { c -> if (c in '0'..'9') DIGITS[c - '0'] else c }.joinToString("")
}
