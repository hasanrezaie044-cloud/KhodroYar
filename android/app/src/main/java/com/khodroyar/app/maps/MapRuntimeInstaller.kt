package com.khodroyar.app.maps

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.khodroyar.app.core.net.NetworkBlockedException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * One pinned file of the optional map library: exact size and SHA-256 compiled into the APK, and the mirrors it may
 * come from (tried in order). The hash — not the host — decides whether a file is used.
 */
data class RuntimeFile(val name: String, val urls: List<String>, val bytes: Long, val sha256: String)

/**
 * The optional map (6.3.0, free and key-less): MapLibre GL JS 5.24.1 (BSD-3-Clause) renders the free OpenFreeMap
 * tiles (OpenStreetMap data), plus Mapbox's RTL text plugin 0.3.0 (BSD-2-Clause) so Persian labels are shaped
 * and joined correctly.
 *
 * None of it is in the APK. After the user's explicit consent the three files are downloaded once from an npm CDN
 * (jsDelivr, else unpkg), checked against the sizes and SHA-256 hashes below, and stored in app-private storage.
 * It is JavaScript that runs only inside the WebView sandbox — no native library, no dex, no JavaScript bridge.
 */
object MapRuntimeSpec {
    /** Directory name under `filesDir/map-runtime`; a different value means a different, re-verified install. */
    const val VERSION = "maplibre-5.24.1"
    const val MAPLIBRE_VERSION = "5.24.1"
    const val RTL_VERSION = "0.3.0"
    const val LICENSE = "BSD-3-Clause · BSD-2-Clause"
    const val SOURCE_HOST = "cdn.jsdelivr.net / unpkg.com"
    const val JS = "maplibre-gl.js"
    const val CSS = "maplibre-gl.css"
    const val RTL = "mapbox-gl-rtl-text.js"
    /** Hard cap per file; anything larger is rejected while streaming. */
    const val MAX_FILE_BYTES = 3_000_000L

    private fun mirrors(pkg: String, path: String) = listOf("https://cdn.jsdelivr.net/npm/$pkg/$path", "https://unpkg.com/$pkg/$path")

    val FILES = listOf(
        RuntimeFile(JS, mirrors("maplibre-gl@$MAPLIBRE_VERSION", "dist/$JS"), 1_058_059L,
            "a9c9e2aa36d4d5b63b131f27c1272f1a28883eeecc0eddd1e0dbfae4033bc7c9"),
        RuntimeFile(CSS, mirrors("maplibre-gl@$MAPLIBRE_VERSION", "dist/$CSS"), 70_024L,
            "ab1e70d59ec40465bae7e7030da2f3ccf28133fd502e62bd598eefbadfd7a732"),
        RuntimeFile(RTL, mirrors("@mapbox/mapbox-gl-rtl-text@$RTL_VERSION", "dist/$RTL"), 147_947L,
            "d1c69035295613baaf83fe23fd9266b0eaed7e5e472e9632b0b5438afc3f589e"),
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
 * Download, verification, reuse and removal of the map library under [root] (`filesDir/map-runtime`).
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

    /** Deletes kits of other versions (e.g. the 6.3.0 Neshan SDK after the switch to the free map). Not while downloading. */
    fun pruneOtherVersions(): Int =
        root.listFiles()?.filter { it.isDirectory && it != dir && it != tmp }?.count { it.deleteRecursively() } ?: 0

    suspend fun install(source: RuntimeSource, progress: (done: Long, total: Long) -> Unit = { _, _ -> }): InstallResult {
        var done = 0L
        val total = totalBytes
        var ok = false
        try {
            tmp.deleteRecursively()
            if (!tmp.mkdirs()) throw IOException("map runtime staging directory")
            for (spec in files) {
                var outcome: InstallResult? = null
                val before = done
                for (url in spec.urls) {
                    outcome = try {
                        fetchOne(source, url, spec) { n -> done += n; progress(done, total) }
                    } catch (e: NetworkBlockedException) {
                        throw e
                    } catch (e: IOException) {
                        InstallResult.HTTP_ERROR
                    }
                    if (outcome == InstallResult.INSTALLED) break
                    // This mirror failed: forget its bytes and try the next one.
                    File(tmp, spec.name).delete()
                    done = before
                    progress(done, total)
                }
                if (outcome != InstallResult.INSTALLED) return outcome ?: InstallResult.HTTP_ERROR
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

    /**
     * Streams one file from one mirror into `tmp` with the size cap and an on-the-fly SHA-256.
     * [INSTALLED] here means only "this file matches its pin".
     */
    private suspend fun fetchOne(source: RuntimeSource, url: String, spec: RuntimeFile, onBytes: (Int) -> Unit): InstallResult =
        source.open(url).use { response ->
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
                    onBytes(n)
                }
            }
            if (size != spec.bytes || hex(digest.digest()) != spec.sha256) InstallResult.HASH_MISMATCH else InstallResult.INSTALLED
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
