package com.khodroyar.app

import android.app.Application
import androidx.work.Configuration
import kotlinx.coroutines.launch
import com.khodroyar.app.notifications.AgentAutomationScheduler
import com.khodroyar.app.notifications.AutoBackupScheduler
import com.khodroyar.app.notifications.TrafficCheckScheduler
import com.khodroyar.app.notifications.AutoServiceScheduler
import com.khodroyar.app.notifications.Notifications
import com.khodroyar.app.notifications.ReminderScheduler

/**
 * Application entry point.
 *
 * The manifest strips WorkManager's startup initializer for a faster cold start, so
 * WorkManager is configured here on demand instead — that pairing (removed initializer
 * + `Configuration.Provider` on the Application) is what makes `WorkManager.getInstance`
 * valid, and it must stay in place.
 *
 * Startup also makes sure the notification channels exist and that the reminder
 * schedule matches the current switches. `ReminderScheduler.sync` is idempotent and
 * uses KEEP, so calling it on every launch can no longer postpone a pending run — see
 * the root-cause note in [ReminderScheduler].
 */
class CarManagerApp : Application(), Configuration.Provider {

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.WARN)
            .build()

    override fun onCreate() {
        super.onCreate()
        // The network gate must know Privacy Mode / per-service switches before any worker or screen runs.
        com.khodroyar.app.core.net.NetworkPolicy.init(this)
        // Reclaim only the retired OCR-model directory from older installs.
        // Source reports, drafts, credentials and service records are untouched.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { java.io.File(noBackupFilesDir, "offline-ocr").deleteRecursively() }
            // 6.5.0: the optional OpenStreetMap map was removed (Neshan only); reclaim its downloaded kit (~1.3 MB)
            // and its tiny preference file. Nothing else is touched; a no-op on installs that never had it.
            runCatching { java.io.File(filesDir, "map-runtime").deleteRecursively() }
            runCatching { deleteSharedPreferences("khodroyar_map_runtime") }
            // Stale share/export staging copies (backups, reports, camera) never linger in cache.
            runCatching { com.khodroyar.app.data.backup.BackupFiles.cleanStaleExports(this@CarManagerApp) }
            // 7.2.0: online AI providers and the online OCR were removed; delete their stored keys, catalogue/usage state,
            // scheduled catalogue job and online-OCR company-report drafts exactly once. Records are not touched.
            runCatching { com.khodroyar.app.ai.RetiredAiCredentials.purge(this@CarManagerApp) }
        }
        Notifications.ensureChannels(this)
        runCatching { ReminderScheduler.sync(this) }
        runCatching { AutoServiceScheduler.sync(this) }
        runCatching { AutoBackupScheduler.sync(this) }
        runCatching { TrafficCheckScheduler.sync(this) }
        runCatching { AgentAutomationScheduler.sync(this) }
    }
}
