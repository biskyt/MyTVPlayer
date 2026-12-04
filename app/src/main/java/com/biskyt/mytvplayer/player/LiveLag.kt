package com.biskyt.mytvplayer.player

/**
 * How far a live stream that cannot seek (MPEG-TS) is behind live (the owner, 2026-12-04). It is the time since the
 * stream was first ready, less the video time that it played.
 *
 * It grows while the picture is paused or waits for data. It counts from 0 again each time the stream opens. A stream
 * that can seek (HLS) has its own live point (see PlaybackEngine.behindLiveMs).
 */
internal class LiveLag {
    /** When the stream would have played from 0 at real speed. It is null until the stream is ready after it opened. */
    private var start: Long? = null

    /** The stream is ready at [positionMs]. It counts from here, the first time after it opened (paused or not). */
    fun ready(nowMs: Long, positionMs: Long) {
        if (start == null) start = nowMs - positionMs
    }

    /** The stream opened again: it is live until it is ready. */
    fun opened() {
        start = null
    }

    /** How far behind live it is at [positionMs]. */
    fun ms(nowMs: Long, positionMs: Long): Long = start?.let { (nowMs - it - positionMs).coerceAtLeast(0) } ?: 0
}
