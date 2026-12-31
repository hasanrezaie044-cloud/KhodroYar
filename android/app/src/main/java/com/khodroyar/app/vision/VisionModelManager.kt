package com.khodroyar.app.vision

import android.content.Context
import com.khodroyar.app.core.net.NetworkBlockedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Process-wide owner of the model download state. The download runs only after an explicit tap and only
 * while the app process lives; a paused/interrupted download keeps its `.part` files and continues from
 * there. App start never calls into this object.
 */
object VisionModelManager {
    sealed interface State {
        data class Unsupported(val reason: String) : State
        data class NotDownloaded(val missingBytes: Long, val freeBytes: Long, val partialBytes: Long) : State
        data class Downloading(val fileName: String, val fileIndex: Int, val fileCount: Int, val doneBytes: Long, val totalBytes: Long,
            val overallDone: Long, val overallTotal: Long) : State
        data class Verifying(val fileName: String) : State
        data class Paused(val overallDone: Long, val overallTotal: Long, val message: String) : State
        data class Failed(val message: String) : State
        data class Ready(val bytesOnDisk: Long) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.NotDownloaded(VisionModelManifest.totalBytes, 0, 0))
    val state: StateFlow<State> = _state.asStateFlow()
    @Volatile private var job: Job? = null

    fun refresh(context: Context) {
        if (job?.isActive == true) return
        val store = VisionModelStore(context.applicationContext)
        _state.value = when (val s = VisionNative.support()) {
            is VisionNative.Support.Unsupported -> State.Unsupported(s.reason)
            VisionNative.Support.Ready -> when {
                store.allReady() -> State.Ready(store.sizeOnDisk())
                else -> {
                    val present = store.bytesPresent()
                    if (present > 0 && _state.value is State.Paused) _state.value
                    else State.NotDownloaded(store.bytesMissing(), store.freeBytes(), present)
                }
            }
        }
    }

    /** Starts or resumes. Returns a Persian message when it cannot start (space), else null. */
    fun start(context: Context): String? {
        if (job?.isActive == true) return null
        val app = context.applicationContext
        val store = VisionModelStore(app)
        val space = VisionSpace.check(store.bytesMissing(), store.freeBytes())
        if (!space.ok) {
            return "فضای خالی کافی نیست: ${VisionFormat.size(space.needBytes)} لازم است (با ذخیرهٔ ایمنی)، ${VisionFormat.size(space.freeBytes)} آزاد است."
        }
        val total = VisionModelManifest.totalBytes
        job = scope.launch {
            val downloader = VisionModelDownloader(store)
            try {
                downloader.downloadAll { p ->
                    val before = VisionModelManifest.files.take(p.fileIndex).sumOf { it.bytes }
                    _state.value = if (p.verifying) State.Verifying(p.fileName)
                    else State.Downloading(p.fileName, p.fileIndex, p.fileCount, p.doneBytes, p.totalBytes, before + p.doneBytes, total)
                }
                _state.value = if (store.allReady()) State.Ready(store.sizeOnDisk()) else State.Failed("دانلود کامل شد اما فایل‌ها تأیید نشدند.")
            } catch (e: CancellationException) {
                _state.value = State.Paused(store.bytesPresent(), total, "متوقف شد؛ با «ادامه» از همین‌جا ادامه می‌یابد.")
                throw e
            } catch (e: VisionModelDownloader.IntegrityException) {
                _state.value = State.Failed("فایل دانلودشده با نسخهٔ رسمی یکی نبود (بررسی SHA-256)؛ بخش خراب حذف شد. دوباره دانلود کنید.")
            } catch (e: VisionModelDownloader.UntrustedRedirectException) {
                _state.value = State.Failed("سرور دانلود به نشانی ناشناخته هدایت کرد؛ برای امنیت متوقف شد.")
            } catch (e: NetworkBlockedException) {
                _state.value = State.Paused(store.bytesPresent(), total, "اتصال این دانلود در «شبکه و حریم خصوصی» بسته است (${e.reason.messageFa}).")
            } catch (e: IOException) {
                _state.value = State.Paused(store.bytesPresent(), total, "اتصال قطع شد؛ بخش دانلودشده نگه داشته شد. «ادامه» را بزنید.")
            } catch (e: Exception) {
                _state.value = State.Failed("دانلود انجام نشد (${e.javaClass.simpleName}).")
            }
        }
        return null
    }

    fun pause() { job?.cancel() }

    /** Deletes the model files only (no records, settings or reports). */
    fun delete(context: Context) {
        val app = context.applicationContext
        val running = job
        scope.launch {
            running?.cancelAndJoin()   // never delete under a still-writing download
            com.khodroyar.app.ai.local.LocalModelHost.release()   // 7.2.0: the assistant never keeps a deleted file mapped
            VisionModelStore(app).delete()
            job = null
            _state.value = State.NotDownloaded(VisionModelManifest.totalBytes, VisionModelStore(app).freeBytes(), 0)
            refresh(app)
        }
    }
}

object VisionFormat {
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> "%.2f گیگابایت".format(bytes / 1_073_741_824.0)
        bytes >= 1_000_000L -> "%.0f مگابایت".format(bytes / 1_048_576.0)
        else -> "%.0f کیلوبایت".format(bytes / 1024.0)
    }
}
