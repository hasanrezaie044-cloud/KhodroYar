package com.khodroyar.app.security

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStreamWriter
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * KhodroYar encrypted backup container, format version 1.
 *
 * ```
 * "KHODROYAR-ENCRYPTED-BACKUP\n"           magic, ASCII
 * {header JSON}\n                          one line, UTF-8, authenticated as AAD
 * AES-256-GCM(gzip(full-backup JSON))      ciphertext || 128-bit tag
 * ```
 * Password mode: PBKDF2-HMAC-SHA256(password, random 16-byte salt, calibrated iterations)
 * → 32-byte master; encryption key = HMAC(master, "…enc"), password check = HMAC(master,
 * "…check")[0,16). The check lets restore say “wrong password” vs “file damaged” without
 * weakening anything (the ciphertext already allows offline guessing at the same cost).
 * A fresh random salt and 96-bit nonce are generated for every backup; nothing is stored,
 * hard-coded or reused. Device mode (automatic backups) uses a non-exportable Android
 * Keystore AES-256 key instead of a password.
 *
 * The inner plaintext is the unchanged 5.9.1 full-backup JSON, so restore logic is shared.
 */
object BackupCrypto {
    const val FORMAT_VERSION = 1
    const val MAGIC = "KHODROYAR-ENCRYPTED-BACKUP\n"
    const val PAYLOAD = "com.khodroyar.app.full-backup"
    const val MODE_PASSWORD = "password"
    const val MODE_DEVICE = "device-keystore"
    const val MIN_ITERATIONS = 310_000
    const val MAX_ITERATIONS = 5_000_000
    const val MIN_PASSWORD_LENGTH = 8
    const val MAX_FILE_BYTES = 256L * 1024 * 1024
    private const val MAX_PLAINTEXT_BYTES = 512L * 1024 * 1024
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private val ENC_LABEL = "khodroyar-backup-v1-enc".toByteArray()
    private val CHECK_LABEL = "khodroyar-backup-v1-check".toByteArray()
    private val MAGIC_BYTES = MAGIC.toByteArray(Charsets.US_ASCII)
    private val WRAP_AAD = "khodroyar-backup-v1-wrap".toByteArray()

    enum class Kind { ENCRYPTED_PASSWORD, ENCRYPTED_DEVICE, LEGACY_PLAINTEXT, UNKNOWN }

    /** Every way opening can fail, each with a clear Persian message. Never contains the password. */
    sealed class OpenError(message: String) : Exception(message) {
        class WrongPassword : OpenError("رمز پشتیبان درست نیست.")
        class Damaged : OpenError("فایل پشتیبان آسیب دیده یا دست‌کاری شده است (بررسی صحت رمزنگاری رد شد). هیچ داده‌ای تغییر نکرد.")
        class Incomplete : OpenError("فایل پشتیبان ناقص است (احتمالاً کامل کپی یا دانلود نشده). هیچ داده‌ای تغییر نکرد.")
        class Unsupported(version: String) : OpenError("این پشتیبان با نسخهٔ جدیدتری از خودرویار ساخته شده (قالب $version) و در این نسخه باز نمی‌شود.")
        class TooLarge : OpenError("حجم فایل پشتیبان بیش از حد مجاز است.")
        class NotThisDevice : OpenError("این پشتیبان خودکار با کلید امن همین گوشی رمزنگاری شده و روی این نصب قابل بازکردن نیست.")
    }

    data class Header(
        val version: Int,
        val mode: String,
        val iterations: Int,
        val salt: ByteArray,
        val nonce: ByteArray,
        val check: ByteArray,
        val wrapNonce: ByteArray,
        val wrappedKey: ByteArray,
        val createdAt: String,
        val appVersion: String,
        val raw: ByteArray,
    )

    data class Opened(val json: String, val header: Header)

    // ------------------------------------------------------------------ detection

    fun kind(bytes: ByteArray): Kind {
        if (startsWithMagic(bytes)) return runCatching { parse(bytes).first.mode }.getOrNull().let {
            when (it) { MODE_PASSWORD -> Kind.ENCRYPTED_PASSWORD; MODE_DEVICE -> Kind.ENCRYPTED_DEVICE; else -> Kind.ENCRYPTED_PASSWORD }
        }
        var i = 0
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) i = 3
        while (i < bytes.size && bytes[i].toInt().toChar().isWhitespace()) i++
        return if (i < bytes.size && bytes[i] == '{'.code.toByte()) Kind.LEGACY_PLAINTEXT else Kind.UNKNOWN
    }

    fun startsWithMagic(bytes: ByteArray): Boolean =
        bytes.size >= MAGIC_BYTES.size && MAGIC_BYTES.indices.all { bytes[it] == MAGIC_BYTES[it] }

    /** Reads at most [MAX_FILE_BYTES]; larger input is refused instead of exhausting memory. */
    fun readBounded(input: InputStream, limit: Long = MAX_FILE_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > limit) throw OpenError.TooLarge()
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- password mode

    /** Persian keyboards differ (ي/ی, ك/ک, digits); the same typed password must always match. */
    fun normalizePassword(password: CharArray): ByteArray {
        val mapped = CharArray(password.size) { i ->
            when (val c = password[i]) {
                'ي', 'ى' -> 'ی'
                'ك' -> 'ک'
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                else -> c
            }
        }
        val normalized = Normalizer.normalize(String(mapped), Normalizer.Form.NFC)
        mapped.fill('\u0000')
        return normalized.toByteArray(Charsets.UTF_8)
    }

    fun passwordProblem(password: CharArray, confirm: CharArray): String? = when {
        password.size < MIN_PASSWORD_LENGTH -> "رمز باید حداقل $MIN_PASSWORD_LENGTH نویسه باشد."
        password.all { it.isWhitespace() } -> "رمز نمی‌تواند فقط فاصله باشد."
        !password.contentEquals(confirm) -> "رمز و تکرار آن یکسان نیستند."
        else -> null
    }

    /** Chooses iterations so derivation takes about [targetMs] on this phone, never below the floor. */
    fun calibrateIterations(targetMs: Long = 900): Int {
        val probe = 20_000
        val start = System.nanoTime()
        pbkdf2(ByteArray(12) { 1 }, ByteArray(SALT_BYTES) { 2 }, probe)
        val elapsedMs = ((System.nanoTime() - start) / 1_000_000).coerceAtLeast(1)
        val scaled = probe.toLong() * targetMs / elapsedMs
        return scaled.coerceIn(MIN_ITERATIONS.toLong(), 2_000_000L).toInt()
    }

    fun encryptWithPassword(
        json: String, password: CharArray, iterations: Int, appVersion: String,
        random: SecureRandom = SecureRandom(), createdAt: String = java.time.Instant.now().toString(),
    ): ByteArray {
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS)
        require(password.size >= MIN_PASSWORD_LENGTH) { "رمز کوتاه است." }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val keys = deriveKeys(password, salt, iterations)
        try {
            val header = JSONObject()
                .put("v", FORMAT_VERSION).put("mode", MODE_PASSWORD)
                .put("kdf", "PBKDF2-HMAC-SHA256").put("iter", iterations).put("salt", hex(salt)).put("pwNorm", "fa-nfc-1")
                .put("cipher", "AES-256-GCM").put("nonce", hex(nonce)).put("tagBits", TAG_BITS)
                .put("check", hex(keys.check))
                .put("payload", PAYLOAD).put("compression", "gzip")
                .put("created", createdAt).put("app", appVersion)
                .toString().toByteArray(Charsets.UTF_8)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.enc, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            return seal(cipher, header, json)
        } finally { keys.wipe() }
    }

    fun decryptWithPassword(bytes: ByteArray, password: CharArray): Opened {
        val (header, offset) = parse(bytes)
        if (header.mode != MODE_PASSWORD) throw OpenError.NotThisDevice()
        val keys = deriveKeys(password, header.salt, header.iterations)
        try {
            if (!MessageDigest.isEqual(keys.check, header.check)) throw OpenError.WrongPassword()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.enc, "AES"), GCMParameterSpec(TAG_BITS, header.nonce))
            return Opened(open(cipher, header, bytes, offset), header)
        } finally { keys.wipe() }
    }

    // ------------------------------------------------------------------ device mode

    /**
     * Envelope encryption: a fresh random AES-256 data key encrypts the backup (fast, in
     * software); only that 32-byte key is wrapped by [wrappingKey], a non-exportable Android
     * Keystore key whose nonce the platform chooses. Large payloads never pass through Keystore.
     */
    fun encryptWithKey(
        json: String, wrappingKey: SecretKey, appVersion: String,
        random: SecureRandom = SecureRandom(), createdAt: String = java.time.Instant.now().toString(),
    ): ByteArray {
        val dataKey = ByteArray(32).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        try {
            val wrap = Cipher.getInstance("AES/GCM/NoPadding")
            wrap.init(Cipher.ENCRYPT_MODE, wrappingKey)
            val wrapNonce = wrap.iv
            check(wrapNonce != null && wrapNonce.size == NONCE_BYTES)
            wrap.updateAAD(WRAP_AAD)
            val wrapped = wrap.doFinal(dataKey)
            val header = JSONObject()
                .put("v", FORMAT_VERSION).put("mode", MODE_DEVICE)
                .put("wrap", "AndroidKeyStore-AES-256-GCM").put("wrapNonce", hex(wrapNonce)).put("wrappedKey", hex(wrapped))
                .put("cipher", "AES-256-GCM").put("nonce", hex(nonce)).put("tagBits", TAG_BITS)
                .put("payload", PAYLOAD).put("compression", "gzip")
                .put("created", createdAt).put("app", appVersion)
                .toString().toByteArray(Charsets.UTF_8)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dataKey, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            return seal(cipher, header, json)
        } finally { dataKey.fill(0) }
    }

    fun decryptWithKey(bytes: ByteArray, wrappingKey: SecretKey?): Opened {
        val (header, offset) = parse(bytes)
        if (header.mode != MODE_DEVICE || wrappingKey == null) throw OpenError.NotThisDevice()
        val dataKey = try {
            val unwrap = Cipher.getInstance("AES/GCM/NoPadding")
            unwrap.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(TAG_BITS, header.wrapNonce))
            unwrap.updateAAD(WRAP_AAD)
            unwrap.doFinal(header.wrappedKey)
        } catch (_: GeneralSecurityException) { throw OpenError.NotThisDevice() }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(dataKey, "AES"), GCMParameterSpec(TAG_BITS, header.nonce))
            return Opened(open(cipher, header, bytes, offset), header)
        } finally { dataKey.fill(0) }
    }

    // ------------------------------------------------------------------ internals

    private fun seal(cipher: Cipher, header: ByteArray, json: String): ByteArray {
        val compressed = ByteArrayOutputStream().also { buffer ->
            OutputStreamWriter(GZIPOutputStream(buffer), Charsets.UTF_8).use { it.write(json) }
        }.toByteArray()
        cipher.updateAAD(MAGIC_BYTES)
        cipher.updateAAD(header)
        cipher.updateAAD(byteArrayOf('\n'.code.toByte()))
        val sealed = cipher.doFinal(compressed)
        compressed.fill(0)
        return ByteArrayOutputStream(MAGIC_BYTES.size + header.size + 1 + sealed.size).apply {
            write(MAGIC_BYTES); write(header); write('\n'.code); write(sealed)
        }.toByteArray()
    }

    /** The GCM tag is verified over the whole ciphertext BEFORE any plaintext is decompressed or parsed. */
    private fun open(cipher: Cipher, header: Header, bytes: ByteArray, offset: Int): String {
        val length = bytes.size - offset
        if (length < TAG_BITS / 8) throw OpenError.Incomplete()
        cipher.updateAAD(MAGIC_BYTES)
        cipher.updateAAD(header.raw)
        cipher.updateAAD(byteArrayOf('\n'.code.toByte()))
        val compressed = try { cipher.doFinal(bytes, offset, length) }
            catch (_: AEADBadTagException) { throw OpenError.Damaged() }
            catch (_: GeneralSecurityException) { throw OpenError.Damaged() }
        return try {
            GZIPInputStream(ByteArrayInputStream(compressed)).use { input ->
                String(readBounded(input, MAX_PLAINTEXT_BYTES), Charsets.UTF_8)
            }
        } catch (e: OpenError) { throw e } catch (_: Exception) { throw OpenError.Damaged() }
        finally { compressed.fill(0) }
    }

    /** Parses and validates the authenticated header; returns it with the ciphertext offset. */
    fun parse(bytes: ByteArray): Pair<Header, Int> {
        if (!startsWithMagic(bytes)) throw OpenError.Damaged()
        val start = MAGIC_BYTES.size
        var end = start
        while (end < bytes.size && end - start <= 4096 && bytes[end] != '\n'.code.toByte()) end++
        if (end >= bytes.size) throw OpenError.Incomplete()
        if (end - start > 4096) throw OpenError.Damaged()
        val raw = bytes.copyOfRange(start, end)
        val o = runCatching { JSONObject(String(raw, Charsets.UTF_8)) }.getOrNull() ?: throw OpenError.Damaged()
        val version = o.optInt("v", -1)
        if (version != FORMAT_VERSION) throw OpenError.Unsupported(o.opt("v")?.toString() ?: "?")
        if (o.optString("cipher") != "AES-256-GCM" || o.optInt("tagBits") != TAG_BITS ||
            o.optString("payload") != PAYLOAD || o.optString("compression") != "gzip") throw OpenError.Unsupported("$version")
        val mode = o.optString("mode")
        val nonce = unhex(o.optString("nonce")) ?: throw OpenError.Damaged()
        if (nonce.size != NONCE_BYTES) throw OpenError.Damaged()
        var iterations = 0; var salt = ByteArray(0); var check = ByteArray(0)
        var wrapNonce = ByteArray(0); var wrappedKey = ByteArray(0)
        when (mode) {
            MODE_PASSWORD -> {
                if (o.optString("kdf") != "PBKDF2-HMAC-SHA256" || o.optString("pwNorm") != "fa-nfc-1") throw OpenError.Unsupported("$version")
                iterations = o.optInt("iter", -1)
                // Bounds stop a crafted header from forcing a trivial or endless derivation.
                if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw OpenError.Damaged()
                salt = unhex(o.optString("salt"))?.takeIf { it.size == SALT_BYTES } ?: throw OpenError.Damaged()
                check = unhex(o.optString("check"))?.takeIf { it.size == 16 } ?: throw OpenError.Damaged()
            }
            MODE_DEVICE -> {
                if (o.optString("wrap") != "AndroidKeyStore-AES-256-GCM") throw OpenError.Unsupported("$version")
                wrapNonce = unhex(o.optString("wrapNonce"))?.takeIf { it.size == NONCE_BYTES } ?: throw OpenError.Damaged()
                wrappedKey = unhex(o.optString("wrappedKey"))?.takeIf { it.size == 32 + TAG_BITS / 8 } ?: throw OpenError.Damaged()
            }
            else -> throw OpenError.Unsupported("$version/$mode")
        }
        return Header(version, mode, iterations, salt, nonce, check, wrapNonce, wrappedKey, o.optString("created"), o.optString("app"), raw) to end + 1
    }

    private class Keys(val enc: ByteArray, val check: ByteArray) {
        fun wipe() { enc.fill(0); check.fill(0) }
    }

    private fun deriveKeys(password: CharArray, salt: ByteArray, iterations: Int): Keys {
        val pw = normalizePassword(password)
        val master = try { pbkdf2(pw, salt, iterations) } finally { pw.fill(0) }
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(master, "HmacSHA256"))
            val enc = mac.doFinal(ENC_LABEL)
            val check = mac.doFinal(CHECK_LABEL).copyOf(16)
            return Keys(enc, check)
        } finally { master.fill(0) }
    }

    /** PBKDF2-HMAC-SHA256 → 32 bytes. Platform implementation when present (API 26+), RFC 8018 fallback otherwise. */
    fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, length: Int = 32): ByteArray {
        val chars = String(password, Charsets.UTF_8)
        // The platform encodes chars as UTF-8; only use it when that round-trips exactly.
        if (chars.toByteArray(Charsets.UTF_8).contentEquals(password)) {
            try {
                val spec = PBEKeySpec(chars.toCharArray(), salt, iterations, length * 8)
                try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
                finally { spec.clearPassword() }
            } catch (_: NoSuchAlgorithmException) { /* API 24-25: fall through */ }
        }
        return pbkdf2Fallback(password, salt, iterations, length)
    }

    fun pbkdf2Fallback(password: ByteArray, salt: ByteArray, iterations: Int, length: Int = 32): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        // HMAC pads keys with zeros to the 64-byte block, so 64 zero bytes == the (valid) empty key,
        // which SecretKeySpec itself rejects.
        mac.init(SecretKeySpec(if (password.isEmpty()) ByteArray(64) else password, "HmacSHA256"))
        val out = ByteArray(length)
        var block = 1
        var written = 0
        while (written < length) {
            mac.update(salt)
            mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
            var u = mac.doFinal()
            val t = u.copyOf()
            repeat(iterations - 1) {
                u = mac.doFinal(u)
                for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
            }
            val n = minOf(t.size, length - written)
            System.arraycopy(t, 0, out, written, n)
            written += n
            block++
        }
        return out
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    fun unhex(text: String): ByteArray? {
        if (text.length % 2 != 0 || text.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        return ByteArray(text.length / 2) { i -> text.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
