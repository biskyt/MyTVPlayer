package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.EpisodeEntity
import com.biskyt.mytvplayer.data.db.MAX_SQL_ARGS
import com.biskyt.mytvplayer.data.db.MovieEntity
import com.biskyt.mytvplayer.data.db.SeriesEntity

/**
 * Writes the rows of one table from a refresh in batches, as [Batch] does, but only the rows that are new or changed.
 * Most rows are the same as at the last refresh, and writes are slow on the flash storage of a TV. Each write also makes
 * the open lists read the table again. After the last batch, [deleteStale] deletes the stored rows that the refresh did
 * not list. A row is written when it is not equal to the stored row: the rows carry no time of writing (see
 * MovieEntity.syncStamp). The functions below this class give the set-up of each table.
 */
class RowSync<E>(
    size: Int,
    private val id: (E) -> Long,
    /** The stored rows with these ids (at most MAX_SQL_ARGS). */
    private val stored: suspend (List<Long>) -> List<E>,
    private val write: suspend (List<E>) -> Unit,
    /** The ids of every stored row. */
    private val storedIds: suspend () -> List<Long>,
    /** Deletes the rows with these ids (at most MAX_SQL_ARGS). */
    private val delete: suspend (List<Long>) -> Unit,
    onFlush: (Int) -> Unit = {},
) {
    private val listed = HashSet<Long>()
    private val batch = Batch(size, ::writeChanged, onFlush)

    /** The number of rows listed so far. */
    val count get() = batch.count

    /** The number of different rows listed so far: after [deleteStale], the number of rows stored. */
    val rows get() = listed.size

    suspend fun add(item: E) {
        listed += id(item)
        batch.add(item)
    }

    suspend fun flush() = batch.flush()

    /** Deletes the stored rows that this refresh did not list. Call it in the transaction that updates the counts. */
    suspend fun deleteStale() = storedIds().filter { it !in listed }.chunked(MAX_SQL_ARGS).forEach { delete(it) }

    private suspend fun writeChanged(items: List<E>) {
        // When the provider lists an id two times, the last one counts, as when every row was written in order.
        val latest = items.associateBy(id).values
        val old = latest.map(id).chunked(MAX_SQL_ARGS).flatMap { stored(it) }.associateBy(id)
        val changed = latest.filter { item -> old[id(item)] != item }
        if (changed.isNotEmpty()) write(changed)
    }
}

/** Batches of 2,000 for films, series and episodes: an open grid reloads after each one that changes something. */
private const val VOD_BATCH = 2_000

/** Batches of 500 for channels. */
private const val CHANNEL_BATCH = 500

/** Writes a refresh's channels of [playlistId], only those new or changed. */
internal fun AppDatabase.channelRows(playlistId: Long, onProgress: (Int) -> Unit): RowSync<ChannelEntity> = RowSync(
    CHANNEL_BATCH,
    ChannelEntity::streamId,
    { channels().byIds(playlistId, it) },
    channels()::upsert,
    { channels().ids(playlistId) },
    { channels().deleteIds(playlistId, it) },
    onProgress
)

/** Writes a refresh's movies of [playlistId], only those new or changed. */
internal fun AppDatabase.movieRows(playlistId: Long, onProgress: (Int) -> Unit): RowSync<MovieEntity> = RowSync(
    VOD_BATCH,
    MovieEntity::streamId,
    { vod().moviesByIds(playlistId, it) },
    vod()::insertMovies,
    { vod().movieIds(playlistId) },
    { vod().deleteMovieIds(playlistId, it) },
    onProgress
)

/** Writes a refresh's series of [playlistId], only those new or changed. */
internal fun AppDatabase.seriesRows(playlistId: Long, onProgress: (Int) -> Unit): RowSync<SeriesEntity> = RowSync(
    VOD_BATCH,
    SeriesEntity::seriesId,
    { vod().seriesByIds(playlistId, it) },
    vod()::insertSeries,
    { vod().seriesIds(playlistId) },
    { vod().deleteSeriesIds(playlistId, it) },
    onProgress
)

/** Writes a refresh's episodes of [playlistId] (M3U series only), only those new or changed. */
internal fun AppDatabase.episodeRows(playlistId: Long): RowSync<EpisodeEntity> = RowSync(
    VOD_BATCH,
    EpisodeEntity::episodeId,
    { vod().episodesByIds(playlistId, it) },
    vod()::insertEpisodes,
    { vod().episodeIds(playlistId) },
    { vod().deleteEpisodeIds(playlistId, it) }
)
