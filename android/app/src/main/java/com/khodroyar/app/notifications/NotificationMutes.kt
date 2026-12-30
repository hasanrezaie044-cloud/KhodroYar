package com.khodroyar.app.notifications

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Big round A7: «بی‌صدا» for the notification centre.
 *
 * Two independent controls, both stored on the device only:
 *  - [State.muteAll]: every notification the app posts is delivered silently (no sound, no vibration);
 *  - [State.muted]: per-item mutes keyed by the stable [com.khodroyar.app.core.analytics.AttentionItem.id]
 *    («maintenance-oil-change», «document-body», «installment-<loan>-<n>», «backup»).
 *
 * A muted notification is still shown (and still listed in the centre) — it only stops ringing/vibrating.
 * Nothing here cancels, hides or deletes a reminder, so no information is lost.
 */
class NotificationMutes private constructor(context: Context) {
    data class State(val muteAll: Boolean = false, val muted: Set<String> = emptySet()) {
        fun isMuted(id: String): Boolean = muteAll || id in muted
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<State> = _state.asStateFlow()
    val current: State get() = _state.value

    private fun read(): State = State(
        muteAll = prefs.getBoolean(KEY_ALL, false),
        muted = prefs.getStringSet(KEY_ITEMS, emptySet()).orEmpty().toSet(),
    )

    fun setMuteAll(value: Boolean) {
        prefs.edit().putBoolean(KEY_ALL, value).apply()
        _state.value = _state.value.copy(muteAll = value)
    }

    /** Mutes or un-mutes exactly one item. */
    fun setMuted(id: String, value: Boolean) {
        val next = if (value) _state.value.muted + id else _state.value.muted - id
        prefs.edit().putStringSet(KEY_ITEMS, HashSet(next)).apply()
        _state.value = _state.value.copy(muted = next)
    }

    fun toggle(id: String) = setMuted(id, id !in _state.value.muted)

    companion object {
        private const val PREFS = "khodroyar_notification_mutes"
        private const val KEY_ALL = "mute_all"
        private const val KEY_ITEMS = "muted_items"

        @Volatile private var instance: NotificationMutes? = null
        fun get(context: Context): NotificationMutes = instance ?: synchronized(this) {
            instance ?: NotificationMutes(context).also { instance = it }
        }

        /**
         * Pure rule: a post is silent when everything is muted, or when it concerns at least one item and
         * every item it concerns is muted. A post about several items rings while any of them is not muted.
         */
        fun shouldSilence(state: State, keys: Collection<String>): Boolean =
            state.muteAll || (keys.isNotEmpty() && keys.all { it in state.muted })

        /** The centre item ids a system notification stands for (empty = only the global switch applies). */
        fun keysFor(id: Int, maintenanceTypes: List<String> = emptyList()): List<String> = when (id) {
            Notifications.ID_OIL -> maintenanceTypes.distinct().map { "maintenance-$it" }
            Notifications.ID_BODY_INSURANCE -> listOf("document-body")
            Notifications.ID_VEHICLE_INSURANCE -> listOf("document-third-party")
            Notifications.ID_INSPECTION -> listOf("document-inspection")
            Notifications.ID_BACKUP -> listOf("backup")
            else -> emptyList()
        }
    }
}
