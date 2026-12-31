package com.khodroyar.app.scanner.dewarp

import com.khodroyar.app.scanner.core.Dewarp
import java.io.Closeable
import java.io.File

/**
 * 7.1.0 JNI surface of libkydewarp — the small UVDoc engine (src/main/cpp/uvdoc.cpp, ≈30 KB per ABI, no third-party
 * code). Unlike the reader's engine it is built for every ABI and needs no special CPU features. Loading is lazy and
 * any loader error just means «not available»; app start never touches this class.
 */
object UvDocNative {
    @Volatile private var loaded: Boolean? = null

    fun available(): Boolean = loaded ?: synchronized(this) {
        loaded ?: runCatching {
            // JVM tests point at a host build; on Android the APK's own library is used.
            val hostPath = System.getProperty("kydewarp.path")
            if (hostPath != null) System.load(hostPath) else System.loadLibrary("kydewarp")
            true
        }.getOrDefault(false).also { loaded = it }
    }

    @JvmStatic external fun nativeLoad(path: String, errorOut: Array<String?>): Long
    @JvmStatic external fun nativeRun(handle: Long, rgb: FloatArray, threads: Int): FloatArray?
    @JvmStatic external fun nativeFree(handle: Long)
}

/** The downloaded model loaded into memory (≈32 MB as fp32), as a [Dewarp.GridModel]. Close it when done. */
class UvDocEngine private constructor(private var handle: Long) : Dewarp.GridModel, Closeable {
    @Synchronized override fun predict(rgb: FloatArray): FloatArray? {
        if (handle == 0L || rgb.size != 3 * Dewarp.IN_W * Dewarp.IN_H) return null
        return UvDocNative.nativeRun(handle, rgb, THREADS)
    }

    @Synchronized override fun close() {
        if (handle != 0L) { UvDocNative.nativeFree(handle); handle = 0L }
    }

    class LoadFailed(message: String) : Exception(message)

    companion object {
        /** Big cores do most of the work; the tiles are shared dynamically so slower cores just take fewer. */
        val THREADS: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 6)

        fun open(file: File): UvDocEngine {
            if (!UvDocNative.available()) throw LoadFailed("موتور صاف‌کن هوشمند روی این دستگاه بارگذاری نشد.")
            val err = arrayOfNulls<String>(1)
            val h = try { UvDocNative.nativeLoad(file.absolutePath, err) } catch (_: OutOfMemoryError) { 0L }
            if (h == 0L) throw LoadFailed("فایل مدل صاف‌کن هوشمند خوانده نشد (${err[0] ?: "حافظه کافی نیست"}).")
            return UvDocEngine(h)
        }
    }
}
