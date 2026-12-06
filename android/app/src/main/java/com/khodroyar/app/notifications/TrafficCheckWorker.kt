package com.khodroyar.app.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkBlockedException
import com.khodroyar.app.core.net.NetworkPolicy
import com.khodroyar.app.data.prefs.SettingsStore
import com.khodroyar.app.data.db.AppDatabase
import com.khodroyar.app.traffic.TrafficLevels
import com.khodroyar.app.traffic.TrafficRepository
import com.khodroyar.app.traffic.TrafficRoutes.toCorridor

/**
 * Background check (every 4 hours, see [TrafficSchedule]) of the routes that currently exist in `traffic_routes`.
 * Posts a notification only when a corridor worsens into MODERATE or HEAVY
 * compared with the last stored level.
 */
class TrafficCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val store = SettingsStore.get(applicationContext)
        val settings = store.current
        if (!settings.trafficNotifyEnabled) return Result.success()
        val key = settings.neshanApiKey.trim()
        if (key.isBlank()) return Result.success()
        // Privacy Mode / background switch: finish quietly, never retry-storm. The gate enforces it too.
        if (!NetworkPolicy.allows(NetService.NESHAN_BACKGROUND)) return Result.success()

        val routesDao = AppDatabase.get(applicationContext).trafficRoutes()
        // Only routes that exist now; a deleted route is never requested or reported.
        val routes = routesDao.allOnce().map { it.toCorridor() }
        if (routes.isEmpty()) return Result.success()

        return try {
            val fetched = NetworkPolicy.background(NetService.NESHAN_BACKGROUND) { TrafficRepository().fetch(key, routes) }
                .statuses.mapValues { it.value.level.name }
            // A route deleted while the request was in flight is dropped too.
            val stillThere = routesDao.allOnce().associateBy { it.id }
            val levels = fetched.filterKeys { it in stillThere }

            val previous = parseLevels(store.current.trafficLastLevels)
            val worsened = TrafficLevels.worsened(routes.mapNotNull { stillThere[it.id]?.toCorridor() }, previous, levels)

            store.update {
                it.copy(trafficLastLevels = levelsToJson(levels))
            }

            if (worsened.isNotEmpty() && Notifications.canPost(applicationContext)) {
                Notifications.post(
                    applicationContext,
                    Notifications.ID_TRAFFIC,
                    Notifications.CHANNEL_TRAFFIC,
                    "هشدار ترافیک",
                    worsened.joinToString("\n"),
                )
            }
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: NetworkBlockedException) {
            Result.success()
        } catch (_: Exception) {
            // Network/HTTP failure: no notification and the last successful levels stay untouched, so the next
            // successful check compares against real data (no false «worse» alert). At most two retries with the
            // scheduler's 15-minute exponential backoff, then quietly wait for the next 4-hour period.
            if (runAttemptCount >= 2) Result.success() else Result.retry()
        }
    }

    internal companion object {
        fun parseLevels(json: String): Map<String, String> = TrafficLevels.parse(json)
        fun levelsToJson(levels: Map<String, String>): String = TrafficLevels.toJson(levels)
    }
}
