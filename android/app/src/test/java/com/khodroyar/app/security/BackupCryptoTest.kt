package com.khodroyar.app.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.SecureRandom
import javax.crypto.KeyGenerator

/** Real AES-256-GCM / PBKDF2 on the JVM provider — no mocks, no fixed salts or nonces. */
class BackupCryptoTest {
    private val iterations = BackupCrypto.MIN_ITERATIONS
    private val password = "رمز-پشتیبان-۱۴۰۵".toCharArray()
    private val json = """{"services":[{"id":"s1","origin":"اصفهان","destination":"مبارکه","amount":2500000}],""" +
        """"recordAttachments":[],"version":"3.4.3","note":"${"داده ".repeat(2000)}"}"""

    private fun sealed(pw: CharArray = password, text: String = json) =
        BackupCrypto.encryptWithPassword(text, pw.copyOf(), iterations, "5.9.2")

    private inline fun <reified T : BackupCrypto.OpenError> expect(block: () -> Unit) {
        try { block(); fail("Expected ${T::class.java.simpleName}") }
        catch (e: BackupCrypto.OpenError) { assertTrue("Got ${e.javaClass.simpleName}: ${e.message}", e is T) }
    }

    @Test fun passwordBackupRoundTripsExactly() {
        val bytes = sealed()
        assertEquals(BackupCrypto.Kind.ENCRYPTED_PASSWORD, BackupCrypto.kind(bytes))
        val opened = BackupCrypto.decryptWithPassword(bytes, password.copyOf())
        assertEquals(json, opened.json)
        assertEquals(iterations, opened.header.iterations)
        assertEquals("5.9.2", opened.header.appVersion)
    }

    @Test fun plaintextAndPasswordNeverAppearInTheFile() {
        val bytes = sealed()
        val asText = String(bytes, Charsets.ISO_8859_1)
        for (needle in listOf("اصفهان", "مبارکه", "2500000", String(password), "services")) {
            val raw = String(needle.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
            assertFalse("'$needle' must not be readable in the encrypted file", asText.contains(raw))
        }
    }

    @Test fun everyBackupGetsAFreshSaltAndNonce() {
        val a = BackupCrypto.parse(sealed()).first
        val b = BackupCrypto.parse(sealed()).first
        assertNotEquals(BackupCrypto.hex(a.salt), BackupCrypto.hex(b.salt))
        assertNotEquals(BackupCrypto.hex(a.nonce), BackupCrypto.hex(b.nonce))
        assertEquals(16, a.salt.size); assertEquals(12, a.nonce.size)
    }

    @Test fun wrongPasswordIsReportedAsWrongPassword() {
        expect<BackupCrypto.OpenError.WrongPassword> { BackupCrypto.decryptWithPassword(sealed(), "another-password".toCharArray()) }
    }

    @Test fun flippedCiphertextByteFailsTheGcmTag() {
        val bytes = sealed()
        bytes[bytes.size - 40] = (bytes[bytes.size - 40].toInt() xor 0x01).toByte()
        expect<BackupCrypto.OpenError.Damaged> { BackupCrypto.decryptWithPassword(bytes, password.copyOf()) }
    }

    @Test fun editedHeaderMetadataIsAuthenticated() {
        val bytes = sealed()
        val text = String(bytes, Charsets.ISO_8859_1).replaceFirst("\"app\":\"5.9.2\"", "\"app\":\"9.9.9\"")
        expect<BackupCrypto.OpenError.Damaged> { BackupCrypto.decryptWithPassword(text.toByteArray(Charsets.ISO_8859_1), password.copyOf()) }
    }

    @Test fun truncatedFilesAreRejectedAsIncompleteOrDamaged() {
        val bytes = sealed()
        expect<BackupCrypto.OpenError.Damaged> { BackupCrypto.decryptWithPassword(bytes.copyOf(bytes.size - 10), password.copyOf()) }
        val headerEnd = BackupCrypto.parse(bytes).second
        expect<BackupCrypto.OpenError.Incomplete> { BackupCrypto.decryptWithPassword(bytes.copyOf(headerEnd + 5), password.copyOf()) }
        expect<BackupCrypto.OpenError.Incomplete> { BackupCrypto.decryptWithPassword(bytes.copyOf(BackupCrypto.MAGIC.length + 20), password.copyOf()) }
    }

    @Test fun unsupportedFutureVersionIsReportedClearly() {
        val text = String(sealed(), Charsets.ISO_8859_1).replaceFirst("\"v\":1", "\"v\":2")
        expect<BackupCrypto.OpenError.Unsupported> { BackupCrypto.decryptWithPassword(text.toByteArray(Charsets.ISO_8859_1), password.copyOf()) }
    }

    @Test fun craftedLowIterationCountIsRefused() {
        val text = String(sealed(), Charsets.ISO_8859_1).replaceFirst("\"iter\":$iterations", "\"iter\":1000")
        expect<BackupCrypto.OpenError.Damaged> { BackupCrypto.decryptWithPassword(text.toByteArray(Charsets.ISO_8859_1), password.copyOf()) }
    }

    @Test fun legacyPlaintextAndUnknownFilesAreDistinguished() {
        assertEquals(BackupCrypto.Kind.LEGACY_PLAINTEXT, BackupCrypto.kind("{\"services\":[]}".toByteArray()))
        assertEquals(BackupCrypto.Kind.LEGACY_PLAINTEXT, BackupCrypto.kind("\uFEFF \n {\"version\":\"3.4.3\"}".toByteArray()))
        assertEquals(BackupCrypto.Kind.UNKNOWN, BackupCrypto.kind(byteArrayOf(0x50, 0x4b, 0x03, 0x04)))
        assertEquals(BackupCrypto.Kind.UNKNOWN, BackupCrypto.kind(ByteArray(0)))
    }

    @Test fun persianKeyboardVariantsOpenTheSameBackup() {
        val bytes = sealed("كليد-قوي-۱۲۳۴".toCharArray())          // Arabic kaf/yeh, Persian digits
        assertEquals(json, BackupCrypto.decryptWithPassword(bytes, "کلید-قوی-1234".toCharArray()).json) // Persian letters, ASCII digits
    }

    @Test fun deviceModeUsesAWrappedPerBackupKey() {
        val wrapping = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val bytes = BackupCrypto.encryptWithKey(json, wrapping, "5.9.2")
        assertEquals(BackupCrypto.Kind.ENCRYPTED_DEVICE, BackupCrypto.kind(bytes))
        assertEquals(json, BackupCrypto.decryptWithKey(bytes, wrapping).json)
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        expect<BackupCrypto.OpenError.NotThisDevice> { BackupCrypto.decryptWithKey(bytes, other) }
        expect<BackupCrypto.OpenError.NotThisDevice> { BackupCrypto.decryptWithKey(bytes, null) }
        expect<BackupCrypto.OpenError.NotThisDevice> { BackupCrypto.decryptWithPassword(bytes, password.copyOf()) }
        val second = BackupCrypto.parse(BackupCrypto.encryptWithKey(json, wrapping, "5.9.2")).first
        assertNotEquals(BackupCrypto.hex(BackupCrypto.parse(bytes).first.wrappedKey), BackupCrypto.hex(second.wrappedKey))
    }

    @Test fun pbkdf2MatchesRfc7914VectorOnBothImplementations() {
        val expected = BackupCrypto.unhex(
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783"
        )!!
        assertArrayEquals(expected, BackupCrypto.pbkdf2("passwd".toByteArray(), "salt".toByteArray(), 1, 64))
        assertArrayEquals(expected, BackupCrypto.pbkdf2Fallback("passwd".toByteArray(), "salt".toByteArray(), 1, 64))
        val pw = BackupCrypto.normalizePassword("رمز-طولانی-۱۲".toCharArray())
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        assertArrayEquals(BackupCrypto.pbkdf2(pw, salt, 2000), BackupCrypto.pbkdf2Fallback(pw, salt, 2000))
    }

    @Test fun calibrationNeverGoesBelowTheFloor() {
        val n = BackupCrypto.calibrateIterations(targetMs = 1)
        assertTrue(n >= BackupCrypto.MIN_ITERATIONS)
        assertTrue(n <= BackupCrypto.MAX_ITERATIONS)
    }

    @Test fun shortPasswordsAndMismatchesAreRejected() {
        assertTrue(BackupCrypto.passwordProblem("1234567".toCharArray(), "1234567".toCharArray()) != null)
        assertTrue(BackupCrypto.passwordProblem("12345678".toCharArray(), "12345679".toCharArray()) != null)
        assertTrue(BackupCrypto.passwordProblem("        ".toCharArray(), "        ".toCharArray()) != null)
        assertNull(BackupCrypto.passwordProblem("12345678".toCharArray(), "12345678".toCharArray()))
        try { BackupCrypto.encryptWithPassword(json, "short".toCharArray(), iterations, "5.9.2"); fail() } catch (_: IllegalArgumentException) {}
    }

    @Test fun oversizedInputIsRefusedWhileReading() {
        expect<BackupCrypto.OpenError.TooLarge> { BackupCrypto.readBounded(ByteArrayInputStream(ByteArray(2048)), limit = 1024) }
        assertEquals(1024, BackupCrypto.readBounded(ByteArrayInputStream(ByteArray(1024)), limit = 1024).size)
    }
}
