package com.biskyt.mytvplayer.core.xtream

import org.junit.Assert.assertEquals
import org.junit.Test

/** A timeshift address names only the minute: its stream starts at the start of the server's minute. */
class TimeshiftStartTest {
    private val minute = 60_000L

    @Test
    fun `a moment inside a minute starts at that minute`() {
        val start = 1_800_000_000_000L - 1_800_000_000_000L % minute
        assertEquals(start, timeshiftStartMs(start + 42_500, 0))
        assertEquals(start, timeshiftStartMs(start, 0))
    }

    @Test
    fun `the minute is the server's, with its offset from UTC`() {
        val start = 1_800_000_000_000L - 1_800_000_000_000L % minute
        // A server half an hour off: its minutes start at the same seconds.
        assertEquals(start, timeshiftStartMs(start + 42_500, 30 * minute))
        // A server 30 s off (as some clocks are set): its minute starts 30 s off UTC's.
        assertEquals(start + 30_000, timeshiftStartMs(start + 42_500, -30_000))
    }
}
