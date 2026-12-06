package com.khodroyar.app.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** One secret value. Implementations never log, export or echo the value. */
interface SecretSlot {
    fun get(): String?
    /** @return true only when the value is durably committed. */
    fun put(value: String): Boolean
    fun remove(): Boolean
}

/**
 * Android Keystore-backed slot (AES-256-GCM values, AES-256-SIV names) in its own file.
 * The ESP file is created lazily off the constructor so a broken Keystore cannot crash
 * app start; every failure reads as "no key" / "not saved", never as plaintext.
 */
class KeystoreSecretSlot(context: Context, private val file: String, private val key: String = "api_key") : SecretSlot {
    private val app = context.applicationContext
    private val prefs: SharedPreferences? by lazy {
        runCatching {
            EncryptedSharedPreferences.create(
                app, file,
                MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrNull()
    }
    val available: Boolean get() = prefs != null
    override fun get(): String? = runCatching { prefs?.getString(key, null) }.getOrNull()?.takeUnless { it.isBlank() }
    override fun put(value: String): Boolean = runCatching { prefs?.edit()?.putString(key, value)?.commit() == true }.getOrDefault(false)
    override fun remove(): Boolean = runCatching { prefs?.edit()?.remove(key)?.commit() == true }.getOrDefault(false)
}

object CredentialMigration {
    /**
     * Moves a legacy plaintext credential into [secure]. The plaintext copy is removed
     * only after the encrypted value is committed; if the Keystore is unusable the legacy
     * value stays where it was so the user never loses it.
     *
     * @return the credential the app should use now ("" when none).
     */
    fun migrate(legacyPlaintext: String?, secure: SecretSlot, removePlaintext: () -> Boolean): String {
        val existing = secure.get()
        val legacy = legacyPlaintext?.trim().orEmpty()
        if (legacy.isEmpty()) return existing.orEmpty()
        if (existing.isNullOrBlank()) {
            if (!secure.put(legacy) || secure.get() != legacy) return legacy
        }
        removePlaintext()
        // A secure value written after an interrupted migration is newer than the leftover.
        return existing?.takeUnless { it.isBlank() } ?: legacy
    }
}

/** Neshan Api-Key: previously plaintext in `car_manager_settings`; now Keystore-encrypted. */
object NeshanApiKey {
    const val FILE = "khodroyar_neshan_credentials"

    /** Invisible characters copy/paste adds from Persian pages, Telegram or notes (bidi marks, zero-width, BOM). */
    private val INVISIBLE = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF\\u00AD]")

    /** What the user pasted, without invisible characters, surrounding quotes and with Persian/Arabic digits as ASCII. */
    fun clean(raw: String?): String = raw.orEmpty().replace(INVISIBLE, "").map { c ->
        when (c) {
            in '۰'..'۹' -> '0' + (c - '۰')
            in '٠'..'٩' -> '0' + (c - '٠')
            else -> c
        }
    }.joinToString("").trim().trim('"', '\'', '«', '»', '“', '”').trim()

    /** A key the HTTP header can carry: 8–256 printable ASCII characters, no spaces. */
    fun normalize(raw: String?): String? =
        raw?.let(::clean)?.takeIf { it.length in 8..256 && it.all { c -> c.code in 33..126 } }

    /** Neshan's «نقشه وب» keys start with `web.`; the traffic (Direction) API needs a «سرویس» key (`service.`). */
    fun isWebMapKey(key: String): Boolean = clean(key).startsWith("web.", ignoreCase = true)

    /** Why a pasted value cannot be saved, in Persian; null when it can. */
    fun problemFa(raw: String): String? {
        val c = clean(raw)
        return when {
            c.isEmpty() -> "کلید خالی است."
            c.any(Char::isWhitespace) -> "کلید نباید فاصله داشته باشد؛ فقط خود کلید را کپی کنید."
            c.any { it.code !in 33..126 } -> "کلید فقط حروف و اعداد انگلیسی دارد؛ نویسهٔ فارسی یا نامرئی در آن است."
            c.length < 8 -> "کلید کوتاه است؛ کل کلید را کپی کنید."
            c.length > 256 -> "متن طولانی است؛ فقط خود کلید را کپی کنید."
            else -> null
        }
    }
}
