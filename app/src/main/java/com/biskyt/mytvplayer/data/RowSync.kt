package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.core.net.ImageAddress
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
 * not list. A row is written when it is not equal to the stored row: the rows carry no time of writing, so a row
 * listed again unchanged is equal to the stored row. The functions below this class give the set-up of each table.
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
    /** The row to write in place of a listed row, from the stored row: it can keep what must not count as a change. */
    private val keep: (stored: E, listed: E) -> E = { _, listed -> listed },
) {
    private val listed = HashSet<Long>()
    private val batch = Batch(size, ::writeChanged, onFlush)

    /** The number of rows listed so far. */
    val count get() = batch.count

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
        val changed = latest.map { item -> old[id(item)]?.let { keep(it, item) } ?: item }.filter { item -> old[id(item)] != item }
        if (changed.isNotEmpty()) write(changed)
    }
}

/** Batches of 2,000 for films, series and episodes: an open grid reloads after each one that changes something. */
private const val VOD_BATCH = 2_000

/** Batches of 500 for channels. */
private const val CHANNEL_BATCH = 500

/**
 * Without [renewImages], a stored image address is kept when the listed one differs only in its key (see ImageAddress):
 * otherwise a provider that sends new keys with each list makes each refresh write every row again. A new picture for a
 * row is written at the next refresh that renews the keys.
 */
private fun <E> keepImage(renewImages: Boolean, url: (E) -> String?, withUrl: (E, String?) -> E): (E, E) -> E = { stored, listed ->
    if (!renewImages && ImageAddress.sameWithoutKey(url(stored), url(listed))) withUrl(listed, url(stored)) else listed
}

/** Writes a refresh's channels of [playlistId], only those new or changed. [renewImages]: see [keepImage]. */
internal fun AppDatabase.channelRows(playlistId: Long, renewImages: Boolean = true, onProgress: (Int) -> Unit): RowSync<ChannelEntity> =
    RowSync(
        CHANNEL_BATCH,
        ChannelEntity::streamId,
        { channels().byIds(playlistId, it) },
        channels()::upsert,
        { channels().ids(playlistId) },
        { channels().deleteIds(playlistId, it) },
        onProgress,
        keepImage(renewImages, ChannelEntity::logoUrl) { row, url -> row.copy(logoUrl = url) }
    )

/** Writes a refresh's movies of [playlistId], only those new or changed. [renewImages]: see [keepImage]. */
internal fun AppDatabase.movieRows(playlistId: Long, renewImages: Boolean = true, onProgress: (Int) -> Unit): RowSync<MovieEntity> =
    RowSync(
        VOD_BATCH,
        MovieEntity::streamId,
        { vod().moviesByIds(playlistId, it) },
        vod()::insertMovies,
        { vod().movieIds(playlistId) },
        { vod().deleteMovieIds(playlistId, it) },
        onProgress,
        keepImage(renewImages, MovieEntity::posterUrl) { row, url -> row.copy(posterUrl = url) }
    )

/** Writes a refresh's series of [playlistId], only those new or changed. [renewImages]: see [keepImage]. */
internal fun AppDatabase.seriesRows(playlistId: Long, renewImages: Boolean = true, onProgress: (Int) -> Unit): RowSync<SeriesEntity> =
    RowSync(
        VOD_BATCH,
        SeriesEntity::seriesId,
        { vod().seriesByIds(playlistId, it) },
        vod()::insertSeries,
        { vod().seriesIds(playlistId) },
        { vod().deleteSeriesIds(playlistId, it) },
        onProgress,
        keepImage(renewImages, SeriesEntity::coverUrl) { row, url -> row.copy(coverUrl = url) }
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
