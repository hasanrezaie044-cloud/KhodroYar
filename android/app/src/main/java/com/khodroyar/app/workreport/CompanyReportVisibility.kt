package com.khodroyar.app.workreport

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 7.2.0 — «مقایسهٔ کارکرد شرکت» is HIDDEN by default (not deleted): its screen, view model, parser, comparison engines,
 * draft storage and assistant tool are all kept. Five rapid taps on the small version line at the bottom of the
 * «ابزارها» tab turn it on; five more turn it off. The choice is stored locally (own preference file, not in backups)
 * and survives restarts. While it is off, every entry point disappears: the Reports row, the Tools row, assistant
 * navigation and the assistant's company-report tool.
 */
object CompanyReportVisibility {
    private const val PREFS = "khodroyar_company_report"
    private const val KEY = "visible"
    private val state = MutableStateFlow(false)
    @Volatile private var loaded = false

    fun flow(context: Context): StateFlow<Boolean> { load(context); return state.asStateFlow() }

    fun isVisible(context: Context): Boolean { load(context); return state.value }

    /** Last known state without a Context (false until loaded: the comparison stays hidden when unsure). */
    val cachedVisible: Boolean get() = loaded && state.value

    private fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            state.value = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
            loaded = true
        }
    }

    /** Persists synchronously (commit) so a toggle is never lost on process death. Returns the new state. */
    fun toggle(context: Context): Boolean = synchronized(this) {
        load(context)
        set(context, !state.value)
        state.value
    }

    /** Explicit state (the toggle above, and disposable-emulator fixtures). */
    fun set(context: Context, visible: Boolean) = synchronized(this) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, visible).commit()
        state.value = visible
        loaded = true
    }
}

/**
 * Pure 5-tap gesture (unit-tested). Accidental activation is guarded by: exactly [TAPS] taps, each at most [MAX_GAP_MS]
 * after the previous one, all within [MAX_SPAN_MS]; a slower tap starts a new count; after a toggle the detector ignores
 * taps for [COOLDOWN_MS] so a sixth/seventh tap of the same burst cannot immediately undo it.
 */
class FiveTapDetector(private val clock: () -> Long = System::currentTimeMillis) {
    companion object {
        const val TAPS = 5
        const val MAX_GAP_MS = 600L
        const val MAX_SPAN_MS = 2_500L
        const val COOLDOWN_MS = 1_500L
    }
    private val taps = ArrayDeque<Long>()
    private var cooldownUntil = 0L

    /** Returns true when this tap completes a valid 5-tap burst (the caller then toggles). */
    fun tap(): Boolean {
        val now = clock()
        if (now < cooldownUntil) return false
        if (taps.isNotEmpty() && now - taps.last() > MAX_GAP_MS) taps.clear()
        taps.addLast(now)
        while (taps.size > TAPS) taps.removeFirst()
        if (taps.size == TAPS && now - taps.first() <= MAX_SPAN_MS) {
            taps.clear(); cooldownUntil = now + COOLDOWN_MS
            return true
        }
        return false
    }
}
