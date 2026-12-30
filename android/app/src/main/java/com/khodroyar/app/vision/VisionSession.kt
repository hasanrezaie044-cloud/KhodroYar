package com.khodroyar.app.vision

import android.app.ActivityManager
import android.content.Context
import java.io.Closeable

/**
 * One loaded model. Opened only when the user starts reading, closed as soon as the page is done or the
 * screen is left — the ~2 GB it occupies is never kept around. Low memory is detected up front and turned
 * into a readable message; native failures come back as error codes, not crashes.
 */
class VisionSession private constructor(private var handle: Long) : Closeable {

    data class Output(val ok: Boolean, val error: String, val text: String, val pieces: List<String>, val probs: FloatArray,
        val encodeMs: Long, val generateMs: Long, val promptTokens: Int) {
        val tokenMap: VisionOutputParser.TokenMap get() = VisionOutputParser.TokenMap(pieces, probs)
    }

    class OpenException(val userMessage: String) : Exception(userMessage)

    fun run(rgb: ByteArray, w: Int, h: Int, system: String, prompt: String, maxTokens: Int,
        onToken: (String) -> Boolean = { true }): Output {
        val hd = handle
        if (hd == 0L) return Output(false, "closed", "", emptyList(), FloatArray(0), 0, 0, 0)
        val raw = VisionNative.nativeRun(hd, rgb, w, h, system, prompt, maxTokens) { piece, _ -> onToken(piece) }
        @Suppress("UNCHECKED_CAST")
        val pieces = (raw.getOrNull(3) as? Array<String?>)?.map { it.orEmpty() } ?: emptyList()
        val stats = raw.getOrNull(5) as? LongArray ?: LongArray(3)
        return Output(raw.getOrNull(0) as? Boolean ?: false, raw.getOrNull(1) as? String ?: "native", raw.getOrNull(2) as? String ?: "",
            pieces, raw.getOrNull(4) as? FloatArray ?: FloatArray(0), stats.getOrElse(0) { 0 }, stats.getOrElse(1) { 0 }, stats.getOrElse(2) { 0 }.toInt())
    }

    fun cancel() { handle.takeIf { it != 0L }?.let { VisionNative.nativeCancel(it) } }

    @Synchronized override fun close() {
        val hd = handle
        handle = 0
        if (hd != 0L) VisionNative.nativeFree(hd)
    }

    companion object {
        /** Context window: header + up to three rows (≤ 1024 image tokens) + prompt + answer. */
        const val N_CTX = 3072
        const val IMAGE_MAX_TOKENS = 1024
        /** Approximate peak working set: weights (file-backed) + projector + KV + compute buffers. */
        const val NEED_AVAILABLE_BYTES = 2_300L * 1024 * 1024

        data class Memory(val ok: Boolean, val availBytes: Long, val totalBytes: Long, val message: String)

        fun memory(context: Context): Memory {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            return memoryVerdict(info.availMem, info.totalMem, info.lowMemory)
        }

        /** Pure verdict (unit-tested). */
        fun memoryVerdict(avail: Long, total: Long, low: Boolean): Memory {
            fun gb(b: Long) = "%.1f".format(b / 1_073_741_824.0)
            return when {
                total in 1 until 5_500L * 1024 * 1024 -> Memory(false, avail, total,
                    "حافظهٔ این گوشی (${gb(total)} گیگابایت) برای مدل ۲ میلیارد پارامتری کافی نیست؛ دست‌کم ۶ گیگابایت لازم است.")
                low || avail < NEED_AVAILABLE_BYTES -> Memory(false, avail, total,
                    "الان حافظهٔ آزاد کافی نیست (${gb(avail)} از ${gb(NEED_AVAILABLE_BYTES)} گیگابایت لازم). چند برنامهٔ باز دیگر را ببندید و دوباره امتحان کنید.")
                else -> Memory(true, avail, total, "")
            }
        }

        fun threads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 8).let { if (it >= 8) 4 else (it / 2).coerceAtLeast(2) }

        /** Loads the verified model files. Throws [OpenException] with a Persian message on any problem. */
        fun open(context: Context, store: VisionModelStore): VisionSession {
            when (val s = VisionNative.support()) {
                is VisionNative.Support.Unsupported -> throw OpenException(s.reason)
                VisionNative.Support.Ready -> Unit
            }
            if (!store.allReady()) throw OpenException("فایل‌های مدل کامل و تأییدشده نیستند؛ ابتدا دانلود را کامل کنید.")
            val mem = memory(context)
            if (!mem.ok) throw OpenException(mem.message)
            val lm = store.file(VisionModelManifest.files.first { it.role == VisionModelManifest.Role.LANGUAGE_MODEL })
            val proj = store.file(VisionModelManifest.files.first { it.role == VisionModelManifest.Role.VISION_PROJECTOR })
            val err = arrayOfNulls<String>(1)
            val handle = try {
                VisionNative.nativeLoad(lm.absolutePath, proj.absolutePath, threads(), N_CTX, IMAGE_MAX_TOKENS, err)
            } catch (_: OutOfMemoryError) {
                throw OpenException("حافظه برای بارگذاری مدل کافی نبود؛ برنامه‌های دیگر را ببندید و دوباره امتحان کنید.")
            }
            if (handle == 0L) throw OpenException(when (err[0]) {
                "out_of_memory" -> "حافظه برای بارگذاری مدل کافی نبود؛ برنامه‌های دیگر را ببندید و دوباره امتحان کنید."
                "model_load_failed", "mmproj_load_failed", "mmproj_without_vision" -> "فایل مدل باز نشد (${err[0]}). مدل را حذف و دوباره دانلود کنید."
                else -> "موتور آفلاین آماده نشد (${err[0] ?: "نامشخص"})."
            })
            return VisionSession(handle)
        }
    }
}
