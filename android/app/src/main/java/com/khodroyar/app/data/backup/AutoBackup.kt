package com.khodroyar.app.data.backup

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.khodroyar.app.BuildConfig
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.security.BackupCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Automatic daily backup — the work behind [com.khodroyar.app.notifications.AutoBackupWorker].
 *
 * 5.9.2: written ONLY to the app's private `no_backup/auto-backups` folder and encrypted
 * (AES-256-GCM, per-backup data key wrapped by the non-exportable [DeviceBackupKey]).
 * Up to 5.9.1 this was plaintext JSON in public Download/KhodroYar, readable by other apps.
 * Those older files are never touched silently; Settings shows them as “unencrypted” and
 * offers an explicit delete.
 *
 * Scope (shown in the UI): these copies are for going back to an earlier day on THIS
 * install. They are removed on uninstall and cannot be opened on another phone; moving
 * phones uses the password-protected manual backup.
 *
 * One file per day, `khodroyar-auto-<jalali date>.kyb`; the newest [KEEP] are kept.
 * [AppSettings.autoBackupLastDate] is the dedup guard (unless [run] is forced).
 */
object AutoBackup {

    const val FOLDER = "KhodroYar"
    const val PLACE = "فضای خصوصی و رمزنگاری‌شدهٔ برنامه"
    private const val PREFIX = "khodroyar-auto-"
    private const val KEEP = 14

    fun directory(context: Context) = File(context.noBackupFilesDir, "auto-backups")

    data class Entry(val date: String, val file: File, val sizeBytes: Long)

    /** @return true when a backup exists for today (written now or earlier today). */
    suspend fun run(context: Context, force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val store = SettingsStore.get(context)
        val today = Jalali.todayString()
        if (!force && store.current.autoBackupLastDate == today && list(context).any { it.date == today }) return@withContext true

        // No key → no backup. There is deliberately no plaintext fallback.
        val key = DeviceBackupKey.getOrCreate() ?: return@withContext false
        val sealed = try {
            val json = AppRepository(context.applicationContext).exportBackupJson()
            BackupCrypto.encryptWithKey(json, key, BuildConfig.VERSION_NAME)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext false
        }
        val name = PREFIX + today.replace("/", "-") + "." + EncryptedBackups.EXTENSION
        writePrivateAtomically(directory(context), name, sealed) ?: return@withContext false
        prune(context)
        removeLegacyInternalCopies(context)

        store.update { it.copy(autoBackupLastDate = today, autoBackupLastPlace = PLACE) }
        // A real backup now exists, so the "you haven't backed up lately" reminder is moot.
        store.markBackupDone()
        true
    }

    /**
     * 6.8.0: on the first launch after an app update, take one encrypted backup of the data as it was
     * before anything in the new version could change it (it appears as today's automatic copy in
     * Settings → Backup). Runs once per versionCode, whether or not the daily backup is switched on;
     * a fresh install has nothing to protect and is only marked.
     */
    suspend fun beforeFirstLaunchOfVersion(context: Context): Boolean = withContext(Dispatchers.IO) {
        val store = SettingsStore.get(context)
        val version = BuildConfig.VERSION_CODE
        if (store.preUpgradeBackupVersion >= version) return@withContext false
        val updated = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.lastUpdateTime > info.firstInstallTime
        }.getOrDefault(false)
        val ok = !updated || runCatching { run(context, force = true) }.getOrDefault(false)
        // A failed attempt (e.g. no device key yet) is retried on the next launch.
        if (ok) store.markPreUpgradeBackup(version)
        updated && ok
    }

    fun list(context: Context): List<Entry> =
        directory(context).listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith("." + EncryptedBackups.EXTENSION) }
            .orEmpty()
            .map { Entry(it.name.removePrefix(PREFIX).substringBeforeLast('.').replace("-", "/"), it, it.length()) }
            .sortedByDescending { it.file.name }

    private fun prune(context: Context) {
        runCatching { list(context).drop(KEEP).forEach { it.file.delete() } }
        // Interrupted atomic writes.
        runCatching { directory(context).listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() } }
    }

    /**
     * ≤ 5.9.1 wrote plaintext auto-backup copies into private `files/VehicleManager` on old
     * Android versions. Once an encrypted replacement exists they are deleted; nothing else
     * in that folder is touched.
     */
    private fun removeLegacyInternalCopies(context: Context) {
        runCatching {
            File(context.filesDir, "VehicleManager").listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".json") }
                ?.forEach { it.delete() }
        }
    }

    // ------------------------------------------- legacy plaintext files in Downloads

    /** How many ≤ 5.9.1 plaintext auto-backups this install can still see in Download/KhodroYar. */
    fun legacyDownloadCount(context: Context): Int =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) 0 else runCatching { legacyDownloadIds(context).size }.getOrDefault(0)

    /** Explicit user action only. Deletes just this app's own `khodroyar-auto-*.json` files. */
    fun deleteLegacyDownloads(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        return runCatching {
            legacyDownloadIds(context).sumOf { id ->
                context.contentResolver.delete(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id), null, null)
            }
        }.getOrDefault(0)
    }

    @RequiresApi(29)
    private fun legacyDownloadIds(context: Context): List<Long> {
        val ids = mutableListOf<Long>()
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf("$PREFIX%.json", "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER%"),
            null,
        )?.use { c -> while (c.moveToNext()) ids.add(c.getLong(0)) }
        return ids
    }
}
