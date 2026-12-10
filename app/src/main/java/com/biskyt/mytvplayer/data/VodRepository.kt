package com.biskyt.mytvplayer.data

import android.util.LruCache
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import com.biskyt.mytvplayer.core.vod.VodTitles
import com.biskyt.mytvplayer.core.xtream.EpisodeInfo
import com.biskyt.mytvplayer.core.xtream.SeriesDetails
import com.biskyt.mytvplayer.core.xtream.VodDetails
import com.biskyt.mytvplayer.core.xtream.XtreamCategory
import com.biskyt.mytvplayer.core.xtream.XtreamClient
import com.biskyt.mytvplayer.core.xtream.XtreamList
import com.biskyt.mytvplayer.core.xtream.XtreamMovie
import com.biskyt.mytvplayer.core.xtream.XtreamSeries
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.MovieEntity
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.SeriesEntity
import com.biskyt.mytvplayer.data.db.SyncTombstoneEntity
import com.biskyt.mytvplayer.data.db.VOD_EPISODE
import com.biskyt.mytvplayer.data.db.VOD_MOVIE
import com.biskyt.mytvplayer.data.db.VodCard
import com.biskyt.mytvplayer.data.db.VodFavouriteEntity
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** Which movies or series a grid shows. */
sealed interface VodFilter {
    data object All : VodFilter
    data object Favourites : VodFilter

    /** Movies by date added, series by date last updated. */
    data object Newest : VodFilter
    data class Category(val id: String) : VodFilter
}

/** Hears of changes to the watch progress, for the sync between TVs (see ProgressSync). */
interface ProgressListener {
    /** The sync is on: only then is what the user forgets kept, for the other TVs. */
    val on: Boolean

    /** [stopped]: playback stopped, or the user forgot something. */
    fun changed(stopped: Boolean)

    companion object {
        val NONE = object : ProgressListener {
            override val on = false

            override fun changed(stopped: Boolean) = Unit
        }
    }
}

/**
 * After progress is saved: nothing is kept for a restricted film or series while those are hidden from "Carry on
 * watching" (parental controls), and with [trim], only the newest rows are kept.
 */
internal suspend fun AppDatabase.keepProgressRules(playlistId: Long, trim: Boolean = true) {
    // Before the trim, so a restricted item doesn't push out one that is kept.
    parental().forgetProgress(playlistId)
    if (trim) vod().trimProgress(playlistId, KEEP_PROGRESS)
}

/** The most progress rows kept for each playlist. */
private const val KEEP_PROGRESS = 300

/**
 * Movies and series, from an Xtream account or an M3U playlist's movie and series playlists. The light lists are
 * stored for fast paging and filtering. Xtream details and episodes are fetched when a title is opened and kept
 * briefly in memory; M3U episodes are stored with their series, and M3U titles have no further details. [type]
 * arguments are CAT_MOVIE or CAT_SERIES, which double as the favourite kinds.
 */
class VodRepository(
    private val db: AppDatabase,
    private val playlists: PlaylistRepository,
    private val categoryStore: CategoryStore,
    private val progressListener: ProgressListener = ProgressListener.NONE,
    /** Keeps the user's changes for the sync between TVs. */
    private val log: ChoiceLog = ChoiceLog(db),
    /** Playback stopped, or the user forgot something: for the TV's home screen (see LauncherSync.republish). */
    private val onStopped: () -> Unit = {},
    /** The limit of downloads from each server (see ServerSlots). */
    private val serverSlots: ServerSlots = ServerSlots(),
) {
    private val vod = db.vod()
    private val categories = db.categories()
    private val m3u = M3uVod(db, playlists, categoryStore)

    // maxSize drops pages scrolled far away, so browsing tens of thousands of titles doesn't keep them all.
    private val paging = PagingConfig(pageSize = 48, prefetchDistance = 24, initialLoadSize = 72, enablePlaceholders = true, maxSize = 300)

    fun pageCards(type: String, playlistId: Long, filter: VodFilter, query: String): Flow<PagingData<VodCard>> {
        val q = likeArg(query)
        val movies = type == CAT_MOVIE
        return Pager(paging) {
            when (filter) {
                VodFilter.All -> if (movies) vod.pageMovies(playlistId, q) else vod.pageSeries(playlistId, q)
                VodFilter.Favourites -> if (movies) vod.pageMovieFavourites(playlistId, q) else vod.pageSeriesFavourites(playlistId, q)
                VodFilter.Newest -> if (movies) vod.pageMoviesByAdded(playlistId, q) else vod.pageSeriesByUpdated(playlistId, q)
                is VodFilter.Category ->
                    if (movies) vod.pageMovieCategory(playlistId, filter.id, q) else vod.pageSeriesCategory(playlistId, filter.id, q)
            }
        }.flow
    }

    /** Whether the playlist has any movies or series loaded. */
    suspend fun hasTitles(playlistId: Long) = vod.titleCount(playlistId) > 0

    fun observeCount(type: String, playlistId: Long) =
        if (type == CAT_MOVIE) vod.observeMovieCount(playlistId) else vod.observeSeriesCount(playlistId)

    fun observeCategories(playlistId: Long, type: String) = categories.observeIncluded(playlistId, type)

    suspend fun movie(playlistId: Long, id: Long) = vod.movie(playlistId, id)

    /**
     * The movie or series ([type]) with the same title as a TV programme, if the playlist has one. Looked up by the
     * title's longest word, so punctuation differences don't hide it, then compared in full. An all-ASCII word is
     * preferred, as SQLite ignores case only for ASCII letters ("Élite" stored, "élite" searched).
     */
    suspend fun findTitle(playlistId: Long, title: String, type: String): Long? {
        val key = VodTitles.key(title)
        val words = key.split(' ').filter { it.isNotEmpty() }
        val word = (words.filter { w -> w.all { it.code < 128 } }.ifEmpty { words }).maxByOrNull { it.length } ?: return null
        val q = likeArg(word)
        val found = if (type == CAT_MOVIE) vod.searchMovies(playlistId, q, FIND_LIMIT) else vod.searchSeries(playlistId, q, FIND_LIMIT)
        return found.firstOrNull { VodTitles.key(it.title) == key }?.id
    }

    /** Every movie or series ([type]) of the playlist that its lists show now (restricted ones hidden while locked). */
    suspend fun cards(playlistId: Long, type: String): List<VodCard> =
        if (type == CAT_MOVIE) vod.movieCards(playlistId) else vod.seriesCards(playlistId)

    suspend fun series(playlistId: Long, id: Long) = vod.series(playlistId, id)

    // --- favourites and progress ---

    fun observeFavourite(playlistId: Long, type: String, id: Long): Flow<Boolean> = vod.observeFavourite(playlistId, type, id)

    /** The favourite movies' or series' ids ([type] is CAT_MOVIE or CAT_SERIES). */
    fun observeFavouriteIds(playlistId: Long, type: String): Flow<List<Long>> = vod.observeFavouriteIds(playlistId, type)

    /** The first [limit] favourite movies or series ([type]), as listed. */
    fun observeFavouriteCards(playlistId: Long, type: String, limit: Int): Flow<List<VodCard>> =
        if (type == CAT_MOVIE) vod.observeMovieFavourites(playlistId, limit) else vod.observeSeriesFavourites(playlistId, limit)

    /** Favourite [type] (CAT_MOVIE or CAT_SERIES) [id]'s card, or null if it is not a favourite (any more). */
    suspend fun favouriteCard(playlistId: Long, type: String, id: Long): VodCard? =
        if (type == CAT_MOVIE) vod.movieFavourite(playlistId, id) else vod.seriesFavourite(playlistId, id)

    /** A new favourite goes at the end of the user's order. */
    suspend fun setFavourite(playlistId: Long, type: String, id: Long, favourite: Boolean) {
        val position = if (favourite) {
            db.withTransaction {
                (vod.lastFavouritePosition(playlistId, type) + 1).also {
                    vod.addFavourite(VodFavouriteEntity(playlistId, type, id, System.currentTimeMillis(), it))
                }
            }
        } else {
            vod.removeFavourite(playlistId, type, id)
            null
        }
        log.record(playlistId, ChoiceKinds.vodFavourite(type), id, position?.toString())
    }

    /** A favourite film or series ([type]) from another TV: as ChannelRepository.takeFavourite. */
    suspend fun takeFavourite(playlistId: Long, type: String, id: Long, position: Long?, at: Long) = db.withTransaction {
        when {
            position == null -> vod.removeFavourite(playlistId, type, id)
            id in vod.favouriteIds(playlistId, type) -> vod.setFavouritePosition(playlistId, type, id, position)
            else -> vod.addFavourite(VodFavouriteEntity(playlistId, type, id, at, vod.lastFavouritePosition(playlistId, type) + 1))
        }
    }

    /** The favourite movies' or series' ([type]) ids, in their order. */
    suspend fun favouriteOrder(playlistId: Long, type: String): List<Long> =
        if (type == CAT_MOVIE) vod.idsMovieFavourites(playlistId) else vod.idsSeriesFavourites(playlistId)

    /** Stores favourite movies' or series' ([type]) places in the order ([positions]: id to place). */
    suspend fun setFavouritePositions(playlistId: Long, type: String, positions: Map<Long, Long>) {
        db.withTransaction { positions.forEach { (id, position) -> vod.setFavouritePosition(playlistId, type, id, position) } }
        log.recordOrder(playlistId, ChoiceKinds.vodFavourite(type), positions)
    }

    suspend fun progress(playlistId: Long, kind: String, id: Long) = vod.progress(playlistId, kind, id)

    fun observeMovieProgress(playlistId: Long, id: Long) = vod.observeMovieProgress(playlistId, id)

    fun observeSeriesProgress(playlistId: Long, seriesId: Long) = vod.observeSeriesProgress(playlistId, seriesId)

    fun observeCarryOn(playlistId: Long, limit: Int = 12) = vod.observeCarryOn(playlistId, limit, WatchProgressEntity.FINISHED_FRACTION)

    /** [stopped]: playback stopped, or the user forgot something. */
    private fun changed(stopped: Boolean) {
        progressListener.changed(stopped)
        if (stopped) onStopped()
    }

    /**
     * Saves progress; [trim] (when playback stops) also drops the oldest rows beyond the cap, in the same write. A
     * finished episode with [next] after it puts that one on "Continue watching" in its place ([upNext]). Nothing is kept
     * for a restricted film or series while those are hidden from "Continue watching" (parental controls).
     */
    suspend fun saveProgress(p: WatchProgressEntity, trim: Boolean = false, next: EpisodeInfo? = null) {
        db.withTransaction { save(p, trim, next) }
        // Playback stopped (trim): a good moment to sync. During playback, a save only marks a change.
        changed(trim)
    }

    private suspend fun save(p: WatchProgressEntity, trim: Boolean, next: EpisodeInfo?) {
        vod.saveProgress(p)
        next?.takeIf { p.finished }?.let { upNext(p, it) }
        db.keepProgressRules(p.playlistId, trim)
    }

    /**
     * After [watched], its series' card is [next]: a row just newer than it, not started (or, started already, where
     * it got). Each later save of [watched] (the credits play on) writes it again, so it stays the newer.
     */
    private suspend fun upNext(watched: WatchProgressEntity, next: EpisodeInfo) {
        val saved = vod.progress(watched.playlistId, VOD_EPISODE, next.id)
        if (saved?.finished == true) return
        val row = saved ?: watched.copy(
            itemId = next.id,
            positionMs = 0,
            durationMs = next.runningMs ?: 0,
            season = next.season,
            episode = next.number,
            episodeTitle = next.title.ifBlank { null },
            hasNext = false
        )
        vod.saveProgress(row.copy(updatedAt = watched.updatedAt + 1))
    }

    /** Takes a movie, or a whole series, off "Continue watching": forgets how far it got (for a series, every episode). */
    suspend fun forgetProgress(p: WatchProgressEntity) {
        db.withTransaction {
            val series = p.seriesId
            if (series == null) {
                remember(p.playlistId, listOf(VOD_MOVIE to p.itemId))
                vod.deleteMovieProgress(p.playlistId, p.itemId)
            } else {
                // The whole series: on the other TVs, episodes this TV never had go too.
                remember(p.playlistId, listOf(CAT_SERIES to series))
                vod.deleteSeriesProgress(p.playlistId, series)
            }
        }
        changed(true)
    }

    /** Keeps what the user forgot (kind to id), so the other TVs forget it too. */
    private suspend fun remember(playlistId: Long, items: List<Pair<String, Long>>) {
        if (!progressListener.on) return
        val now = System.currentTimeMillis()
        vod.addTombstones(items.map { (kind, id) -> SyncTombstoneEntity(playlistId, kind, id, now) })
    }

    /**
     * Saves episode [e] of [seriesId] ([show], when known; [episodes] in order) as watched, as the player saves one
     * played to the end. Where to carry on moves past it, unless a later episode was watched more recently: an earlier
     * one marked watched doesn't take the place of the one being watched.
     */
    suspend fun markEpisodeWatched(playlistId: Long, seriesId: Long, show: SeriesEntity?, episodes: List<EpisodeInfo>, e: EpisodeInfo) {
        val index = episodes.indexOfFirst { it.id == e.id }
        val next = if (index < 0) null else episodes.getOrNull(index + 1)
        val rows = vod.seriesProgress(playlistId, seriesId)
        val latest = rows.filter { it.itemId != e.id }.maxByOrNull { it.updatedAt }
        val latestIndex = latest?.let { l -> episodes.indexOfFirst { it.id == l.itemId } } ?: -1
        val now = System.currentTimeMillis()
        // Its running time if known (else any: only the share played counts).
        val duration = rows.firstOrNull { it.itemId == e.id }?.durationMs?.takeIf { it > 0 }
            ?: e.runningMs ?: 1L
        val row = WatchProgressEntity(
            playlistId = playlistId,
            kind = VOD_EPISODE,
            itemId = e.id,
            positionMs = duration,
            durationMs = duration,
            updatedAt = if (latest != null && latestIndex > index) latest.updatedAt - 1 else now,
            // The provider's words only, as the player saves them.
            title = show?.title ?: e.title,
            imageUrl = show?.coverUrl ?: e.imageUrl,
            seriesId = seriesId,
            season = e.season,
            episode = e.number,
            episodeTitle = e.title.ifBlank { null },
            hasNext = next != null
        )
        // The next one is up only if this is now the latest watched.
        saveProgress(row, trim = true, next = next?.takeIf { latestIndex <= index })
    }

    /** Forgets how far one episode got: it shows as unwatched. */
    suspend fun forgetEpisode(playlistId: Long, episodeId: Long, next: EpisodeInfo? = null) {
        db.withTransaction {
            vod.deleteEpisodeProgress(playlistId, episodeId)
            // The one up after it goes too, if it never started.
            val upNext = next?.takeIf { vod.deleteUpNext(playlistId, it.id) > 0 }
            remember(playlistId, listOfNotNull(episodeId, upNext?.id).map { VOD_EPISODE to it })
        }
        changed(true)
    }

    // --- details (fetched when opened) ---

    private val movieDetails = LruCache<String, VodDetails>(DETAILS_CACHE)
    private val seriesDetails = LruCache<String, SeriesDetails>(DETAILS_CACHE)

    suspend fun movieDetails(p: PlaylistEntity, streamId: Long): VodDetails = if (p.isM3u) {
        M3uVod.NO_DETAILS
    } else {
        movieDetails["${p.id}:$streamId"]
            ?: withUserXtreamErrors { playlists.client(p).movieDetails(streamId) }.also { movieDetails.put("${p.id}:$streamId", it) }
    }

    suspend fun seriesDetails(p: PlaylistEntity, seriesId: Long): SeriesDetails = if (p.isM3u) {
        m3u.seriesDetails(p.id, seriesId)
    } else {
        seriesDetails["${p.id}:$seriesId"]
            ?: withUserXtreamErrors { playlists.client(p).seriesDetails(seriesId) }.also { seriesDetails.put("${p.id}:$seriesId", it) }
    }

    suspend fun movieUrl(p: PlaylistEntity, m: MovieEntity): String = m.streamUrl ?: playlists.client(p).movieUrl(m.streamId, m.extension)

    suspend fun episodeUrl(p: PlaylistEntity, episodeId: Long, extension: String): String = if (p.isM3u) {
        m3u.episodeUrl(p.id, episodeId)
    } else {
        playlists.client(p).episodeUrl(episodeId, extension)
    }

    // --- sync ---

    /**
     * Whether [p]'s movies and series must update after its channels: an M3U playlist's channel update can change its
     * movie and series playlists. An Xtream playlist's lists do not depend on its channels.
     */
    fun needsChannelsFirst(p: PlaylistEntity): Boolean = p.isM3u

    /**
     * Downloads the movie and series lists, only for included categories (by default those of the TV's
     * language/country, like live TV): from the Xtream account, or an M3U playlist's movie and series playlists.
     * [onStart] runs once: for Xtream, when the first list can start (see ServerSlots); for M3U, at once. [onProgress]
     * gets each list's step and count. Returns how long the downloads took: for Xtream, the longer of the two lists (they
     * download side by side); null when none was timed. After a failed try, only the try that ended is timed.
     */
    suspend fun sync(p: PlaylistEntity, onStart: () -> Unit = {}, onProgress: (VodCount) -> Unit = {}): Long? {
        if (p.isM3u) {
            onStart()
            return m3u.sync(p, onProgress)
        }
        val client = playlists.client(p)
        val started = AtomicBoolean()
        val failure = AtomicReference<java.io.IOException?>(null)
        // The progress of both lists, and the longest download. Set and told under one lock: otherwise one list's
        // progress, read before the other list set its own, could be told last, and the last count would be short.
        val lock = Any()
        var now = VodCount()
        var longest: Long? = null

        // Both lists at once (the owner, 2026-11-22): their downloads and reading go on side by side, on two of the TV's
        // cores. The database writes their batches one at a time.
        coroutineScope {
            // Each list on its own thread, as one of its server's downloads (see ServerSlots).
            fun list(movies: Boolean, block: suspend (onDownloaded: (Long?) -> Unit, onCount: (Int) -> Unit) -> Int) =
                launch(Dispatchers.IO) {
                    fun tell(change: (ListCount) -> ListCount, took: Long? = null) = synchronized(lock) {
                        now = now.with(movies, change)
                        if (took != null) longest = maxOf(longest ?: 0, took)
                        onProgress(now)
                    }
                    failure.guarded {
                        serverSlots.withSlot(p.server) {
                            if (started.compareAndSet(false, true)) onStart()
                            // A count from a try that failed is not kept (see ServerSlots).
                            tell({ ListCount(ListStep.DOWNLOADING) })
                            block({ took -> tell({ it.copy(step = ListStep.READING) }, took) }, { n -> tell({ it.copy(count = n) }) })
                        }
                    }
                    tell({ it.copy(step = ListStep.DONE) })
                }
            list(movies = true) { onDownloaded, onCount ->
                syncKind(
                    p.id,
                    CAT_MOVIE,
                    client,
                    client::movieCategories,
                    XtreamList.MOVIES,
                    client::movies,
                    XtreamMovie::categoryId,
                    { onProgress, renew -> db.movieRows(p.id, renew, onProgress) },
                    onDownloaded,
                    onCount
                ) { movieEntity(p.id, it) }
            }
            list(movies = false) { onDownloaded, onCount ->
                syncKind(
                    p.id,
                    CAT_SERIES,
                    client,
                    client::seriesCategories,
                    XtreamList.SERIES,
                    client::series,
                    XtreamSeries::categoryId,
                    { onProgress, renew -> db.seriesRows(p.id, renew, onProgress) },
                    onDownloaded,
                    onCount
                ) { seriesEntity(p.id, it) }
            }
        }
        failure.get()?.let { throw it }
        return longest
    }

    private fun movieEntity(playlistId: Long, m: XtreamMovie): MovieEntity {
        val clean = VodTitles.clean(m.name, series = false)
        return MovieEntity(
            playlistId, m.streamId, clean.title, clean.year, m.categoryId, m.posterUrl, m.rating, m.added, m.extension, m.number
        )
    }

    private fun seriesEntity(playlistId: Long, s: XtreamSeries): SeriesEntity {
        val clean = VodTitles.clean(s.name, series = true)
        return SeriesEntity(
            playlistId, s.seriesId, clean.title, s.year ?: clean.year, s.categoryId, s.coverUrl, s.rating, s.lastModified,
            s.number
        )
    }

    /** Runs one list on its own: a broken movie list doesn't stop series loading. The first failure is kept for after. */
    private suspend fun AtomicReference<java.io.IOException?>.guarded(block: suspend () -> Int) {
        try {
            block()
        } catch (e: java.io.IOException) {
            compareAndSet(null, e)
        }
    }

    /** One list (movies or series): categories, then the included items in batches, then what the provider dropped. */
    @Suppress("LongParameterList") // the two kinds differ only in these
    private suspend fun <T, E> syncKind(
        playlistId: Long,
        type: String,
        client: XtreamClient,
        fetchCategories: suspend () -> List<XtreamCategory>,
        list: XtreamList,
        read: suspend (InputStream, suspend (T) -> Unit) -> Int,
        categoryOf: (T) -> String,
        rows: (onProgress: (Int) -> Unit, renewImages: Boolean) -> RowSync<E>,
        onDownloaded: (Long?) -> Unit,
        onProgress: (Int) -> Unit,
        toEntity: (T) -> E
    ): Int {
        // Live-only accounts have no movie or series section (the request fails or returns nothing): nothing to do.
        val remote = runCatching { fetchCategories() }.getOrDefault(emptyList())
        if (remote.isEmpty()) return 0
        val categoriesChanged = categoryStore.store(playlistId, type, remote)
        val lists = playlists.lists
        val images = lists.images(playlistId, type)
        val batch = rows(onProgress, images.renew)
        val key = lists.readIfChanged(playlistId, type, client, list, read, categoryOf, onDownloaded = onDownloaded) {
            batch.add(toEntity(it))
        }
        batch.flush()
        // The counts can change only when the list was read or a category was written.
        if (key != null || categoriesChanged) {
            db.withTransaction {
                if (key != null) {
                    batch.deleteStale()
                    lists.save(playlistId, type, key, images)
                }
                categories.refreshCounts(playlistId, type)
            }
        }
        if (key != null) return batch.count
        // A list not read gives no progress count from its rows: report the stored count instead.
        return vod.titleCount(playlistId, type).also(onProgress)
    }

    private companion object {
        const val DETAILS_CACHE = 20
        const val FIND_LIMIT = 500
    }
}

/** An episode's running time, if the provider gives it. */
private val EpisodeInfo.runningMs: Long? get() = durationSec?.takeIf { it > 0 }?.times(1_000L)

/** The [movies] and [series] lists of a movie and series update, as far as they got. */
data class VodCount(val movies: ListCount = ListCount(), val series: ListCount = ListCount()) {
    /** With the [movies] list (else the series list) changed by [change]. */
    fun with(movies: Boolean, change: (ListCount) -> ListCount) =
        if (movies) copy(movies = change(this.movies)) else copy(series = change(series))
}

/** One list of a movie and series update: its [step], and the items read so far ([count], null: none counted). */
data class ListCount(val step: ListStep = ListStep.WAITING, val count: Int? = null)

/** How far a list got: it waits for its server's other downloads, downloads, is read, or has ended. */
enum class ListStep { WAITING, DOWNLOADING, READING, DONE }
