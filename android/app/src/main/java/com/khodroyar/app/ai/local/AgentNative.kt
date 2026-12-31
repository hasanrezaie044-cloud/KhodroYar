package com.khodroyar.app.ai.local

import com.khodroyar.app.vision.VisionNative

/**
 * 7.2.0 — JNI surface of the offline assistant engine (src/main/cpp/agent_*.cpp). It lives in the SAME libkyvision
 * as the reader, so loading goes through [VisionNative.support] (ABI + ARMv8.2 dot-product checks, guarded
 * System.loadLibrary). The reader's own native functions are not changed or called from here.
 */
object AgentNative {
    sealed interface Support {
        data object Ready : Support
        data class Unsupported(val reason: String) : Support
    }

    @Volatile private var cached: Support? = null

    fun support(): Support = cached ?: synchronized(this) {
        cached ?: probe().also { cached = it }
    }

    private fun probe(): Support = when (val base = VisionNative.support()) {
        is VisionNative.Support.Unsupported -> Support.Unsupported(base.reason)
        VisionNative.Support.Ready -> try {
            if (nativeAgentAvailable()) Support.Ready else Support.Unsupported("موتور گفتگوی آفلاین در این نسخهٔ برنامه برای این دستگاه ساخته نشده است.")
        } catch (t: Throwable) {
            Support.Unsupported("موتور گفتگوی آفلاین بارگذاری نشد (${t.javaClass.simpleName}).")
        }
    }

    @JvmStatic external fun nativeAgentAvailable(): Boolean
    @JvmStatic external fun nativeAgentLoad(model: String, threads: Int, nCtx: Int, errorOut: Array<String?>): Long
    @JvmStatic external fun nativeAgentGenerate(handle: Long, prompt: String, grammar: String, lazy: Boolean, maxTokens: Int,
        temperature: Float, seed: Int, listener: TextListener?): Array<Any?>
    @JvmStatic external fun nativeAgentCountTokens(handle: Long, text: String): Int
    @JvmStatic external fun nativeAgentCheckGrammar(handle: Long, grammar: String): String
    @JvmStatic external fun nativeAgentForget(handle: Long)
    @JvmStatic external fun nativeAgentCancel(handle: Long)
    @JvmStatic external fun nativeAgentFree(handle: Long)

    /** Called from native code with complete UTF-8 text deltas. Return false to stop. */
    fun interface TextListener {
        fun onText(delta: String): Boolean
    }
}
