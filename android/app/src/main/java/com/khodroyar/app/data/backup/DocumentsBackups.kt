package com.khodroyar.app.data.backup

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File

/**
 * Big round A3: backup files in the phone's public `Documents/KhodroYar/Backups/` folder —
 * plain JSON, no password, no device key (the user's explicit requirement), so they can be copied,
 * opened on another phone or restored after a reinstall.
 *
 *  - Android 10+ (API 29+): written through MediaStore into `Documents/KhodroYar/Backups/`; no storage
 *    permission is needed and the app only ever sees/changes its own files there.
 *  - Android 7–9 (API 24–28): the manifest deliberately declares no storage permission, so the files go to
 *    the app's own external `Documents/KhodroYar/Backups/` folder (`Android/data/com.khodroyar.app/files/…`),
 *    which file managers and USB can still reach. [placeLabel] tells the user which one is in use.
 *
 * The content is exactly [com.khodroyar.app.data.repo.AppRepository.exportBackupJson] — the same complete
 * backup as before, only no longer wrapped in encryption.
 */
object DocumentsBackups {
    const val SUBFOLDER = "KhodroYar/Backups"
    const val MIME = "application/json"

    data class Item(val name: String, val uri: Uri, val sizeBytes: Long)

    /** Where backups land on this phone, as shown in Settings. */
    fun placeLabel(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "Documents/$SUBFOLDER"
        else "Android/data/com.khodroyar.app/files/Documents/$SUBFOLDER"

    @RequiresApi(29)
    private fun relativePath(): String = "${Environment.DIRECTORY_DOCUMENTS}/$SUBFOLDER/"

    private fun legacyDir(context: Context): File? =
        context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.let { File(it, SUBFOLDER) }

    /**
     * Writes [bytes] as [name], replacing an existing file of the same name that this app made.
     * Returns the file's Uri, or null when it could not be written (nothing half-written is left behind
     * for a new file; an existing same-name file is only truncated once the new bytes are ready).
     */
    fun write(context: Context, name: String, bytes: ByteArray): Uri? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) writeMediaStore(context, name, bytes) else writeLegacy(context, name, bytes)
    }.getOrNull()

    @RequiresApi(29)
    private fun writeMediaStore(context: Context, name: String, bytes: ByteArray): Uri? {
        val resolver = context.contentResolver
        val existing = listMediaStore(context) { it == name }.firstOrNull()
        if (existing != null) {
            resolver.openOutputStream(existing.uri, "wt")?.use { it.write(bytes) } ?: return null
            return existing.uri
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath())
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return null
        return try {
            resolver.openOutputStream(uri, "w")?.use { it.write(bytes) } ?: error("no stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun writeLegacy(context: Context, name: String, bytes: ByteArray): Uri? {
        val dir = legacyDir(context) ?: return null
        val file = writePrivateAtomically(dir, name, bytes) ?: return null
        return Uri.fromFile(file)
    }

    /** This app's backup files in the folder whose name passes [accept], newest name first. */
    fun list(context: Context, accept: (String) -> Boolean): List<Item> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) listMediaStore(context, accept)
        else legacyDir(context)?.listFiles { f -> f.isFile && accept(f.name) && !f.name.endsWith(".tmp") }.orEmpty()
            .map { Item(it.name, Uri.fromFile(it), it.length()) }
    }.getOrDefault(emptyList()).sortedByDescending { it.name }

    @RequiresApi(29)
    private fun listMediaStore(context: Context, accept: (String) -> Boolean): List<Item> {
        val items = mutableListOf<Item>()
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
            arrayOf(relativePath()),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (!accept(name)) continue
                items += Item(name, ContentUris.withAppendedId(collection, c.getLong(0)), c.getLong(2))
            }
        }
        return items
    }

    fun delete(context: Context, item: Item): Boolean = runCatching {
        if (item.uri.scheme == "file") File(requireNotNull(item.uri.path)).delete()
        else context.contentResolver.delete(item.uri, null, null) > 0
    }.getOrDefault(false)

    fun read(context: Context, uri: Uri): ByteArray =
        requireNotNull(context.contentResolver.openInputStream(uri)) { "فایل پشتیبان باز نشد" }
            .use { com.khodroyar.app.security.BackupCrypto.readBounded(it) }
}
