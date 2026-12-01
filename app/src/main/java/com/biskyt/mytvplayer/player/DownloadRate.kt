package com.biskyt.mytvplayer.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * The stream's download speed, for the Stream info panel (the owner, 2026-12-01): the speed over the last
 * [WINDOW_MS] of download time, and the average since the panel opened.
 *
 * - It counts only while it is on ([start] to [stop]), so it costs nothing while the panel is closed.
 * - The time is the time between reads, up to [IDLE_MS] for each gap. A longer gap is a pause: the buffer is full, or
 *   the player is paused. A film's download stays open then, with no reads, and that does not lower the speed.
 */
@OptIn(UnstableApi::class)
class DownloadRate(private val now: () -> Long = SystemClock::elapsedRealtime) : TransferListener {
    /** Whether it counts now. */
    @Volatile internal var on = false
        private set

    private var lastRead = 0L // when the last bytes came, or 0 before the first since [start]
    private var activeMs = 0L
    private var total = 0L
    private val slots = LongArray(SLOTS) // the bytes of each second of download time, in a ring
    private var lastSlot = 0L

    /** Clears the counts and starts to count. */
    @Synchronized fun start() {
        lastRead = 0
        activeMs = 0
        total = 0
        slots.fill(0)
        lastSlot = 0
        on = true
    }

    /** Stops the count. */
    fun stop() {
        on = false
    }

    /** Bits a second over the last [WINDOW_MS] of download time, or null before there is enough to say. */
    @Synchronized fun recentBps(): Long? {
        // The ring holds the seconds from (slot - SLOTS + 1) to now: up to WINDOW_MS.
        val slot = slotOf(activeMs)
        val spanMs = activeMs - maxOf(0, (slot - SLOTS + 1) * SLOT_MS)
        return if (!on || spanMs < LEAST_MS) null else slots.sum() * BITS * MS_PER_S / spanMs
    }

    /** Bits a second since [start], or null before there is enough to say. */
    @Synchronized fun averageBps(): Long? = if (!on || activeMs < LEAST_MS) null else total * BITS * MS_PER_S / activeMs

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (!on || !isNetwork) return
        synchronized(this) {
            val t = now()
            val gap = t - lastRead
            val first = lastRead == 0L
            lastRead = t
            // The first read, and the first after a pause, came in a time not known: they only start the clock.
            if (first || gap > IDLE_MS) return
            activeMs += gap
            val slot = slotOf(activeMs)
            roll(slot)
            slots[(slot % SLOTS).toInt()] += bytesTransferred.toLong()
            total += bytesTransferred
        }
    }

    /** The second of download time that ended at [ms] belongs to: bytes read at 1 000 ms came in the first second. */
    private fun slotOf(ms: Long) = maxOf(0, ms - 1) / SLOT_MS

    /** Clears the slots of the seconds after [lastSlot], up to [slot]. */
    private fun roll(slot: Long) {
        for (s in maxOf(lastSlot + 1, slot - SLOTS + 1)..slot) slots[(s % SLOTS).toInt()] = 0
        if (slot > lastSlot) lastSlot = slot
    }

    companion object {
        const val WINDOW_MS = 10_000L

        /** The longest gap between reads that counts as download time. */
        const val IDLE_MS = 1_000L
        private const val SLOT_MS = 1_000L
        private const val SLOTS = (WINDOW_MS / SLOT_MS).toInt()
        private const val LEAST_MS = 500L
        private const val BITS = 8
        private const val MS_PER_S = 1_000
    }
}
