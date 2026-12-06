package com.khodroyar.app.maps

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** One pinned file of the optional map kit: exact URL, exact size and SHA-256 compiled into the APK. */
data class RuntimeFile(val name: String, val url: String, val bytes: Long, val sha256: String)

/**
 * The optional traffic-map component (round 9, option هـ): Neshan's official web map kit
 * `@neshan-maps-platform/maplibre-sdk` 6.16.0 (ISC; bundles MapLibre GL JS, BSD-3-Clause).
 *
 * It is NOT in the APK. After the user's explicit consent it is downloaded once from Neshan's CDN, checked against
 * the sizes and SHA-256 hashes below, and stored in app-private storage. It is JavaScript that runs only inside the
 * WebView sandbox — no native library, no dex, no APK install, no JavaScript bridge to the app.
 */
object MapRuntimeSpec {
    const val VERSION = "6.16.0"
    const val LICENSE = "ISC"
    const val SOURCE_HOST = "static.neshan.org"
    private const val BASE = "https://static.neshan.org/sdk/maplibre/$VERSION/"
    const val JS = "neshan-maplibre-sdk.umd.js"
    const val CSS = "neshan-maplibre-sdk.css"
    /** Hard cap per file; anything larger is rejected while streaming. */
    const val MAX_FILE_BYTES = 3_000_000L

    val FILES = listOf(
        RuntimeFile(JS, BASE + JS, 1_638_507L, "fbb18cd68752a1113d2803365ce1b1c61763b10616a66a55a07ac1ca7bdb5137"),
        RuntimeFile(CSS, BASE + CSS, 71_351L, "89ee42c38acdf1b6db70b5bb9e3e6caed0c83344ddd74106614d887ace7a946d"),
    )
    val TOTAL_BYTES: Long = FILES.sumOf { it.bytes }
}

enum class InstallResult { INSTALLED, HASH_MISMATCH, TOO_LARGE, HTTP_ERROR }

/** A response body to stream; [status] is the HTTP status (200 expected). */
class RuntimeResponse(val status: Int, val input: InputStream?, private val onClose: () -> Unit = {}) : AutoCloseable {
    override fun close() { runCatching { input?.close() }; onClose() }
}

fun interface RuntimeSource { fun open(url: String): RuntimeResponse }

/**
 * Download, verification, reuse and removal of the kit under [root] (`filesDir/map-runtime`).
 *
 * - Files are streamed into `root/tmp` with a size cap and an on-the-fly SHA-256.
 * - Only when EVERY file matches its pinned size and hash is `tmp` renamed into `root/<version>` (one atomic
 *   directory rename); otherwise `tmp` is deleted and nothing is used.
 * - Cancellation (coroutine cancel) and any error delete `tmp`; a previously installed copy is never damaged.
 * - [verifiedBytes] re-hashes on every map open, so a file changed on disk is never served to the WebView.
 */
class MapRuntimeInstaller(
    private val root: File,
    private val files: List<RuntimeFile> = MapRuntimeSpec.FILES,
    version: String = MapRuntimeSpec.VERSION,
) {
    val dir = File(root, version)
    private val tmp = File(root, "tmp")
    val totalBytes: Long get() = files.sumOf { it.bytes }

    /** Cheap presence check (sizes only); hashes are checked by [verifyAll] / [verifiedBytes]. */
    fun installed(): Boolean = files.all { File(dir, it.name).let { f -> f.isFile && f.length() == it.bytes } }

    fun installedAt(): Long? = File(dir, files.first().name).takeIf { installed() }?.lastModified()

    /** Bytes of [name] only if size and SHA-256 still match the pin; a mismatch removes the installed copy. */
    fun verifiedBytes(name: String): ByteArray? {
        val spec = files.firstOrNull { it.name == name } ?: return null
        val file = File(dir, spec.name)
        if (!file.isFile || file.length() != spec.bytes) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (sha256(bytes) != spec.sha256) { remove(); return null }
        return bytes
    }

    fun verifyAll(): Boolean = installed() && files.all { verifiedBytes(it.name) != null }

    suspend fun install(source: RuntimeSource, progress: (done: Long, total: Long) -> Unit = { _, _ -> }): InstallResult {
        var done = 0L
        val total = totalBytes
        var ok = false
        try {
            tmp.deleteRecursively()
            if (!tmp.mkdirs()) throw IOException("map runtime staging directory")
            for (spec in files) {
                val result = source.open(spec.url).use { response ->
                    val input = response.input
                    if (response.status != 200 || input == null) return InstallResult.HTTP_ERROR
                    val digest = MessageDigest.getInstance("SHA-256")
                    var size = 0L
                    File(tmp, spec.name).outputStream().use { out ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            size += n
                            if (size > MapRuntimeSpec.MAX_FILE_BYTES || size > spec.bytes) return InstallResult.TOO_LARGE
                            digest.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                            done += n
                            progress(done, total)
                        }
                    }
                    if (size != spec.bytes || hex(digest.digest()) != spec.sha256) InstallResult.HASH_MISMATCH else null
                }
                if (result != null) return result
            }
            currentCoroutineContext().ensureActive()
            dir.deleteRecursively()
            if (!tmp.renameTo(dir)) throw IOException("map runtime rename")
            // Older kit versions are never reused; reclaim their space.
            root.listFiles()?.filter { it.isDirectory && it != dir && it != tmp }?.forEach { it.deleteRecursively() }
            ok = true
            return InstallResult.INSTALLED
        } finally {
            if (!ok) tmp.deleteRecursively()
        }
    }

    /** «حذف نقشه»: deletes the kit (and any staging copy). Routes, alerts and keys are not touched. */
    fun remove(): Boolean {
        root.listFiles()?.forEach { it.deleteRecursively() }
        return !installed()
    }

    fun usedBytes(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    }
}
