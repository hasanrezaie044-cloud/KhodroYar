package com.khodroyar.app.scanner.core

/**
 * Replaces the source app's global AppLog/CrashLog (file-backed, Context-initialised).
 * A scan must not write files or keep global state, so messages go to a bounded per-thread
 * buffer that the host drains after a scan. Messages describe geometry/quality only, never
 * document text.
 */
object ScanLog {
    private const val MAX_LINES = 200
    private val lines = ThreadLocal.withInitial { ArrayList<String>() }

    fun add(message: String) {
        val l = lines.get()
        if (l.size < MAX_LINES) l.add(message)
    }

    fun add(prefix: String, t: Throwable) = add("$prefix: ${t.javaClass.simpleName}")

    /** Returns and clears this thread's messages. */
    fun drain(): List<String> {
        val l = lines.get()
        val out = ArrayList(l)
        l.clear()
        return out
    }
}
