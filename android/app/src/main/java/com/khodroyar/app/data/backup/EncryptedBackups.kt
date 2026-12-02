package com.khodroyar.app.data.backup

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.khodroyar.app.BuildConfig
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.security.BackupCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Non-exportable Android Keystore key that wraps the per-backup data keys of the
 * automatic backups. It never leaves the secure hardware/OS keystore, is not part of any
 * backup, and is lost with the app — which is exactly the documented scope of auto-backups.
 */
object DeviceBackupKey {
    const val ALIAS = "khodroyar_auto_backup_v1"
    private const val STORE = "AndroidKeyStore"

    fun existing(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        ks.getKey(ALIAS, null) as? SecretKey
    }.getOrNull()

    fun getOrCreate(): SecretKey? = existing() ?: runCatching {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        generator.generateKey()
    }.getOrNull()
}

/** Password-protected manual backups and opening of every supported backup kind. */
object EncryptedBackups {
    const val MIME = "application/octet-stream"
    const val EXTENSION = "kyb"

    fun suggestedFileName(): String =
        "khodroyar-backup-${Jalali.todayString().replace("/", "-")}-${System.currentTimeMillis()}.$EXTENSION"

    class Created(val file: File, val omitted: Int, val iterations: Int)

    /**
     * Builds the complete backup (records, settings, assistant data, attachments embedded)
     * and encrypts it with [password]. The password array is wiped by the caller.
     */
    suspend fun createWithPassword(context: Context, repository: AppRepository, password: CharArray): Created {
        val json = repository.exportBackupJson()
        return withContext(Dispatchers.Default) {
            val omitted = BackupAttachmentCodec.omittedAttachmentCount(json) + AssistantBackup.missingImageCount(json)
            val iterations = BackupCrypto.calibrateIterations()
            val sealed = BackupCrypto.encryptWithPassword(json, password, iterations, BuildConfig.VERSION_NAME)
            val file = withContext(Dispatchers.IO) { BackupFiles.writeExportFile(context, sealed, suggestedFileName()) }
            Created(file, omitted, iterations)
        }
    }

    /** What the picked file is; reading is bounded so a huge file cannot exhaust memory. */
    class Picked(val bytes: ByteArray, val kind: BackupCrypto.Kind)

    suspend fun read(context: Context, uri: Uri): Picked = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { BackupCrypto.readBounded(it) }
            ?: throw IllegalStateException("خواندن فایل انجام نشد")
        if (bytes.isEmpty()) throw BackupCrypto.OpenError.Incomplete()
        Picked(bytes, BackupCrypto.kind(bytes))
    }

    suspend fun openWithPassword(bytes: ByteArray, password: CharArray): BackupCrypto.Opened =
        withContext(Dispatchers.Default) { BackupCrypto.decryptWithPassword(bytes, password) }

    suspend fun openWithDeviceKey(bytes: ByteArray): BackupCrypto.Opened =
        withContext(Dispatchers.Default) { BackupCrypto.decryptWithKey(bytes, DeviceBackupKey.existing()) }

    /** Legacy (≤ 5.9.1) plaintext JSON, accepted only after the user sees the “unencrypted” label. */
    fun legacyText(bytes: ByteArray): String {
        var text = String(bytes, Charsets.UTF_8)
        if (text.startsWith("\uFEFF")) text = text.substring(1)
        return text
    }
}

/** Atomic private file write used by auto-backups (never shared, never in FileProvider paths). */
internal fun writePrivateAtomically(directory: File, name: String, bytes: ByteArray): File? = try {
    check(directory.isDirectory || directory.mkdirs())
    val temporary = File(directory, ".$name.${UUID.randomUUID()}.tmp")
    val target = File(directory, name)
    try {
        FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
        if (target.exists()) target.delete()
        check(temporary.renameTo(target))
        target
    } finally { temporary.delete() }
} catch (_: Exception) { null }
