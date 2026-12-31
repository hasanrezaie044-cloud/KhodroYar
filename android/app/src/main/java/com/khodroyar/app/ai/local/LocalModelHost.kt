package com.khodroyar.app.ai.local

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import com.khodroyar.app.vision.VisionModelManifest
import com.khodroyar.app.vision.VisionModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * 7.2.0 — the shared model & resource manager. Exactly ONE copy of the Qwen3-VL language model may be loaded for the
 * assistant, and only while the smart offline reader is not working:
 *  - the files are the reader's own downloaded, SHA-256-verified files (no second download, no copy);
 *  - [yieldToReader] (called by the reader before it loads its model) cancels any generation and frees the assistant
 *    model first, and the assistant refuses to load while the reader is busy — reader reliability always wins;
 *  - the model is freed after [ResourceGuard.IDLE_RELEASE_MS] of inactivity, when the system reports memory pressure,
 *    and before the reader's model files are deleted.
 */
object LocalModelHost {
    enum class Kind { UNSUPPORTED, NOT_DOWNLOADED, LOW_MEMORY, READER_BUSY, LOAD_FAILED }
    class Unavailable(val kind: Kind, val userMessage: String) : Exception(userMessage)

    enum class Phase { IDLE, LOADING, READY, WORKING }

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val readers = AtomicInteger(0)
    @Volatile private var handle = 0L
    @Volatile private var nCtx = 0
    private var idleJob: Job? = null
    @Volatile private var callbacksRegistered = false
    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    val readerBusy: Boolean get() = readers.get() > 0

    /** Whether the language-model file the assistant needs is present and verified (the projector is not needed). */
    fun modelReady(context: Context): Boolean = runCatching {
        VisionModelStore(context.applicationContext).isReady(languageModel())
    }.getOrDefault(false)

    private fun languageModel() = VisionModelManifest.files.first { it.role == VisionModelManifest.Role.LANGUAGE_MODEL }

    /** Runs [block] with the loaded engine (loading it first when needed). Generation is serialized. */
    suspend fun <T> use(context: Context, block: suspend (AgentEngine) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (readerBusy) throw Unavailable(Kind.READER_BUSY, "گزارش‌خوان هوشمند الان در حال خواندن است؛ اولویت با آن است. پس از پایان خواندن دوباره بپرسید.")
            idleJob?.cancel()
            ensureLoadedLocked(context.applicationContext)
            _phase.value = Phase.WORKING
            try {
                block(AgentEngine(handle, nCtx))
            } finally {
                _phase.value = if (handle != 0L) Phase.READY else Phase.IDLE
                scheduleIdleRelease()
            }
        }
    }

    private fun ensureLoadedLocked(app: Context) {
        if (handle != 0L) return
        when (val s = AgentNative.support()) {
            is AgentNative.Support.Unsupported -> throw Unavailable(Kind.UNSUPPORTED, s.reason)
            AgentNative.Support.Ready -> Unit
        }
        val store = VisionModelStore(app)
        val lm = languageModel()
        if (!store.isReady(lm)) throw Unavailable(Kind.NOT_DOWNLOADED,
            "مدل Qwen هنوز روی گوشی نیست. آن را یک بار از «ابزارها › گزارش‌خوان هوشمند آفلاین» دانلود کنید (همان فایل برای دستیار هم استفاده می‌شود) یا دستیار داخلی را انتخاب کنید.")
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val verdict = ResourceGuard.verdict(info.availMem, info.totalMem, info.lowMemory)
        if (!verdict.ok) throw Unavailable(Kind.LOW_MEMORY, verdict.message)
        registerCallbacks(app)
        _phase.value = Phase.LOADING
        val err = arrayOfNulls<String>(1)
        val h = try {
            AgentNative.nativeAgentLoad(store.file(lm).absolutePath, ResourceGuard.threads(), verdict.nCtx, err)
        } catch (_: OutOfMemoryError) { 0L }
        if (h == 0L) {
            _phase.value = Phase.IDLE
            throw Unavailable(Kind.LOAD_FAILED, when (err[0]) {
                null, "out_of_memory", "context_failed" -> "حافظه برای بارگذاری هوش آفلاین کافی نبود؛ برنامه‌های دیگر را ببندید و دوباره امتحان کنید."
                "model_load_failed" -> "فایل مدل باز نشد. در گزارش‌خوان هوشمند مدل را حذف و دوباره دانلود کنید."
                else -> "هوش آفلاین آماده نشد (${err[0]})."
            })
        }
        handle = h; nCtx = verdict.nCtx
        _phase.value = Phase.READY
    }

    private fun freeLocked() {
        val h = handle
        handle = 0; nCtx = 0
        if (h != 0L) AgentNative.nativeAgentFree(h)
        _phase.value = Phase.IDLE
    }

    private fun scheduleIdleRelease() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(ResourceGuard.IDLE_RELEASE_MS)
            releaseIfIdle()
        }
    }

    /** Stops a running generation (the coroutine then returns with a "cancelled" result). */
    fun cancel() { handle.takeIf { it != 0L }?.let { AgentNative.nativeAgentCancel(it) } }

    /** Reader priority. Called before the reader loads its model; always pair with [readerDone]. */
    suspend fun yieldToReader() {
        readers.incrementAndGet()
        cancel()
        withContext(NonCancellable + Dispatchers.IO) { mutex.withLock { freeLocked() } }
    }

    fun readerDone() { if (readers.decrementAndGet() < 0) readers.set(0) }

    /** Frees the model now (cancelling any generation), e.g. before the model files are deleted. */
    suspend fun release() {
        cancel()
        withContext(NonCancellable + Dispatchers.IO) { mutex.withLock { freeLocked() } }
    }

    /** Frees the model unless a generation is running right now (then the idle timer frees it afterwards). */
    fun releaseIfIdle() {
        if (mutex.tryLock()) try { freeLocked() } finally { mutex.unlock() }
    }

    private fun registerCallbacks(app: Context) {
        if (callbacksRegistered) return
        callbacksRegistered = true
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                // UI hidden (app in background) or any memory pressure: never keep ~1.5 GB around.
                if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                    level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) scope.launch { releaseIfIdle() }
            }
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Deprecated("Deprecated in Java") override fun onLowMemory() { scope.launch { releaseIfIdle() } }
        })
    }
}

/** One loaded engine; valid only inside [LocalModelHost.use]. */
class AgentEngine internal constructor(private val handle: Long, val nCtx: Int) {
    data class Output(val ok: Boolean, val error: String, val text: String, val promptTokens: Int, val reusedTokens: Int,
        val generatedTokens: Int, val prefillMs: Long, val generateMs: Long, val truncated: Boolean)

    fun generate(prompt: String, grammar: String, lazy: Boolean, maxTokens: Int, temperature: Float, seed: Int,
        onText: (String) -> Boolean): Output {
        val raw = AgentNative.nativeAgentGenerate(handle, prompt, grammar, lazy, maxTokens, temperature, seed) { onText(it) }
        val s = raw.getOrNull(3) as? LongArray ?: LongArray(6)
        return Output(raw.getOrNull(0) as? Boolean ?: false, raw.getOrNull(1) as? String ?: "native", raw.getOrNull(2) as? String ?: "",
            s.getOrElse(0) { 0 }.toInt(), s.getOrElse(1) { 0 }.toInt(), s.getOrElse(2) { 0 }.toInt(), s.getOrElse(3) { 0 }, s.getOrElse(4) { 0 },
            s.getOrElse(5) { 0 } != 0L)
    }

    fun countTokens(text: String): Int = AgentNative.nativeAgentCountTokens(handle, text)
    fun checkGrammar(grammar: String): String = AgentNative.nativeAgentCheckGrammar(handle, grammar)
    fun forget() = AgentNative.nativeAgentForget(handle)
}
