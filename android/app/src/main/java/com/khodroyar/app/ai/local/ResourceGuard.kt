package com.khodroyar.app.ai.local

/**
 * 7.2.0 — RAM/CPU policy of the offline assistant (pure; unit-tested). Tuned for 8 GB phones such as the Galaxy S23 FE
 * (Exynos 2200): CPU only, 4 threads on 8-core SoCs, a bounded context and an idle release so the ~1.1 GB weights and
 * the KV cache never stay resident in the background. The reader keeps priority over all of this (see [LocalModelHost]).
 */
object ResourceGuard {
    /** Same device floor as the reader: below this the 2B model is not offered at all. */
    const val MIN_TOTAL_BYTES = 5_500L * 1024 * 1024
    /** Weights are file-backed (mmap); this covers resident weights + KV cache + compute buffers for a 3k context. */
    const val NEED_AVAILABLE_BYTES = 1_700L * 1024 * 1024
    /** With less free RAM than this the context is reduced to [SMALL_CTX] tokens (smaller KV cache). */
    const val COMFORT_AVAILABLE_BYTES = 2_400L * 1024 * 1024
    const val FULL_CTX = 3072
    const val SMALL_CTX = 2048
    /** The model is freed after this much inactivity (and immediately when the system asks for memory). */
    const val IDLE_RELEASE_MS = 120_000L

    data class Verdict(val ok: Boolean, val nCtx: Int, val message: String)

    fun verdict(availBytes: Long, totalBytes: Long, lowMemory: Boolean): Verdict {
        fun gb(b: Long) = "%.1f".format(java.util.Locale.US, b / 1_073_741_824.0)
        return when {
            totalBytes in 1 until MIN_TOTAL_BYTES -> Verdict(false, 0,
                "حافظهٔ این گوشی (${gb(totalBytes)} گیگابایت) برای هوش آفلاین ۲ میلیارد پارامتری کافی نیست؛ دستیار داخلی را انتخاب کنید.")
            lowMemory || availBytes < NEED_AVAILABLE_BYTES -> Verdict(false, 0,
                "الان حافظهٔ آزاد کافی نیست (${gb(availBytes)} از ${gb(NEED_AVAILABLE_BYTES)} گیگابایت لازم). چند برنامهٔ دیگر را ببندید یا از دستیار داخلی استفاده کنید.")
            availBytes < COMFORT_AVAILABLE_BYTES -> Verdict(true, SMALL_CTX, "")
            else -> Verdict(true, FULL_CTX, "")
        }
    }

    /** Big cores only: 4 threads on 8+ core SoCs (more threads are slower on big.LITTLE and heat the phone). */
    fun threads(cores: Int = Runtime.getRuntime().availableProcessors()): Int =
        cores.coerceIn(2, 8).let { if (it >= 8) 4 else (it / 2).coerceAtLeast(2) }

    /** Output budget of one model reply: a tool call needs < 160 tokens; a final Persian answer a few sentences. */
    fun maxTokens(toolTurn: Boolean): Int = if (toolTurn) 192 else 384
}
