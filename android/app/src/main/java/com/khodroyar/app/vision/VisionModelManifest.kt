package com.khodroyar.app.vision

/**
 * Big round PART B — «گزارش‌خوان هوشمند آفلاین».
 *
 * The exact files the reader may download, pinned to one commit of the official Qwen repository and checked
 * byte-for-byte (size + SHA-256) before they are ever marked ready. Nothing here is bundled in the APK.
 * The model and the native runtime are versioned separately: a new runtime does not force a re-download,
 * and a new model version lives in its own folder.
 */
object VisionModelManifest {
    /** Model family shown to the user and stored next to the files. Licence: Apache-2.0 (base + GGUF repos). */
    const val MODEL_NAME = "Qwen3-VL-2B-Instruct"
    const val LICENSE = "Apache-2.0"
    const val REPOSITORY = "Qwen/Qwen3-VL-2B-Instruct-GGUF"
    /** Commit of [REPOSITORY] the hashes below were read from. */
    const val REVISION = "52d6c8ffea26cc873ac5ad116f8631268d7eb503"
    /** Folder name of this model version; bump together with any file change. */
    const val MODEL_VERSION = "qwen3vl-2b-q4km-52d6c8f"
    /** The llama.cpp tag compiled into libkyvision (must match CMakeLists.txt KY_LLAMA_TAG). */
    const val RUNTIME_VERSION = "llama.cpp-b13812"

    enum class Role { LANGUAGE_MODEL, VISION_PROJECTOR }

    data class ModelFile(val role: Role, val name: String, val bytes: Long, val sha256: String) {
        val url: String get() = "https://huggingface.co/$REPOSITORY/resolve/$REVISION/$name"
    }

    val files: List<ModelFile> = listOf(
        ModelFile(Role.LANGUAGE_MODEL, "Qwen3VL-2B-Instruct-Q4_K_M.gguf", 1_107_409_952L,
            "089d75c52f4b7ffc56ba998ffc50aae89fcafc755f9e7208aacca281dca6c2ae"),
        ModelFile(Role.VISION_PROJECTOR, "mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf", 445_053_216L,
            "f9a68fabba69c3b81e153367b2c7521030b0fa8bb0de400c9599c8e6725f9c82"),
    )

    val totalBytes: Long get() = files.sumOf { it.bytes }

    /** Free space kept on top of the download so the phone is never filled to the last byte. */
    const val SPARE_BYTES = 300L * 1024 * 1024

    /** Hosts the download may be redirected to (Hugging Face storage/CDN). Integrity comes from the SHA-256. */
    fun trustedHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "huggingface.co" || h.endsWith(".huggingface.co") || h == "hf.co" || h.endsWith(".hf.co")
    }
}
