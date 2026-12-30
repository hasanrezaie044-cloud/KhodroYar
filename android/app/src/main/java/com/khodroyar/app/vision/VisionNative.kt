package com.khodroyar.app.vision

import android.os.Build
import java.io.File

/**
 * JNI surface of libkyvision (see src/main/cpp). Loading is lazy and guarded:
 *  - only on 64-bit ARM, and only when the CPU reports dot-product + fp16 (the runtime is compiled for
 *    ARMv8.2-a+dotprod+fp16; an older core must never execute it);
 *  - any loader error becomes [Support.reason] instead of a crash.
 * App start never touches this class.
 */
object VisionNative {
    sealed interface Support {
        data object Ready : Support
        data class Unsupported(val reason: String) : Support
    }

    @Volatile private var cached: Support? = null

    fun support(): Support = cached ?: synchronized(this) {
        cached ?: probe().also { cached = it }
    }

    private fun probe(): Support {
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        if (abi != "arm64-v8a") return Support.Unsupported("این قابلیت فقط روی گوشی‌های ۶۴ بیتی ARM کار می‌کند (پردازندهٔ این دستگاه: $abi).")
        val features = runCatching { cpuFeatures(File("/proc/cpuinfo").readText()) }.getOrDefault(emptySet())
        if (!CpuFeatures.supportsRuntime(features)) {
            return Support.Unsupported("پردازندهٔ این گوشی دستورهای لازم (ARMv8.2 dot-product) را ندارد؛ گزارش‌خوان آفلاین روی آن اجرا نمی‌شود.")
        }
        return try {
            System.loadLibrary("kyvision")
            if (nativeAvailable()) Support.Ready else Support.Unsupported("موتور آفلاین در این نسخهٔ برنامه برای این دستگاه ساخته نشده است.")
        } catch (t: Throwable) {
            Support.Unsupported("بارگذاری موتور آفلاین ممکن نشد (${t.javaClass.simpleName}).")
        }
    }

    internal fun cpuFeatures(cpuinfo: String): Set<String> = CpuFeatures.parse(cpuinfo)

    fun runtimeVersion(): String = if (support() == Support.Ready) runCatching { nativeRuntimeVersion() }.getOrDefault("?") else "-"

    @JvmStatic external fun nativeAvailable(): Boolean
    @JvmStatic external fun nativeRuntimeVersion(): String
    @JvmStatic external fun nativeLoad(model: String, mmproj: String, threads: Int, nCtx: Int, imageMaxTokens: Int, errorOut: Array<String?>): Long
    @JvmStatic external fun nativeRun(handle: Long, rgb: ByteArray, w: Int, h: Int, system: String, prompt: String, maxTokens: Int, listener: TokenListener?): Array<Any?>
    @JvmStatic external fun nativeCancel(handle: Long)
    @JvmStatic external fun nativeFree(handle: Long)

    /** Called from native code for every generated token. Return false to stop. */
    fun interface TokenListener {
        fun onToken(piece: String, prob: Float): Boolean
    }
}

/** Pure parsing of /proc/cpuinfo (unit-tested). */
object CpuFeatures {
    fun parse(cpuinfo: String): Set<String> = cpuinfo.lineSequence()
        .filter { it.trimStart().startsWith("Features", ignoreCase = true) }
        .flatMap { it.substringAfter(':', "").trim().split(Regex("\\s+")).asSequence() }
        .filter { it.isNotBlank() }.map { it.lowercase() }.toSet()

    /** ARMv8.2 dot product (asimddp) and half-precision arithmetic (fphp + asimdhp). */
    fun supportsRuntime(features: Set<String>): Boolean = "asimddp" in features && "fphp" in features && "asimdhp" in features
}
