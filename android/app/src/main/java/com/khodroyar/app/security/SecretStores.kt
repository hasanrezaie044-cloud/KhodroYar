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
    fun normalize(raw: String?): String? = raw?.trim()?.takeIf { it.length in 8..256 && it.none(Char::isWhitespace) }
}

/**
 * 6.3.0: the separate Neshan «نقشه وب» key of the optional map. Its own Keystore slot, never in a backup, never
 * logged, never shown again; the existing service key ([NeshanApiKey]) is untouched.
 */
object NeshanMapKey {
    const val FILE = "khodroyar_neshan_map_credentials"
    fun normalize(raw: String?): String? = raw?.trim()?.takeIf { it.length in 8..256 && it.all { c -> c.code in 33..126 } }
}
