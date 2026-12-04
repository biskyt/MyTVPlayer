package com.biskyt.mytvplayer.player

import android.os.SystemClock
import android.view.Display
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Frame-rate matching (the owner, 2026-12-03: off by default). The TV's refresh rate is set to fit the video's frame
 * rate, so that the motion is smooth: a 25 fps film plays at 50 Hz, not at 60 Hz with a jump every few frames.
 *
 * The window asks for a display mode (WindowManager.LayoutParams.preferredDisplayModeId). This works from Android 6,
 * and Kodi and other players use it on TVs before Android 11. The resolution does not change: only modes of the same
 * size as the current mode are chosen. The screen can go black for a moment when the rate changes.
 */

/** One display mode, as plain data: its id, its physical size in pixels and its refresh rate in Hz. */
data class ScreenMode(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

/** The display's mode now, and every mode that it offers. */
data class ScreenModes(val current: ScreenMode, val supported: List<ScreenMode>) {
    /** The modes that the display offers at the current size. */
    private val atThisSize get() = supported.filter { it.sameSize(current) }

    /** The refresh rates that the display offers at the current size, from the lowest. */
    val ratesAtThisSize: List<Float>
        get() = atThisSize.map { it.refreshRate }.distinct().sorted()

    /** True when [current] fits a video of [frameRate] frames a second (see [choose]): no change is necessary. */
    fun fits(frameRate: Float): Boolean = frameRate.isFinite() && frameRate > 0f && multiple(current.refreshRate, frameRate) != null

    /**
     * The mode to ask for, to play a video of [frameRate] frames a second; null when no change is necessary or no mode
     * fits. Only modes of the same size as [current] are chosen. A mode fits when its rate is the frame rate (an exact
     * match) or a whole multiple of it, with the lowest multiple first. The two rates must agree to [TOLERANCE_HZ] for
     * each frame, so 23.976 and 24, 29.97 and 30, and 59.94 and 60 stay apart. When [current] fits already, it is kept.
     */
    fun choose(frameRate: Float): Int? {
        if (!frameRate.isFinite() || frameRate <= 0f || fits(frameRate)) return null
        return atThisSize
            .mapNotNull { mode -> multiple(mode.refreshRate, frameRate)?.let { mode to it } }
            .minByOrNull { (_, times) -> times }
            ?.first?.id
    }
}

/** The whole number of times that [frameRate] goes into [refreshRate], or null when it does not go a whole number of times. */
private fun multiple(refreshRate: Float, frameRate: Float): Int? {
    val times = (refreshRate / frameRate).roundToInt()
    return times.takeIf { it >= 1 && abs(refreshRate / it - frameRate) <= TOLERANCE_HZ }
}

internal fun ScreenMode.sameSize(other: ScreenMode) = width == other.width && height == other.height

/** The tolerance for each frame: 0.01 Hz keeps 23.976 apart from 24, and accepts 23.976025 for 23.976. */
private const val TOLERANCE_HZ = 0.01f

private fun Display.Mode.toScreenMode() = ScreenMode(modeId, physicalWidth, physicalHeight, refreshRate)

/** The display's modes, for frame-rate matching and for Stream info. */
fun Display.screenModes() = ScreenModes(currentScreenMode(), supportedModes.map { it.toScreenMode() })

/** The display's mode now. */
fun Display.currentScreenMode() = mode.toScreenMode()

/**
 * The frame rate of the chosen video track; null when it is not known (Format.NO_VALUE, which is usual on live TS), or
 * when the chosen tracks do not agree (an adaptive stream whose versions have different rates).
 */
fun videoFrameRate(tracks: Tracks): Float? = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
    .flatMap { group -> (0 until group.length).filter(group::isTrackSelected).map { group.getTrackFormat(it).frameRate } }
    .filter { it > 0f }
    .distinct()
    .singleOrNull()

/**
 * Asks [window] for the display mode that fits each video, and gives back the window's own choice at the end
 * ([restore]). Before the first change, the window's choice is kept: it is normally 0 (no choice), which lets the
 * system use its default mode again.
 */
class FrameRateMatch(private val window: Window, private val display: Display) {
    private var before: Int? = null

    /** When [match] last asked for another mode (SystemClock.elapsedRealtime), or null if it did not. */
    private var askedAt: Long? = null

    /**
     * True when a pause of [reason] comes from the last change of mode. While the TV changes its refresh rate, HDMI
     * connects again, and Android tells the player that the sound is "becoming noisy", as when headphones are unplugged.
     * The player pauses for that, so a video whose rate changed started paused (the owner, 2026-12-04).
     */
    fun pausedBySwitch(reason: Int): Boolean {
        if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) return false
        val switched = askedAt?.let { SystemClock.elapsedRealtime() - it <= SWITCH_MS } == true
        // Only the first after a change: headphones switched off just after it still pause the video.
        askedAt = null
        return switched
    }

    /**
     * Asks for the mode that fits [frameRate]. When the current mode fits, nothing changes. With no mode that fits, or a
     * rate not known, the window's own choice comes back ([restore]): the mode of the last video does not stay.
     */
    fun match(frameRate: Float?) {
        val modes = display.screenModes()
        if (frameRate != null && modes.fits(frameRate)) return
        val id = frameRate?.let(modes::choose) ?: return restore()
        val attributes = window.attributes
        if (attributes.preferredDisplayModeId == id) return
        if (before == null) before = attributes.preferredDisplayModeId
        attributes.preferredDisplayModeId = id
        window.attributes = attributes
        askedAt = SystemClock.elapsedRealtime()
    }

    /** Gives back the window's own choice, if [match] changed it. */
    fun restore() {
        val choice = before ?: return
        before = null
        window.attributes = window.attributes.also { it.preferredDisplayModeId = choice }
        askedAt = SystemClock.elapsedRealtime()
    }

    private companion object {
        /** How long after a change of mode its "becoming noisy" can come: the TV can take a few seconds to change. */
        const val SWITCH_MS = 10_000L
    }
}

/**
 * While [on] gives true, the screen's refresh rate follows the frame rate of [player]'s video. When the player screen
 * closes (or the setting goes off), the screen's mode goes back to what it was. While off, it does nothing: no listener,
 * no work. [on] is read here, so that a change to it recomposes only this.
 */
@Composable
fun MatchFrameRate(player: Player?, on: () -> Boolean) {
    if (!on()) return
    val window = LocalActivity.current?.window
    val display = LocalView.current.display
    val match = remember(window, display) {
        if (window != null && display != null) FrameRateMatch(window, display) else null
    } ?: return
    DisposableEffect(match) { onDispose { match.restore() } }
    DisposableEffect(match, player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) = match.match(videoFrameRate(tracks))

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && match.pausedBySwitch(reason)) player?.play()
            }
        }
        player?.let {
            match.match(videoFrameRate(it.currentTracks))
            it.addListener(listener)
        }
        onDispose { player?.removeListener(listener) }
    }
}
