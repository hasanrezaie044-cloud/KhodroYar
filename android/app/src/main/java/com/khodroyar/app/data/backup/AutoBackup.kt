package com.khodroyar.app.data.backup

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import android.net.Uri
import com.khodroyar.app.BuildConfig
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.data.repo.AppRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Automatic daily backup — the work behind [com.khodroyar.app.notifications.AutoBackupWorker].
 *
 * Big round A3 (user requirement): written as **plain JSON, without a password or device key**, into the
 * public `Documents/KhodroYar/Backups/` folder (see [DocumentsBackups] for Android 7–9). The content is the
 * complete [AppRepository.exportBackupJson] — nothing was dropped when encryption was removed.
 *
 * Earlier versions (5.9.2–6.9.2) kept device-key-encrypted `.kyb` copies in the private
 * `no_backup/auto-backups` folder; those are left in place and still listed for restore ([Entry.encrypted]).
 *
 * One file per day, `khodroyar-auto-<jalali date>.json`; the newest [KEEP] are kept.
 * [AppSettings.autoBackupLastDate] is the dedup guard (unless [run] is forced).
 */
object AutoBackup {

    const val FOLDER = "KhodroYar"
    val PLACE: String get() = DocumentsBackups.placeLabel()
    private const val PREFIX = "khodroyar-auto-"
    private const val KEEP = 14

    /** ≤ 6.9.2 encrypted private copies (read-only now: listed for restore, never written). */
    fun directory(context: Context) = File(context.noBackupFilesDir, "auto-backups")

    /** One restorable daily copy: a plain JSON in Documents, or an older encrypted private `.kyb`. */
    data class Entry(val date: String, val name: String, val uri: Uri, val sizeBytes: Long, val encrypted: Boolean)

    private fun isDaily(name: String) = name.startsWith(PREFIX) && name.endsWith(".json")
    private fun dateOf(name: String) = name.removePrefix(PREFIX).substringBeforeLast('.').replace("-", "/")

    /** @return true when a backup exists for today (written now or earlier today). */
    suspend fun run(context: Context, force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val store = SettingsStore.get(context)
        val today = Jalali.todayString()
        if (!force && store.current.autoBackupLastDate == today && list(context).any { it.date == today && !it.encrypted }) return@withContext true

        val bytes = try {
            AppRepository(context.applicationContext).exportBackupJson().toByteArray(Charsets.UTF_8)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext false
        }
        val name = PREFIX + today.replace("/", "-") + ".json"
        DocumentsBackups.write(context, name, bytes) ?: return@withContext false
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

    fun list(context: Context): List<Entry> {
        val plain = DocumentsBackups.list(context, ::isDaily)
            .map { Entry(dateOf(it.name), it.name, it.uri, it.sizeBytes, encrypted = false) }
        val encrypted = runCatching {
            directory(context).listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith("." + EncryptedBackups.EXTENSION) }
                .orEmpty()
                .map { Entry(dateOf(it.name), it.name, Uri.fromFile(it), it.length(), encrypted = true) }
        }.getOrDefault(emptyList())
        return (plain + encrypted).sortedWith(compareByDescending<Entry> { it.date }.thenBy { it.encrypted })
    }

    private fun prune(context: Context) {
        runCatching { DocumentsBackups.list(context, ::isDaily).drop(KEEP).forEach { DocumentsBackups.delete(context, it) } }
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
