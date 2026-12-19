package com.khodroyar.app.ui.nav

/**
 * 6.8.0 (round 16, «Navigation State Loss»): the app shell's back stack.
 *
 * The shell keeps its navigation in a few variables (tab, tool, overlay, …). Before 6.8.0 «back» only ever
 * cleared the innermost one, so Search → service, or a personnel page → service, came back to the tab instead
 * of the screen the user was on, and every revisited screen started from scratch. This model records a full
 * snapshot [S] of the previous screen whenever the route changes and gives it back on «back».
 *
 * Every visit of a route gets a state key («route#generation»): a forward visit gets a fresh generation
 * (so an old form draft can never reappear), while returning to a stacked screen reuses its key, so the
 * screen's saved state (scroll position, filters, typed search, …) is restored.
 *
 * Pure Kotlin (no Compose), so the rules are unit-tested; the shell supplies the snapshots.
 */
class NavBackStack<S>(private val maxDepth: Int = 30) {

    data class Entry<S>(val snapshot: S, val route: String, val stateKey: String)

    private val entries = ArrayList<Entry<S>>()
    private val generations = HashMap<String, Int>()
    private var last: Entry<S>? = null
    private var restoring: Entry<S>? = null
    private var resetPending = false

    /** State keys that are no longer reachable; the shell drops their saved UI state. */
    private val dropped = ArrayList<String>()

    val size: Int get() = entries.size
    val isEmpty: Boolean get() = entries.isEmpty()
    fun routes(): List<String> = entries.map { it.route }
    fun peek(): Entry<S>? = entries.lastOrNull()

    /**
     * The state key the screen for [route] should use right now. A route being restored, or a screen still in
     * the stack (a screen closed itself with its own ✕ / «ذخیره»), keeps its old key.
     */
    fun stateKeyFor(route: String): String {
        restoring?.takeIf { it.route == route }?.let { return it.stateKey }
        last?.takeIf { it.route == route }?.let { return it.stateKey }
        // Arriving on a screen that is still stacked (e.g. a form closed itself) brings its state back.
        entries.lastOrNull { it.route == route }?.let { return it.stateKey }
        val gen = (generations[route] ?: 0) + 1
        generations[route] = gen
        return "$route#$gen"
    }

    /**
     * Called after every shell composition with the current screen. A route change that was not a
     * [pop] or a [reset] pushes the previous screen; arriving on a screen that is already in the stack
     * (e.g. a form closed itself) pops back to it instead of growing the stack.
     */
    fun onShown(snapshot: S, route: String, stateKey: String) {
        val current = Entry(snapshot, route, stateKey)
        val previous = last
        last = current
        if (previous == null || previous.route == route) return
        when {
            restoring != null -> restoring = null
            resetPending -> { resetPending = false; clearInto(dropped); dropIfUnused(previous.stateKey) }
            else -> {
                val idx = entries.indexOfLast { it.route == route }
                if (idx >= 0) {
                    val removed = entries.subList(idx, entries.size).toList()
                    repeat(entries.size - idx) { entries.removeAt(entries.size - 1) }
                    removed.forEach { if (it.stateKey != stateKey) dropped += it.stateKey }
                    dropIfUnused(previous.stateKey)
                } else {
                    entries += previous
                    while (entries.size > maxDepth) dropped += entries.removeAt(0).stateKey
                }
            }
        }
    }

    /** «Back»: the previous screen's snapshot to restore, or null when nothing is stacked. */
    fun pop(): S? {
        val entry = entries.removeLastOrNull() ?: return null
        // The screen being left is gone for good (a new visit gets a fresh key), so its saved state is released.
        last?.let { leaving ->
            if (leaving.route != entry.route && leaving.stateKey != entry.stateKey && entries.none { it.stateKey == leaving.stateKey }) dropped += leaving.stateKey
        }
        restoring = if (last?.route == entry.route) null else entry
        return entry.snapshot
    }

    /**
     * Top-level navigation (a bottom-bar tab): forget the stack. [routeChanges] = whether the coming
     * screen differs from the current one (otherwise no route change will arrive to consume the reset).
     */
    fun reset(routeChanges: Boolean) {
        clearInto(dropped)
        restoring = null
        resetPending = routeChanges
    }

    /** Saved-state keys to discard (each returned once). */
    fun drainDropped(): List<String> = dropped.toList().also { dropped.clear() }

    private fun dropIfUnused(key: String) {
        if (entries.none { it.stateKey == key } && last?.stateKey != key && restoring?.stateKey != key) dropped += key
    }

    private fun clearInto(out: MutableList<String>) {
        entries.forEach { if (it.stateKey != last?.stateKey) out += it.stateKey }
        entries.clear()
    }
}
