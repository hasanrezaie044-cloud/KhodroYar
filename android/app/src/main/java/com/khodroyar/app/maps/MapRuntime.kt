package com.khodroyar.app.maps

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkBlockedException
import com.khodroyar.app.core.net.NetworkPolicy
import com.khodroyar.app.security.KeystoreSecretSlot
import com.khodroyar.app.security.NeshanMapKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.net.HttpURLConnection

/** What the traffic tab shows for the optional map. */
sealed interface MapDownloadState {
    data object Idle : MapDownloadState
    data class Running(val done: Long, val total: Long) : MapDownloadState
    data class Failed(val reason: String) : MapDownloadState
}

/**
 * Android side of the optional map component: the one-time download job, its progress/cancel, the separate
 * «نقشه وب» key, and a small non-secret preference used by backup («mapRuntime.wanted»).
 */
class MapRuntime private constructor(context: Context) {
    private val app = context.applicationContext
    val installer = MapRuntimeInstaller(File(app.filesDir, "map-runtime"))
    private val prefs = app.getSharedPreferences("khodroyar_map_runtime", Context.MODE_PRIVATE)
    private val keySlot = KeystoreSecretSlot(app, NeshanMapKey.FILE)

    fun installed(): Boolean = installer.installed()

    /** True after a successful install on this device or a restored backup that had the map; never a download by itself. */
    var wanted: Boolean
        get() = prefs.getBoolean(K_WANTED, false)
        set(value) { prefs.edit().putBoolean(K_WANTED, value).apply() }

    fun mapKey(): String? = keySlot.get()
    fun hasMapKey(): Boolean = !keySlot.get().isNullOrBlank()
    fun saveMapKey(raw: String): Boolean = NeshanMapKey.normalize(raw)?.let { keySlot.put(it) } == true
    fun clearMapKey(): Boolean = keySlot.remove()

    /** Starts (or keeps) the single download job. Only called from the consent sheet's «دانلود». */
    fun startDownload() {
        val request = OneTimeWorkRequestBuilder<MapRuntimeDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag(WORK_NAME)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    /** «لغو»: the worker's coroutine is cancelled and its staging files are deleted. */
    fun cancelDownload() { WorkManager.getInstance(app).cancelUniqueWork(WORK_NAME) }

    fun downloadState(): Flow<MapDownloadState> = WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(WORK_NAME).map { rows ->
        val info = rows.firstOrNull() ?: return@map MapDownloadState.Idle
        when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED ->
                MapDownloadState.Running(info.progress.getLong(KEY_DONE, 0L), info.progress.getLong(KEY_TOTAL, installer.totalBytes))
            WorkInfo.State.FAILED -> MapDownloadState.Failed(info.outputData.getString(KEY_ERROR) ?: ERROR_NETWORK)
            else -> MapDownloadState.Idle
        }
    }

    /** «حذف نقشه»: removes the kit (the screen also clears the WebView cache); routes, alerts and both keys stay. */
    fun remove(): Boolean {
        cancelDownload()
        val removed = installer.remove()
        wanted = false
        return removed
    }

    companion object {
        const val WORK_NAME = "map_runtime_download"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        const val ERROR_HASH = "hash"
        const val ERROR_NETWORK = "network"
        const val ERROR_BLOCKED = "blocked"
        private const val K_WANTED = "wanted"

        @Volatile private var instance: MapRuntime? = null
        fun get(context: Context): MapRuntime = instance ?: synchronized(this) {
            instance ?: MapRuntime(context).also { instance = it }
        }
    }
}

/** The one-time, user-started download. No retries: a failure is shown with «تلاش دوباره». */
class MapRuntimeDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val runtime = MapRuntime.get(applicationContext)
        if (!NetworkPolicy.allows(NetService.NESHAN_MAP)) return failure(MapRuntime.ERROR_BLOCKED)
        var lastReported = -1L
        return try {
            val result = runtime.installer.install(NeshanCdnSource) { done, total ->
                // ~10 progress updates per MB at most.
                if (done - lastReported >= 96 * 1024 || done == total) {
                    lastReported = done
                    setProgressAsync(workDataOf(MapRuntime.KEY_DONE to done, MapRuntime.KEY_TOTAL to total))
                }
            }
            when (result) {
                InstallResult.INSTALLED -> { runtime.wanted = true; Result.success() }
                InstallResult.HASH_MISMATCH, InstallResult.TOO_LARGE -> failure(MapRuntime.ERROR_HASH)
                InstallResult.HTTP_ERROR -> failure(MapRuntime.ERROR_NETWORK)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: NetworkBlockedException) {
            failure(MapRuntime.ERROR_BLOCKED)
        } catch (_: Exception) {
            failure(MapRuntime.ERROR_NETWORK)
        }
    }

    private fun failure(reason: String) = Result.failure(workDataOf(MapRuntime.KEY_ERROR to reason))
}

/** HTTPS GET through the single network gate, as the user-visible «نشان · نقشهٔ ترافیک» service. */
private object NeshanCdnSource : RuntimeSource {
    override fun open(url: String): RuntimeResponse {
        val connection: HttpURLConnection = NetworkPolicy.open(url, explicit = NetService.NESHAN_MAP)
        var status: Int? = null
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.requestMethod = "GET"
            val code = connection.responseCode
            status = code
            val input = if (code == 200) connection.inputStream else null
            return RuntimeResponse(code, input) { NetworkPolicy.finish(connection, code, null); connection.disconnect() }
        } catch (e: Exception) {
            NetworkPolicy.finish(connection, status, e)
            connection.disconnect()
            throw e
        }
    }
}
