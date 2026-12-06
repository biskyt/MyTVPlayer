package com.biskyt.mytvplayer.data

import androidx.annotation.StringRes
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What a background refresh is doing, for the small status line in the UI. */
sealed interface SyncState {
    data object Idle : SyncState

    /** [playlist]'s channels, [loaded] so far; [downloading] while their list downloads. */
    data class Channels(val playlist: String, val loaded: Int, val downloading: Boolean = false) : SyncState

    /** [playlist]'s movies and series, [loaded] so far of each. */
    data class Vod(val playlist: String, val loaded: VodCount = VodCount()) : SyncState
    data class Guide(val step: GuideStep) : SyncState

    /** Updates that run at the same time (see [UpdatesTogether]): the channels, the guide, then movies and series. */
    data class Together(val parts: List<SyncState>) : SyncState

    /** [message] is worked out when shown, so it's in the language shown then. */
    data class Failed(val error: Throwable, @param:StringRes val fallback: Int) : SyncState {
        val message: String get() = userMessage(error) ?: appString(fallback)
    }
}

/** A step of a guide update, put in words when shown (so in the language shown then); [fraction]: how far along, if known. */
sealed interface GuideStep {
    val fraction: Float?

    data class Downloading(val guide: String, override val fraction: Float? = null) : GuideStep

    data class Reading(val guide: String) : GuideStep {
        override val fraction: Float? get() = null
    }

    /** Matching channels to the guide: [done] of [total] (0 when not counted yet). */
    data class Matching(val done: Int = 0, val total: Int = 0) : GuideStep {
        override val fraction get() = if (total > 0) done.toFloat() / total else null
    }

    /** Loading programmes from [guide] (null: from the guide, unnamed). */
    data class Loading(val guide: String?, override val fraction: Float? = null) : GuideStep

    /** The [steps] of the guides that download at the same time, in the order they started. */
    data class Together(val steps: List<GuideStep>) : GuideStep {
        override val fraction: Float? get() = null
    }
}

/**
 * Runs channel and guide refreshes one at a time in the app's scope and reports progress. Within a refresh, movies and
 * series update at the same time as the channels and the guide when [together] says the device can do it.
 * Used both from the UI (e.g. after adding a playlist) and the daily background worker. The guide is updated for the
 * playlist in use: switching to another updates its guides that are out of date.
 */
class SyncManager(
    private val scope: CoroutineScope,
    private val playlists: PlaylistRepository,
    private val vod: VodRepository,
    private val epg: EpgRepository,
    private val settings: SettingsRepository,
    private val together: () -> Boolean = { false },
    /**
     * Waits for a sync between TVs that runs now (see ProgressSync.awaitRunning): it can change the categories to
     * download.
     */
    private val otherTvChoices: suspend () -> Unit = {},
    /** Keeps how the last run of each part went, for the "Last update" page. */
    private val stats: UpdateStatsStore? = null
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state.asStateFlow()

    /** The parts of an update. */
    private enum class Part { CHANNELS, GUIDE, VOD }

    /**
     * The parts that run now: [state] shows them all, in the order of [Part]. When none runs, it stays as it is until
     * the update ends.
     */
    private val parts = RunningParts<Part, SyncState>(SyncState::Together, naturalOrder()) { _state.value = it }

    /** Runs [block] as [part]; it shows its progress with the function that it gets. */
    private suspend fun <T> runPart(part: Part, block: suspend (show: (SyncState) -> Unit) -> T): T = parts.run(part, block)

    /** [block], recorded in [stats] with [record] (see UpdateStatsStore.measure). */
    private suspend fun <T> measured(record: UpdateStats.(PartStats, T?) -> UpdateStats, block: suspend () -> T): T =
        if (stats == null) block() else stats.measure(record, block)

    init {
        // Not the playlist in use at start: only a switch to another (from any screen), which stops the old one's work.
        // collectLatest: a further switch also stops this one's guide update.
        scope.launch {
            settings.activePlaylistId.drop(1).collectLatest { id ->
                running?.takeIf { it.first != id }?.second?.cancel()
                updateOutOfDateGuides(id, newChannels = true)
            }
        }
    }

    /**
     * Refreshes a playlist's channels, then the guide. Movies and series (the slowest) update after the guide, or at the
     * same time as the channels and the guide when [together] allows it.
     */
    fun refresh(playlistId: Long): Job = scope.launch { refreshNow(playlistId) }

    fun refreshAll(): Job = scope.launch { refreshAllNow() }

    /**
     * The playlist in use: its channels, then its guides that are out of date (as they are a day on; one just loaded, e.g.
     * by switching to the playlist, isn't loaded again), and its movies and series (see [refresh]). The guides do not wait
     * for movies and series (the owner, 2026-12-06). Playlists not in use are left alone.
     */
    suspend fun refreshAllNow() {
        inUse().forEach { refreshNow(it, Guides.OUT_OF_DATE) }
    }

    /** The guides that an update of a playlist downloads after its channels. */
    enum class Guides {
        /** Every guide of the playlist. */
        ALL,

        /** Those out of date, and the channels new since the last update matched to the others as last downloaded. */
        OUT_OF_DATE,

        /** None: they follow by another way (see [switchTo]). */
        NONE
    }

    /**
     * After switching to [playlistId] on the Playlists screen: updates its channels, movies and series (its guides, and
     * stopping the old one's work, follow the setting: see init).
     */
    fun switchTo(playlistId: Long): Job = scope.launch { refreshNow(playlistId, Guides.NONE) }

    /** After the order of [playlistId]'s guides changed: matches its channels again (see EpgRepository.rematch). */
    suspend fun rematchGuides(playlistId: Long): Result<Map<Long, String>> = attempt(R.string.common_match_failed) {
        ifInUse(playlistId) { runPart(Part.GUIDE) { show -> epg.rematch(playlistId) { show(SyncState.Guide(it)) } } }.orEmpty()
    }

    /** Runs [block] while no refresh is running, e.g. replacing everything from a backup. */
    suspend fun <T> whileIdle(block: suspend () -> T): T = mutex.withLock { block() }

    /**
     * [refresh], waiting for it: the outcome is returned (with the error of each guide that couldn't be loaded, by source
     * id, as [updateGuide]), and also shows in [state].
     */
    suspend fun refreshNow(playlistId: Long, guides: Guides = Guides.ALL): Result<Map<Long, String>> =
        attempt(R.string.data_refresh_failed) {
            ifInUse(playlistId) { refreshPlaylist(playlistId, guides) }.orEmpty()
        }

    private suspend fun refreshPlaylist(playlistId: Long, guides: Guides): Map<Long, String> {
        val p = playlists.get(playlistId)
        val sameTime = p != null && !vod.needsChannelsFirst(p) && together()
        // A failure of one part doesn't stop the other. The first failure shows when both have ended.
        return supervisorScope {
            val movies = if (sameTime) async { syncVod(playlistId, afterOtherTvs = true) } else null
            val guideErrors = try {
                liveTv(playlistId, p?.name.orEmpty(), guides)
            } finally {
                movies?.join()
            }
            // Read again (by syncVod): updating the channels stores to the playlist (its account, M3U state).
            if (movies != null) movies.await() else syncVod(playlistId, afterOtherTvs = true)
            guideErrors
        }
    }

    /**
     * The channels, then the [guides] (their channels are matched to them). The guides that are out of date update also
     * when the channels fail (they can come from another server), and the channels' failure is thrown after them.
     */
    @Suppress("TooGenericExceptionCaught") // thrown again after the guides
    private suspend fun liveTv(playlistId: Long, name: String, guides: Guides): Map<Long, String> {
        val failure = try {
            channels(playlistId, name)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (guides != Guides.OUT_OF_DATE) throw e
            e
        }
        val errors = when (guides) {
            Guides.ALL -> importGuide(listOf(playlistId))
            Guides.OUT_OF_DATE -> importGuide(listOf(playlistId), outOfDate = true, newChannels = true)
            Guides.NONE -> emptyMap()
        }
        failure?.let { throw it }
        return errors
    }

    /** The channels, recorded as a start for [refreshChannels]. */
    private suspend fun channels(playlistId: Long, name: String) {
        // Before the categories are read: a request made before this is covered by this update, if it ends well.
        val turn = turns.incrementAndGet()
        var took: Long? = null
        measured({ part, count: Int? -> copy(channels = part.copy(channels = count, downloadMs = took)) }) {
            runPart(Part.CHANNELS) { show ->
                show(SyncState.Channels(name, 0, downloading = true))
                playlists.syncChannels(playlistId, onDownloaded = { ms ->
                    took = ms
                    show(SyncState.Channels(name, 0))
                }) { show(SyncState.Channels(name, it)) }
            }
        }
        started.merge(playlistId to Part.CHANNELS, turn, ::maxOf)
    }

    /**
     * Updates the guide of the playlist in use now, with this update's own outcome (another refresh may change [state]
     * straight after): the error of each guide that couldn't be loaded, by source id. With [only], just that guide is
     * downloaded (e.g. one just added); the others are used as last loaded.
     */
    suspend fun updateGuide(only: Long? = null): Result<Map<Long, String>> = attempt(R.string.common_guide_update_failed) {
        inUse().firstOrNull()?.let { id -> ifInUse(id) { importGuide(listOf(id), only) } }.orEmpty()
    }

    /**
     * Updates those of [playlistId]'s guides that are out of date, if any (as [updateGuide]); none if it's not in use.
     * With [newChannels], the channels new since the last update are matched to the guides as last downloaded too.
     */
    suspend fun updateOutOfDateGuides(playlistId: Long, newChannels: Boolean = false): Result<Map<Long, String>> =
        attempt(R.string.common_guide_update_failed) {
            ifInUse(playlistId) { importGuide(listOf(playlistId), outOfDate = true, newChannels = newChannels) }.orEmpty()
        }

    /**
     * After the ticked categories of [types] changed: the channels when live TV's did (see [refreshChannels]), and movies
     * and series when theirs did. With [guides] (a guide switched on), the guides that are out of date too. With
     * [rematch] (the guides' order changed), the channels are matched to them again.
     */
    fun refreshFor(playlistId: Long, types: Set<String>, guides: Boolean = false, rematch: Boolean = false): List<Job> = listOfNotNull(
        when {
            CAT_LIVE in types -> refreshChannels(playlistId, vodToo = types.size > 1)
            types.isNotEmpty() -> refreshVod(playlistId)
            else -> null
        },
        if (guides && CAT_LIVE !in types) scope.launch { updateOutOfDateGuides(playlistId) } else null,
        if (rematch) scope.launch { rematchGuides(playlistId) } else null,
    )

    /**
     * Only movies and series (after their categories change). Not when an update of them started after this request:
     * that update used the categories as they are now.
     */
    fun refreshVod(playlistId: Long): Job = unlessCovered(playlistId, Part.VOD, R.string.data_vod_failed) { syncVod(playlistId) }

    /**
     * Only the channels (after live TV's categories change), then the guide: the new channels are matched to the guides
     * as last downloaded, and only the guides that are out of date download. Not when an update of the channels started
     * after this request (see [refreshVod]). Movies and series update after the channels with [vodToo] (their
     * categories changed too), or for an M3U playlist (see VodRepository.needsChannelsFirst).
     */
    fun refreshChannels(playlistId: Long, vodToo: Boolean = false): Job =
        unlessCovered(playlistId, Part.CHANNELS, R.string.data_refresh_failed) {
            val p = playlists.get(playlistId)
            liveTv(playlistId, p?.name.orEmpty(), Guides.OUT_OF_DATE)
            if (vodToo || (p != null && vod.needsChannelsFirst(p))) syncVod(playlistId)
        }

    /** [block] for [playlistId] in use, unless an update of [part] that started after this request ended well. */
    private fun unlessCovered(playlistId: Long, part: Part, @StringRes failure: Int, block: suspend () -> Unit): Job {
        val asked = turns.incrementAndGet()
        return scope.launch {
            guarded(failure) { ifInUse(playlistId) { if ((started[playlistId to part] ?: 0) < asked) block() } }
        }
    }

    /** Counts the requests for a part, and the starts of its updates, in one order (see [refreshVod]). */
    private val turns = AtomicLong()

    /** The turn (see [turns]) when the last update of each playlist's part that ended well started. */
    private val started = ConcurrentHashMap<Pair<Long, Part>, Long>()

    /** The playlist whose work is running now, and that work: a switch to another playlist stops it. */
    @Volatile private var running: Pair<Long, Job>? = null

    /**
     * [block], the work for [playlistId], when it's the playlist in use (null, without running it, for one that isn't:
     * those are left alone). A switch to another playlist stops it (see init), and the caller then gets null: the work
     * runs in a job of its own, so the caller (e.g. the daily refresh's housekeeping after it) carries on.
     */
    private suspend fun <T> ifInUse(playlistId: Long, block: suspend () -> T): T? {
        if (settings.current().activePlaylistId != playlistId) return null
        // A job of the app's scope: it does not get the caller's priority by itself.
        val job = scope.async(UpdatePriority) { block() }
        val work = playlistId to job
        running = work
        try {
            return job.await()
        } catch (e: CancellationException) {
            if (job.isCancelled && currentCoroutineContext().isActive) return null // stopped by a switch
            throw e
        } finally {
            job.cancel() // the caller stopped waiting: the work stops too (a no-op once it has finished)
            if (running === work) running = null
        }
    }

    /**
     * With [afterOtherTvs] (a whole refresh, as when the app opens), it waits first for a sync between TVs that runs: the
     * categories to download can change with the user's choices on other TVs. Since 1.50.0 movies and series start with
     * the channels, at the same time as that sync. Not for long: a slow sync must not hold up the updates. A refresh of
     * movies and series alone (after a change of categories) does not wait: its own change starts a sync too.
     */
    private suspend fun syncVod(playlistId: Long, afterOtherTvs: Boolean = false) {
        if (afterOtherTvs) withTimeoutOrNull(OTHER_TVS_WAIT_MS) { otherTvChoices() }
        // Before the categories are read: a request made before this is covered by this update, if it ends well.
        val turn = turns.incrementAndGet()
        val p = playlists.get(playlistId) ?: return
        // The last count of each list read. A list that did not change is not read again, and has none.
        var read: VodCount? = null
        // An M3U playlist without movie or series playlists still syncs: to clear any it had before.
        measured({ part, took: Long? ->
            copy(vod = part.copy(movies = read?.movies?.count, series = read?.series?.count, downloadMs = took))
        }) {
            runPart(Part.VOD) { show ->
                // For Xtream, shown once a list starts: not while it waits for its server's other downloads (see ServerSlots).
                vod.sync(p, onStart = { if (p.hasVod) show(SyncState.Vod(p.name)) }) {
                    read = it
                    show(SyncState.Vod(p.name, it))
                }
            }
        }
        started.merge(playlistId to Part.VOD, turn, ::maxOf)
    }

    private suspend fun importGuide(
        playlistIds: List<Long>,
        only: Long? = null,
        outOfDate: Boolean = false,
        newChannels: Boolean = false
    ): Map<Long, String> {
        // The guides read; none when the update found them all up to date, which leaves the last stats as they were.
        var read: List<Long>? = null
        return measured({ part, _: Map<Long, String>? ->
            val ids = read
            // No ids: no guide update ran (or it failed before it started), so the last one's stats stay.
            if (ids == null) this else copy(guide = part, guides = ids.mapNotNull { id -> epg.times.value[id]?.let { GuideStats(id, it) } })
        }) {
            runPart(Part.GUIDE) { show ->
                epg.importAll(playlistIds, GuideRun(only, outOfDate, newChannels), onRun = { read = it }) { show(SyncState.Guide(it)) }
            }
        }
    }

    /** The playlist in use, if there's one. */
    private suspend fun inUse(): List<Long> = listOfNotNull(settings.current().activePlaylistId.takeIf { it != 0L })

    /** [attempt] when only the state needs to show the outcome. */
    private suspend fun <T> guarded(@StringRes failure: Int, block: suspend () -> T): T? = attempt(failure, block).getOrNull()

    /**
     * Runs one refresh at a time; any failure (network, bad data, full storage) is shown in [state] and returned
     * (with its message for the user), never allowed to crash the app.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> attempt(@StringRes failure: Int, block: suspend () -> T): Result<T> = mutex.withLock {
        try {
            // At a lower priority than playback and the screens (see UpdatePriority).
            Result.success(withContext(UpdatePriority) { block() }.also { _state.value = SyncState.Idle })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failed = SyncState.Failed(e, failure)
            _state.value = failed
            Result.failure(Exception(failed.message, e))
        }
    }

    private companion object {
        /** The longest that movies and series wait for a sync between TVs that runs (see syncVod). */
        const val OTHER_TVS_WAIT_MS = 20_000L
    }
}
