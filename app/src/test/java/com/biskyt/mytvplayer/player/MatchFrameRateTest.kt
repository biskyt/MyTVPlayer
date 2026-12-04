package com.biskyt.mytvplayer.player

import android.app.Activity
import android.os.Looper
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.ui.player.ScreenInfo
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class MatchFrameRateTest {
    @get:Rule val compose = createUiComposeRule()

    /** A player whose video track has [frameRate] (Format.NO_VALUE: not known), as a stream's would. */
    private class VideoPlayer(var frameRate: Float) : SimpleBasePlayer(Looper.getMainLooper()) {
        var playing = true
        private var reason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST

        override fun getState(): State {
            val format = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setFrameRate(frameRate).build()
            val group = Tracks.Group(TrackGroup(format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true))
            val item = MediaItemData.Builder("video").setTracks(Tracks(listOf(group))).build()
            return State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAll(Player.COMMAND_GET_TRACKS, Player.COMMAND_PLAY_PAUSE).build())
                .setPlaylist(listOf(item))
                .setPlayWhenReady(playing, reason)
                .build()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            playing = playWhenReady
            reason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
            return Futures.immediateVoidFuture()
        }

        /** Android said that the sound is "becoming noisy" (see FrameRateMatch.pausedBySwitch). */
        fun becomeNoisy() {
            playing = false
            reason = Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
            invalidateState()
        }

        fun play(next: Float) {
            frameRate = next
            invalidateState()
        }
    }

    private var at60 = 0
    private val at50 = 1050
    private val at24 = 1024
    private val at50In4k = 2050

    @Before
    fun setUp() {
        val display = displayManager().getDisplay(Display.DEFAULT_DISPLAY)
        at60 = display.mode.modeId
        fun mode(id: Int, width: Int, height: Int, rate: Float) =
            ShadowDisplayManager.ModeBuilder.modeBuilder(id).setWidth(width).setHeight(height).setRefreshRate(rate).build()
        val width = display.mode.physicalWidth
        val height = display.mode.physicalHeight
        ShadowDisplayManager.setSupportedModes(
            Display.DEFAULT_DISPLAY,
            mode(at60, width, height, 60f),
            mode(at50, width, height, 50f),
            mode(at24, width, height, 24f),
            mode(at50In4k, width * 2, height * 2, 50f),
        )
    }

    private fun displayManager() = RuntimeEnvironment.getApplication().getSystemService(android.hardware.display.DisplayManager::class.java)

    private lateinit var activity: Activity

    private val asked get() = activity.window.attributes.preferredDisplayModeId

    private fun show(player: Player, on: Boolean): (Boolean) -> Unit {
        var shown by mutableStateOf(true)
        compose.setContent {
            activity = LocalView.current.context as Activity
            if (shown) MatchFrameRate(player) { on }
        }
        compose.waitForIdle()
        return { shown = it }
    }

    @Test
    fun `with the setting on, the screen follows the video's frame rate, and closing the player gives back its mode`() {
        val player = VideoPlayer(25f)
        val shown = show(player, on = true)
        assertEquals(at50, asked)

        // A channel whose rate is not known gives the default mode back: a 30 fps channel does not stay at 50 Hz.
        compose.runOnUiThread { player.play(Format.NO_VALUE.toFloat()) }
        compose.waitForIdle()
        assertEquals(0, asked)

        // So does a video that no mode fits (23.976 fps: only 24 Hz is offered).
        compose.runOnUiThread { player.play(25f) }
        compose.waitForIdle()
        assertEquals(at50, asked)
        compose.runOnUiThread { player.play(23.976f) }
        compose.waitForIdle()
        assertEquals(0, asked)

        compose.runOnUiThread { player.play(24f) }
        compose.waitForIdle()
        assertEquals(at24, asked)

        shown(false)
        compose.waitForIdle()
        assertEquals(0, asked)
    }

    @Test
    fun `the pause that a change of mode causes does not stop the video, and other pauses do`() {
        val player = VideoPlayer(25f)
        show(player, on = true)
        assertEquals(at50, asked)

        // HDMI connects again with the new mode, and Android says that the sound is "becoming noisy".
        compose.runOnUiThread { player.becomeNoisy() }
        compose.waitForIdle()
        assertTrue("plays on after the change of mode", player.playing)

        // Only the first time: headphones switched off just after it still pause the video.
        compose.runOnUiThread { player.becomeNoisy() }
        compose.waitForIdle()
        assertFalse(player.playing)
        compose.runOnUiThread { player.play() }
        compose.waitForIdle()

        // The user's own pause stays.
        compose.runOnUiThread { player.pause() }
        compose.waitForIdle()
        assertFalse(player.playing)
    }

    @Test
    fun `without a change of mode, becoming noisy pauses the video as before`() {
        val player = VideoPlayer(30f)
        show(player, on = true)
        assertEquals(0, asked)
        compose.runOnUiThread { player.becomeNoisy() }
        compose.waitForIdle()
        assertFalse(player.playing)
    }

    @Test
    fun `a video that fits the screen's mode now changes nothing`() {
        show(VideoPlayer(30f), on = true)
        assertEquals(0, asked)
    }

    @Test
    fun `with the setting off, the screen's mode does not change`() {
        val player = VideoPlayer(25f)
        val shown = show(player, on = false)
        assertEquals(0, asked)
        compose.runOnUiThread { player.play(24f) }
        compose.waitForIdle()
        assertEquals(0, asked)
        shown(false)
        compose.waitForIdle()
        assertEquals(0, asked)
    }

    @Test
    fun `Stream info shows the screen's mode and its rates at this size`() {
        val display = displayManager().getDisplay(Display.DEFAULT_DISPLAY)
        val size = "${display.mode.physicalWidth}×${display.mode.physicalHeight}"
        assertEquals("Screen: $size at 60 Hz. Rates at this size: 24, 50, 60 Hz", ScreenInfo(display).line())
    }
}
