package com.biskyt.mytvplayer.player

import android.os.SystemClock

/**
 * The last reconnects of the stream in play, for Stream info (the owner, 2026-12-02): to find why live TV jumps back
 * after a reconnect. Some servers start a new connection with the last part of the channel they hold, which plays
 * again what was seen; then the new stream sends much more video in its first seconds than those seconds last.
 * Read and written on the main thread.
 */
class ReconnectLog(
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val wallClock: () -> Long = System::currentTimeMillis,
) {
    /**
     * One reconnect, at [atMs] (wall clock), after [quietMs] with no picture or data. [sentMs]: the video that the new
     * stream sent in its first [MEASURE_MS], or null until measured.
     */
    data class Entry(val atMs: Long, val quietMs: Long, val sentMs: Long? = null)

    var entries: List<Entry> = emptyList()
        private set

    // When the stream failed (0: it has not), and how long it had been quiet before that.
    private var failedAt = 0L
    private var quietBeforeMs = 0L

    /** Whether the last reconnect still waits for its measure. */
    var measuring = false
        private set

    /** The stream failed, after [quietBeforeMs] with no picture or data (0 for an error the player raised). */
    fun failed(quietBeforeMs: Long) {
        failedAt = elapsed()
        this.quietBeforeMs = quietBeforeMs
    }

    /** The stream that failed opens again: logs the reconnect. Returns whether it did (false if nothing failed). */
    fun reconnected(): Boolean {
        if (failedAt == 0L) return false
        if (measuring) measured(0) // failed again before it was measured: it sent nothing worth counting
        entries = (entries + Entry(wallClock(), quietBeforeMs + elapsed() - failedAt)).takeLast(KEEP)
        failedAt = 0
        measuring = true
        return true
    }

    /** The last reconnect's measure: the video its new stream sent. */
    fun measured(sentMs: Long) {
        val last = entries.lastOrNull() ?: return
        if (!measuring) return
        measuring = false
        entries = entries.dropLast(1) + last.copy(sentMs = sentMs)
    }

    /** A new stream, or a reopen the viewer asked for: what failed before is not a reconnect. */
    fun forgetFailure() {
        failedAt = 0
    }

    fun clear() {
        entries = emptyList()
        failedAt = 0
        measuring = false
    }

    companion object {
        /** How long after a reconnect the video sent is measured. */
        const val MEASURE_MS = 5_000L
        private const val KEEP = 3
    }
}
