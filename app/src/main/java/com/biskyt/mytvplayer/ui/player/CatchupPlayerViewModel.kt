package com.biskyt.mytvplayer.ui.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.core.m3u.M3uCatchup
import com.biskyt.mytvplayer.core.player.OverlayState
import com.biskyt.mytvplayer.core.xtream.CatchupListing
import com.biskyt.mytvplayer.core.xtream.CatchupProgramme
import com.biskyt.mytvplayer.data.CatchupRepository
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.ChannelProgramme
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.proxy
import com.biskyt.mytvplayer.ui.Screen
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A catch-up channel as it was from a moment in the past: like watching the channel live, only earlier. The stream
 * runs on from one programme into the next up to the present (then it switches to live). Skipping reopens the
 * stream at the new moment, as timeshift streams often can't seek.
 */
class CatchupPlayerViewModel(
    c: AppContainer,
    appContext: Context,
    private val screen: Screen.CatchupPlayer,
    private val clock: () -> Long = System::currentTimeMillis
) : ChannelPlayerViewModel(c, appContext, screen.playlistId, screen.filter, screen.kinds) {
    /** The programme being watched (moves on as playback crosses into the next one). */
    var programme by mutableStateOf<CatchupProgramme?>(null)
        private set

    /** The moment on screen, updated while the controls are up. */
    var at by mutableLongStateOf(screen.startMs ?: clock())
        private set

    /** The programme after [programme], as live TV shows what is next. */
    val upNext: CatchupProgramme?
        get() = programme?.let { p -> listing?.programmes?.firstOrNull { it.startMs >= p.stopMs } }

    /** The programme being watched, for the controls and About, as live TV's now. */
    override val about: ChannelProgramme?
        get() = programme?.let { ChannelProgramme(screen.streamId, it.startMs, it.stopMs, it.title, null, it.description) }

    /** Another channel plays live in this one's place. */
    override fun watch(streamId: Long) = goTo(liveScreen(streamId))

    /** A past programme in the channel guide: this channel's catch-up goes there; another's opens in this one's place. */
    override fun watchFromGuide(startMs: Long) {
        if (guide.shownId != screen.streamId) return super.watchFromGuide(startMs)
        closeGuide()
        open(startMs)
    }

    override val failureMessage = R.string.player_failure_catchup

    private var playlist: PlaylistEntity? = null
    private var listing: CatchupListing? = null

    /** The moment the current stream starts at; the player's position counts from there. */
    private var openedAt = 0L
    private var tickJob: Job? = null

    // Declared before init: its start can run at once (viewModelScope's Main.immediate), and it uses these.
    /** How far into the stream that opened to skip once it can play: to the second asked for, inside its minute. */
    private var skip = 0L

    /** Where the stream skipped to (0: it did not skip). */
    private var skippedTo = 0L

    /** Set when a stream failed straight after its skip: the provider's streams are then opened with no skip. */
    private var skipFails = false

    /** Skips into a stream that opened at the start of its minute, if the stream can be skipped in. */
    private val skipOnReady = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            val player = engine?.player ?: return
            if (state != Player.STATE_READY || skip < MIN_SKIP_MS) return
            if (player.isCurrentMediaItemSeekable) {
                player.seekTo(skip)
                skippedTo = skip
            }
            skip = 0
        }
    }

    init {
        // From the live channel by ◀: why the picture pauses, for as long as catch-up loads. Focus stays on the play
        // bar, where ◀ ▶ go on skipping (the owner, 2026-11-23).
        if (screen.switched) {
            showWhileLoading(appString(R.string.player_catchup_switching))
            focusOnBar()
        }
        viewModelScope.launch {
            startEngine().player.addListener(skipOnReady)
            val p = c.playlists.get(screen.playlistId) ?: return@launch stop()
            val ch = c.channels.get(screen.playlistId, screen.streamId) ?: return@launch stop()
            playlist = p
            channel = ch
            guide.show(ch)
            try {
                val l = c.catchup.listing(p, ch)
                listing = l
                val start = screen.startMs ?: c.catchup.onNow(l)?.startMs
                if (start == null) fail(appString(R.string.player_catchup_nothing_to_start_over)) else open(start)
                startTicking()
            } catch (e: java.io.IOException) {
                fail(e.message)
            }
            guide.load()
        }
    }

    /** Where playback is now. */
    internal fun position(): Long = openedAt + (engine?.player?.currentPosition ?: 0)

    /** Opens the stream at [startMs] (a new stream: its failures so far are forgotten, unless [again]). */
    private fun open(startMs: Long, again: Boolean = false) {
        val p = playlist ?: return
        val ch = channel ?: return
        val l = listing ?: return
        if (startMs >= clock() - LIVE_MARGIN_MS) watchLive() else play(p, ch, l, startMs, again)
    }

    private fun play(p: PlaylistEntity, ch: ChannelEntity, l: CatchupListing, startMs: Long, again: Boolean) {
        // The stream starts at the start of its minute: counted from there, the time shown is right, and once it can
        // play, it skips to the second asked for (see skipOnReady), so a reconnect replays nothing.
        openedAt = c.catchup.streamStart(p, l, startMs)
        skip = if (skipFails) 0 else startMs - openedAt
        skippedTo = 0
        at = startMs
        programme = programmeAt(startMs)
        if (!again) resetForNewStream()
        // An M3U channel whose catch-up address can't be made: say so, as for any stream that won't play.
        val url = try {
            c.catchup.url(p, ch, l, startMs)
        } catch (e: java.io.IOException) {
            return fail(e.message)
        }
        // Xtream archives are MPEG-TS; M3U ones may be either (told by the address when it can), and may need the
        // channel's headers.
        val hls = if (p.isM3u) M3uCatchup.isHls(url, ch.streamUrl.orEmpty(), ch.catchupType.orEmpty()) else false
        engine?.play(url, hls = hls, userAgent = ch.userAgent, referrer = ch.referrer, proxy = p.proxy)
        if (!again) showControls(forSkip = screen.switched)
    }

    /** How long the stream played, from where it skipped to. */
    private fun playedMs() = (engine?.player?.currentPosition ?: 0) - skippedTo

    /** The programme on at [t]. */
    fun programmeAt(t: Long) = listing?.programmes?.lastOrNull { it.startMs <= t }

    /** Keeps the title and timeline on the programme being watched. */
    private fun startTicking() {
        tickJob?.cancel()
        tickJob = viewModelScope.launch {
            while (isActive) {
                val t = position()
                val current = programme
                if (current == null || t >= current.stopMs || t < current.startMs) programme = programmeAt(t)
                if (overlay == OverlayState.CONTROLS) at = t
                delay(TICK_MS)
            }
        }
    }

    override fun onControlsShown() {
        if (openedAt != 0L) at = position()
    }

    /** Skipping moves between the channel's oldest catch-up (or where it is, if older) and now (where it goes live). */
    override fun scrubBounds(): Pair<LongRange, Long>? {
        val ch = channel ?: return null
        if (listing == null || openedAt == 0L) return null // nothing playing yet
        val now = clock()
        val position = position()
        return minOf(now - ch.archiveDays * CatchupRepository.DAY_MS, position)..now to position
    }

    /** Reopens the stream at the new moment. */
    override fun playFrom(ms: Long) = open(ms)

    fun fromStart() {
        programme?.let { open(it.startMs) }
    }

    fun watchLive() = watch(screen.streamId)

    /**
     * The stream ran out: carry on from where it stopped (some providers cap how long one runs), or go live. A stream
     * that ends almost at once won't do better if asked again.
     */
    override fun onEnded() {
        if (playedMs() < MIN_PLAYED_MS) fail() else open(position())
    }

    // Coming back to the app, or trying again after an error, carries on from where playback was (the same address
    // would start again from where it first opened).
    private var resumeAt: Long? = null

    override fun onAppHidden() {
        // Not before a stream has opened (its position would count from 1970): coming back then plays what opens.
        resumeAt = position().takeIf { openedAt != 0L }
        super.onAppHidden()
    }

    override fun resume() {
        val t = resumeAt ?: return super.resume()
        resumeAt = null
        if (!exit) open(t)
    }

    override fun retry() = open(position())

    /** The stream failed: its address again, at the moment it got to (the same address would start where it first opened). */
    override fun reconnect() {
        if (skippedTo > 0 && playedMs() < MIN_SKIP_MS) skipFails = true
        open(position(), again = true)
    }

    override fun stop() {
        tickJob?.cancel()
        super.stop()
    }

    internal companion object {
        private const val TICK_MS = 1_000L

        private const val MIN_PLAYED_MS = 10_000L

        /** A skip into a stream shorter than this is not worth a seek. */
        private const val MIN_SKIP_MS = 1_000L

        /** Closer than this to now is live. */
        const val LIVE_MARGIN_MS = 2 * 60_000L
    }
}
