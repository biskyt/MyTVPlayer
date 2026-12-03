package com.biskyt.mytvplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChooseModeTest {
    private val rates = listOf(23.976025f, 24f, 25f, 29.97003f, 30f, 50f, 59.94006f, 60f)

    /** Modes 1 to 8 at 1920×1080, then the same rates at 3840×2160 (ids 11 to 18). */
    private val modes = rates.mapIndexed { i, r -> ScreenMode(i + 1, 1920, 1080, r) } +
        rates.mapIndexed { i, r -> ScreenMode(i + 11, 3840, 2160, r) }

    private fun mode(rate: Float, width: Int = 1920) = modes.first { it.refreshRate == rate && it.width == width }

    private val at60 = mode(60f)

    private fun choose(frameRate: Float, current: ScreenMode = at60, from: List<ScreenMode> = modes) =
        ScreenModes(current, from).choose(frameRate)?.let { id -> from.first { it.id == id }.refreshRate }

    @Test
    fun `an exact match is chosen first`() {
        assertEquals(24f, choose(24f))
        assertEquals(25f, choose(25f))
        assertEquals(23.976025f, choose(23.976f))
        assertEquals(29.97003f, choose(29.97f, current = mode(50f)))
    }

    @Test
    fun `without an exact match, the lowest multiple is chosen`() {
        val noLowRates = modes.filter { it.refreshRate > 40f }
        assertEquals(50f, choose(25f, from = noLowRates))
        val noFifty = modes.filter { it.refreshRate != 25f && it.refreshRate != 50f } + ScreenMode(30, 1920, 1080, 100f)
        assertEquals(100f, choose(25f, from = noFifty))
        val film = listOf(at60, ScreenMode(40, 1920, 1080, 47.952f), ScreenMode(41, 1920, 1080, 119.88f))
        assertEquals(47.952f, choose(23.976f, from = film))
    }

    @Test
    fun `rates of 1000 over 1001 are kept apart from whole rates`() {
        val whole = modes.filter { it.refreshRate in listOf(24f, 30f, 50f, 60f) }
        assertNull(choose(23.976f, current = mode(50f), from = whole))
        assertNull(choose(29.97f, current = mode(50f), from = whole))
        assertNull(choose(59.94f, current = mode(50f), from = whole))
        val ntsc = modes.filter { it.refreshRate in listOf(23.976025f, 29.97003f, 59.94006f, 50f) }
        assertNull(choose(24f, current = mode(50f), from = ntsc))
        assertNull(choose(30f, current = mode(50f), from = ntsc))
        assertNull(choose(60f, current = mode(50f), from = ntsc))
    }

    @Test
    fun `the current mode is kept when it fits`() {
        assertNull(choose(60f))
        assertNull(choose(30f))
        assertNull(choose(25f, current = mode(50f)))
        assertNull(choose(59.94f, current = mode(59.94006f)))
    }

    @Test
    fun `the resolution does not change`() {
        val current = mode(60f, width = 3840)
        val id = ScreenModes(current, modes).choose(25f)
        assertEquals(mode(25f, width = 3840).id, id)
        val only1080At25 = modes.filter { it.width == 3840 && it.refreshRate == 60f } + mode(25f)
        assertNull(ScreenModes(current, only1080At25).choose(25f))
    }

    @Test
    fun `a frame rate that is not known changes nothing`() {
        assertNull(choose(-1f))
        assertNull(choose(0f))
        assertNull(choose(Float.NaN))
        assertNull(choose(Float.POSITIVE_INFINITY))
    }

    @Test
    fun `no mode that fits changes nothing`() {
        assertNull(choose(23f))
        assertNull(choose(24f, from = listOf(at60, mode(50f))))
    }

    @Test
    fun `the rates at the current size are listed once each, from the lowest`() {
        val listed = ScreenModes(at60, modes + ScreenMode(99, 1920, 1080, 50f)).ratesAtThisSize
        assertEquals(rates.sorted(), listed)
    }
}
