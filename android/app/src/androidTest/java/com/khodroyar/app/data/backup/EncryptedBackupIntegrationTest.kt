package com.khodroyar.app.data.backup

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.khodroyar.app.data.db.AppDatabase
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.security.BackupCrypto
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 5.9.2 emulator integration with the real Android Keystore, Room and file system:
 * password backups (for moving phones) and device-key auto-backups (same phone).
 */
@RunWith(AndroidJUnit4::class)
class EncryptedBackupIntegrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val db get() = AppDatabase.get(context)
    private val settings get() = SettingsStore.get(context)
    private lateinit var repository: AppRepository
    private val created = mutableListOf<File>()
    private var initialized = false

    @Before fun reset(): Unit = runBlocking {
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) {
            "This integration test clears only its disposable emulator database."
        }
        repository = AppRepository(context)
        db.clearAllTables()
        AutoBackup.directory(context).deleteRecursively()
        settings.update { AppSettings(vehicleCurrentKm = 54321.0, neshanApiKey = NESHAN_KEY) }
        db.services().insertAll(listOf(service()))
        initialized = true
    }

    @After fun cleanup(): Unit = runBlocking {
        if (!initialized) return@runBlocking
        db.clearAllTables()
        created.forEach { it.delete() }
        AutoBackup.directory(context).deleteRecursively()
        settings.update { AppSettings() }
    }

    private fun service() = ServiceEntity(
        id = "encrypted-backup-service", date = "1405/08/25", type = "day", carType = "soren", km = 42.0,
        hours = 3.0, workHours = 3.0, startTime = "08:00", endTime = "11:00", origin = ORIGIN, destination = "مبارکه",
        passengers = "۲ نفر", requestNumber = "REQ-77", tollCount = 0, missionFood = 0.0, missionToll = 0.0,
        missionFine = 0.0, income = 2_500_000, timestamp = "2026-11-16T08:00:00Z",
    )

    private fun assertOpaque(bytes: ByteArray) {
        val latin = String(bytes, Charsets.ISO_8859_1)
        for (needle in listOf(ORIGIN, "REQ-77", "encrypted-backup-service", NESHAN_KEY, "\"services\"", PASSWORD)) {
            assertFalse("'$needle' readable inside the encrypted backup", latin.contains(String(needle.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)))
        }
    }

    private suspend fun assertRestores(json: String) {
        assertFalse("credentials are device-only and never exported", json.contains(NESHAN_KEY))
        db.clearAllTables()
        assertTrue(repository.previewBackup(json).valid)
        val result = repository.restoreBackup(json)
        assertTrue(result.exceptionOrNull()?.message ?: "restore failed", result.isSuccess)
        val restored = db.services().allOnce().single()
        assertEquals(ORIGIN, restored.origin); assertEquals("REQ-77", restored.requestNumber); assertEquals(2_500_000L, restored.income)
        assertEquals(54321.0, settings.current.vehicleCurrentKm, 0.0)
        assertEquals(NESHAN_KEY, settings.current.neshanApiKey)
    }

    @Test fun passwordBackupIsOpaqueRejectsWrongPasswordAndRestoresCompletely() = runBlocking {
        val backup = EncryptedBackups.createWithPassword(context, repository, PASSWORD.toCharArray())
        created += backup.file
        assertTrue(backup.iterations >= BackupCrypto.MIN_ITERATIONS)
        assertTrue("export must stay in app cache until the user picks a place", backup.file.canonicalPath.startsWith(context.cacheDir.canonicalPath))
        val bytes = backup.file.readBytes()
        assertEquals(BackupCrypto.Kind.ENCRYPTED_PASSWORD, BackupCrypto.kind(bytes))
        assertOpaque(bytes)
        try { EncryptedBackups.openWithPassword(bytes, "not-the-password".toCharArray()); fail("wrong password accepted") }
        catch (_: BackupCrypto.OpenError.WrongPassword) {}
        // Same password typed on a keyboard with Arabic letters / Persian digits still opens it.
        val opened = EncryptedBackups.openWithPassword(bytes, PASSWORD.replace('ک', 'ك').replace("1405", "۱۴۰۵").toCharArray())
        assertTrue(JSONObject(opened.json).has("services"))
        assertRestores(opened.json)
    }

    @Test fun tamperedOrTruncatedBackupChangesNothing() = runBlocking {
        val backup = EncryptedBackups.createWithPassword(context, repository, PASSWORD.toCharArray())
        created += backup.file
        val bytes = backup.file.readBytes()
        db.clearAllTables()
        db.services().insertAll(listOf(service().copy(id = "stay-put", origin = "بدون تغییر")))
        val flipped = bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x40).toByte() }
        try { EncryptedBackups.openWithPassword(flipped, PASSWORD.toCharArray()); fail("tampered backup opened") }
        catch (_: BackupCrypto.OpenError) { /* any authenticated rejection; nothing was parsed or written */ }
        try { EncryptedBackups.openWithPassword(bytes.copyOf(bytes.size - 100), PASSWORD.toCharArray()); fail("truncated backup opened") }
        catch (_: BackupCrypto.OpenError) {}
        assertEquals("stay-put", db.services().allOnce().single().id)
    }

    /**
     * Big round A3: the daily backup is the complete export as plain JSON (no password, no device key) in
     * Documents/KhodroYar/Backups, never in Download; a second run the same day does not duplicate it.
     */
    @Test fun autoBackupIsPlainCompleteJsonInDocumentsKhodroYarBackups() = runBlocking {
        val downloadsBefore = AutoBackup.legacyDownloadCount(context)
        try {
            assertTrue("auto-backup must succeed", AutoBackup.run(context, force = true))
            val entry = AutoBackup.list(context).first { !it.encrypted }
            assertTrue(entry.name.startsWith("khodroyar-auto-") && entry.name.endsWith(".json"))
            if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.query(entry.uri, arrayOf(android.provider.MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)!!.use {
                    assertTrue(it.moveToFirst())
                    assertEquals("Documents/KhodroYar/Backups/", it.getString(0))
                }
            }
            assertEquals(downloadsBefore, AutoBackup.legacyDownloadCount(context))
            val bytes = DocumentsBackups.read(context, entry.uri)
            assertEquals(BackupCrypto.Kind.LEGACY_PLAINTEXT, BackupCrypto.kind(bytes))
            val json = String(bytes, Charsets.UTF_8)
            assertTrue("readable without any password", json.contains(ORIGIN) && json.contains("REQ-77"))
            assertRestores(json)
            assertTrue(AutoBackup.run(context))
            assertEquals(1, AutoBackup.list(context).count { !it.encrypted })
        } finally {
            DocumentsBackups.list(context) { it.startsWith("khodroyar-auto-") }.forEach { DocumentsBackups.delete(context, it) }
        }
    }

    private companion object {
        const val PASSWORD = "کلید-پشتیبان-1405"
        const val ORIGIN = "اصفهان، خیابان آزمایشی"
        const val NESHAN_KEY = "TEST-NESHAN-KEY-ENCRYPTED-BACKUP"
    }
}
