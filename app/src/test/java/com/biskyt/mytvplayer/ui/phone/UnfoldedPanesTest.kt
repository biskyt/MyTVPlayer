package com.biskyt.mytvplayer.ui.phone

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** How a film's or series' page shares an unfolded screen between its two panes (the owner, 2026-11-30). */
class UnfoldedPanesTest {
    @Test
    fun `on its side, the details keep their width`() {
        assertEquals(380.dp, unfoldedLeftWidth(840.dp, 720.dp))
    }

    @Test
    fun `held upright, the details take less than half, and the episodes the rest`() {
        assertEquals(270f, unfoldedLeftWidth(600.dp, 840.dp).value, 0.01f)
    }

    @Test
    fun `held upright on a large screen, the details are no wider than on its side`() {
        assertEquals(380.dp, unfoldedLeftWidth(1000.dp, 1200.dp))
    }
}
