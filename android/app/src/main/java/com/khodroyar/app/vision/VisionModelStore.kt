package com.khodroyar.app.vision

import android.content.Context
import android.os.StatFs
import java.io.File

/**
 * Where the downloaded model lives: app-private `files/vision-models/<MODEL_VERSION>/`.
 * A file is only "ready" after its size and SHA-256 matched and it was renamed from `<name>.part`;
 * a `.part` file is never handed to the runtime. A small `verified` marker records which files passed.
 * Deleting the model removes only this folder — no app data, settings or records are touched.
 */
class VisionModelStore(private val root: File) {
    constructor(context: Context) : this(File(context.filesDir, "vision-models"))

    val dir: File get() = File(root, VisionModelManifest.MODEL_VERSION)
    fun file(f: VisionModelManifest.ModelFile) = File(dir, f.name)
    fun part(f: VisionModelManifest.ModelFile) = File(dir, f.name + ".part")
    private val marker get() = File(dir, "verified")

    /** Names whose hash was verified at the end of the download. */
    fun verifiedNames(): Set<String> = runCatching { marker.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet() }.getOrDefault(emptySet())

    fun markVerified(f: VisionModelManifest.ModelFile) {
        dir.mkdirs()
        val names = verifiedNames() + f.name
        val tmp = File(dir, "verified.tmp")
        tmp.writeText(names.sorted().joinToString("\n"))
        check(tmp.renameTo(marker) || (marker.delete() && tmp.renameTo(marker))) { "marker" }
    }

    /** Ready = every file present with the exact size and recorded as hash-verified. */
    fun isReady(f: VisionModelManifest.ModelFile): Boolean = file(f).let { it.isFile && it.length() == f.bytes } && f.name in verifiedNames()
    fun allReady(): Boolean = VisionModelManifest.files.all { isReady(it) }

    /** Bytes already on disk (complete + partial) — what a resumed download does not fetch again. */
    fun bytesPresent(): Long = VisionModelManifest.files.sumOf { f ->
        if (isReady(f)) f.bytes else part(f).takeIf { it.isFile }?.length()?.coerceAtMost(f.bytes) ?: 0L
    }

    fun bytesMissing(): Long = (VisionModelManifest.totalBytes - bytesPresent()).coerceAtLeast(0)

    fun freeBytes(): Long = runCatching { root.mkdirs(); StatFs(root.absolutePath).availableBytes }.getOrDefault(0L)

    /** Removes the model files (and any older model version). Never touches anything outside [root]. */
    fun delete(): Boolean {
        val ok = root.deleteRecursively()
        root.mkdirs()
        return ok
    }

    /** Removes folders of older model versions left by an update. */
    fun pruneOldVersions() {
        root.listFiles()?.filter { it.isDirectory && it.name != VisionModelManifest.MODEL_VERSION }?.forEach { it.deleteRecursively() }
    }

    fun sizeOnDisk(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}

/** Space check before a download (pure; unit-tested). */
object VisionSpace {
    data class Verdict(val ok: Boolean, val needBytes: Long, val freeBytes: Long)

    fun check(missingBytes: Long, freeBytes: Long, spare: Long = VisionModelManifest.SPARE_BYTES): Verdict {
        val need = missingBytes + spare
        return Verdict(freeBytes >= need, need, freeBytes)
    }
}
