package com.khodroyar.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialMigrationTest {
    private class FakeSlot(var value: String? = null, val writable: Boolean = true, val corruptOnWrite: Boolean = false) : SecretSlot {
        override fun get() = value
        override fun put(value: String): Boolean {
            if (!writable) return false
            this.value = if (corruptOnWrite) value.reversed() else value
            return true
        }
        override fun remove(): Boolean { value = null; return true }
    }

    @Test fun plaintextMovesIntoSecureStorageAndIsRemoved() {
        val slot = FakeSlot(); var removed = false
        assertEquals("neshan-key-12345", CredentialMigration.migrate("  neshan-key-12345 ", slot) { removed = true; true })
        assertEquals("neshan-key-12345", slot.value); assertTrue(removed)
    }

    @Test fun unusableKeystoreKeepsTheLegacyValue() {
        var removed = false
        assertEquals("legacy-key-123", CredentialMigration.migrate("legacy-key-123", FakeSlot(writable = false)) { removed = true; true })
        assertFalse("plaintext must stay when the encrypted copy could not be written", removed)
    }

    @Test fun unverifiedWriteKeepsTheLegacyValue() {
        var removed = false
        CredentialMigration.migrate("legacy-key-123", FakeSlot(corruptOnWrite = true)) { removed = true; true }
        assertFalse(removed)
    }

    @Test fun interruptedMigrationPrefersTheNewerSecureValue() {
        val slot = FakeSlot("newer-secure-key"); var removed = false
        assertEquals("newer-secure-key", CredentialMigration.migrate("old-plaintext-key", slot) { removed = true; true })
        assertTrue(removed); assertEquals("newer-secure-key", slot.value)
    }

    @Test fun nothingToMigrate() {
        assertEquals("", CredentialMigration.migrate(null, FakeSlot()) { true })
        assertEquals("kept", CredentialMigration.migrate("   ", FakeSlot("kept")) { true })
    }

    @Test fun neshanKeyNormalisation() {
        assertEquals("service.abc123", NeshanApiKey.normalize("  service.abc123\n"))
        assertNull(NeshanApiKey.normalize("short"))
        assertNull(NeshanApiKey.normalize("has space inside"))
        assertNull(NeshanApiKey.normalize(null))
    }
}
