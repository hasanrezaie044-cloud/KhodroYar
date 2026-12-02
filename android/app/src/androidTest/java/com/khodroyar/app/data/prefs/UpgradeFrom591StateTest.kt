package com.khodroyar.app.data.prefs

import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.khodroyar.app.core.net.NetPolicyState
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.data.backup.AutoBackup
import com.khodroyar.app.security.KeystoreSecretSlot
import com.khodroyar.app.security.NeshanApiKey
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What a phone that ran 5.9.1 has on disk, and what 5.9.2 must do with it on first start.
 * (The real APK-over-APK update is verified by the signed release smoke.)
 */
@RunWith(AndroidJUnit4::class)
class UpgradeFrom591StateTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs get() = context.getSharedPreferences("car_manager_settings", Context.MODE_PRIVATE)
    private val secret get() = KeystoreSecretSlot(context, NeshanApiKey.FILE)
    private val store get() = SettingsStore.get(context)
    private val legacyDir get() = File(context.filesDir, "VehicleManager")

    @Before fun guard() {
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Disposable emulator only." }
    }

    @After fun cleanup(): Unit = runBlocking {
        prefs.edit().remove("neshanApiKey").commit()
        secret.remove()
        store.reloadFromDisk()
        store.update { AppSettings() }
        File(legacyDir, "khodroyar-auto-1405-08-20.json").delete()
        AutoBackup.directory(context).deleteRecursively()
    }

    @Test fun plaintextNeshanKeyFrom591MovesToKeystoreAndLeavesNoPlaintext() {
        secret.remove()
        assertTrue(prefs.edit().putString("neshanApiKey", LEGACY_KEY).commit()) // exactly how 5.9.1 stored it
        store.reloadFromDisk()

        assertEquals("the user keeps a working key after the update", LEGACY_KEY, store.current.neshanApiKey)
        assertFalse("plaintext copy must be gone", prefs.contains("neshanApiKey"))
        assertEquals(LEGACY_KEY, secret.get())
        val sharedPrefs = File(context.applicationInfo.dataDir, "shared_prefs")
        sharedPrefs.listFiles().orEmpty().filter { it.extension == "xml" }.forEach {
            assertFalse("${it.name} contains the key in readable form", it.readText().contains(LEGACY_KEY))
        }

        store.reloadFromDisk() // second start: idempotent
        assertEquals(LEGACY_KEY, store.current.neshanApiKey)
        assertTrue(store.clearNeshanKey())
        store.reloadFromDisk()
        assertEquals("", store.current.neshanApiKey)
    }

    @Test fun networkDefaultsAfterUpdateKeepEveryFeatureWorking() {
        // No policy prefs exist on a 5.9.1 phone: Privacy Mode off, every service enabled.
        val fresh = NetPolicyState()
        assertFalse(fresh.privacyMode)
        NetService.entries.forEach { assertTrue("${it.id} must stay usable after updating", fresh.allows(it)) }
    }

    @Test fun firstEncryptedAutoBackupRemovesThe591PlaintextInternalCopies() = runBlocking {
        legacyDir.mkdirs()
        val old = File(legacyDir, "khodroyar-auto-1405-08-20.json").apply { writeText("{\"services\":[]}") }
        assertTrue(AutoBackup.run(context, force = true))
        assertFalse("5.9.1 plaintext copy in app storage must be removed once an encrypted one exists", old.exists())
        assertTrue(AutoBackup.list(context).isNotEmpty())
    }

    private companion object { const val LEGACY_KEY = "LEGACY-591-NESHAN-KEY-NOT-REAL" }
}
