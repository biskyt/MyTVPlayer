package com.biskyt.mytvplayer.ui.common

import com.biskyt.mytvplayer.data.db.ChannelProgramme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One programme is on now, also when a guide's programmes overlap (the owner, 2026-12-02). */
class OnNowTest {
    private val min = 60_000L

    private fun p(start: Int, stop: Int, title: String) = ChannelProgramme(1, start * min, stop * min, title, null, null)

    @Test
    fun `of two programmes that overlap, the earlier is on now`() {
        val programmes = listOf(p(0, 30, "South Park"), p(10, 40, "Friends"))
        assertEquals("South Park", programmes.onNow(25 * min)?.title)
        assertEquals("Friends", programmes.onNow(30 * min)?.title)
    }

    @Test
    fun `with nothing running, nothing is on now`() {
        assertNull(listOf(p(0, 30, "South Park")).onNow(45 * min))
    }
}
