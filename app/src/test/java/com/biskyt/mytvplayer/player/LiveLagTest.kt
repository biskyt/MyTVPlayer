package com.biskyt.mytvplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveLagTest {
    @Test
    fun `live until it is ready, then behind by each pause and wait, and live again when it opens again`() {
        val lag = LiveLag()
        assertEquals(0L, lag.ms(nowMs = 5_000, positionMs = 0))
        // Ready after 2 s of loading: that is live.
        lag.ready(nowMs = 2_000, positionMs = 0)
        assertEquals(0L, lag.ms(nowMs = 12_000, positionMs = 10_000))
        // Paused for a minute at 10 s, then ready again: a minute behind, and still after 5 more seconds.
        lag.ready(nowMs = 72_000, positionMs = 10_000)
        assertEquals(60_000L, lag.ms(nowMs = 72_000, positionMs = 10_000))
        assertEquals(60_000L, lag.ms(nowMs = 77_000, positionMs = 15_000))
        lag.opened()
        assertEquals(0L, lag.ms(nowMs = 80_000, positionMs = 0))
        lag.ready(nowMs = 81_000, positionMs = 0)
        assertEquals(0L, lag.ms(nowMs = 91_000, positionMs = 10_000))
    }
}
