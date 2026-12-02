package com.khodroyar.app.ai

/** Shared data hygiene, independent of any provider's HTTP or model format. */
object AiTextSafety {
    fun containsCredential(text: String): Boolean = Regex("(?i)(?:sk-(?:or-|ant-|proj-|[a-z0-9]{16})|AIza[A-Za-z0-9_-]{20,}|gsk_[A-Za-z0-9_-]{20,}|hf_[A-Za-z0-9_-]{20,}|fok_[A-Za-z0-9_-]{8,})").containsMatchIn(text)
    fun redact(text: String): String = Regex("(?i)(?:sk-(?:or-[A-Za-z0-9_-]*|ant-[A-Za-z0-9_-]+|proj-[A-Za-z0-9_-]+|[A-Za-z0-9_-]{16,})|AIza[A-Za-z0-9_-]{20,}|gsk_[A-Za-z0-9_-]{20,}|hf_[A-Za-z0-9_-]{20,}|fok_[A-Za-z0-9_-]{8,})").replace(text, "[کلید پنهان شد]")

    private const val D = "[0-9۰-۹٠-٩]"
    private val mobile = Regex("(?<![0-9۰-۹٠-٩])(?:\\+98|0098|۰۰۹۸|0|۰)[\\s-]?(?:9|۹)$D{2}[\\s-]?$D{3}[\\s-]?$D{4}(?![0-9۰-۹٠-٩])")
    private val landline = Regex("(?<![0-9۰-۹٠-٩])(?:0|۰)$D{2}[\\s-]?$D{8}(?![0-9۰-۹٠-٩])")
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val iban = Regex("(?i)\\bIR[\\s-]?$D{2}(?:[\\s-]?$D{4}){5}[\\s-]?$D{2}\\b")
    private val card = Regex("(?<![0-9۰-۹٠-٩])$D{4}[\\s-]?$D{4}[\\s-]?$D{4}[\\s-]?$D{4}(?![0-9۰-۹٠-٩])")

    /**
     * Data minimisation for anything the app itself adds to an AI request (tool results):
     * phone numbers, e-mail, IBAN and card numbers are replaced before leaving the phone.
     * The user's own typed text is not rewritten.
     */
    fun redactPersonal(text: String): String = text
        .replace(email, "[ایمیل پنهان شد]")
        .replace(iban, "[شبا پنهان شد]")
        .replace(card, "[شمارهٔ کارت پنهان شد]")
        .replace(mobile, "[شماره تلفن پنهان شد]")
        .replace(landline, "[شماره تلفن پنهان شد]")
}
