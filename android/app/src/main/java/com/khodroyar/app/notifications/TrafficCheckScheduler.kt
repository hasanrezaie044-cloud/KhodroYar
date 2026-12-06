package com.khodroyar.app.notifications

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.khodroyar.app.data.db.AppDatabase
import com.khodroyar.app.data.prefs.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/** The one interval of every traffic background check (6.3.0: 4 hours = 240 minutes). UI text reads it too. */
object TrafficSchedule {
    const val INTERVAL_HOURS = 4L
    const val INTERVAL_MINUTES = INTERVAL_HOURS * 60
    /** Retry delay after a failed check (exponential, at most two retries — see [TrafficCheckWorker]). */
    const val BACKOFF_MINUTES = 15L
    const val LABEL_FA = "بررسی خودکار هر ۴ ساعت"
}

/**
 * The single entry point of the traffic background check. Every caller (app start, shell, traffic tab, assistant,
 * route delete/restore) goes through [sync]; there is no other traffic WorkManager job.
 *
 * - ONE unique periodic job ([WORK_NAME]) every [TrafficSchedule.INTERVAL_HOURS] hours.
 * - [ExistingPeriodicWorkPolicy.UPDATE] rewrites an existing job in place: the old 15-minute job of 6.2.0 and
 *   earlier becomes the 4-hour job on the first start after the update, never a second job.
 * - Runs only with a network and when the battery is not low; WorkManager applies Doze/App Standby itself.
 * - Cancelled when alerts are off, there is no Neshan key, or the route list is empty.
 */
object TrafficCheckScheduler {
    const val WORK_NAME = "car_manager_traffic_check"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    /** Non-blocking (safe on the main thread): the route count is read from Room on IO, in call order. */
    fun sync(context: Context) {
        val app = context.applicationContext
        scope.launch { runCatching { syncNow(app) } }
    }

    /** @return true when the 4-hour job is (re)scheduled, false when it was cancelled. */
    suspend fun syncNow(context: Context): Boolean = lock.withLock {
        val s = SettingsStore.get(context).current
        val routes = AppDatabase.get(context).trafficRoutes().count()
        if (!s.trafficNotifyEnabled || s.neshanApiKey.isBlank() || routes == 0) {
            cancel(context)
            false
        } else {
            schedule(context)
            true
        }
    }

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<TrafficCheckWorker>(TrafficSchedule.INTERVAL_HOURS, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, TrafficSchedule.BACKOFF_MINUTES, TimeUnit.MINUTES)
            .addTag(WORK_NAME)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}
