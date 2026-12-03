package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.data.db.MAX_SQL_ARGS

/**
 * Writes the rows of one table from a refresh in batches, as [Batch] does, but only the rows that are new or changed.
 * Most rows are the same as at the last refresh, and writes are slow on the flash storage of a TV. Each write also makes
 * the open lists read the table again. After the last batch, [deleteStale] deletes the stored rows that the refresh did
 * not list.
 */
class RowSync<E>(
    size: Int,
    private val id: (E) -> Long,
    /** The stored rows with these ids (at most MAX_SQL_ARGS). */
    private val stored: suspend (List<Long>) -> List<E>,
    /** Whether a stored row is the same as a new one, apart from when it was written. */
    private val same: (stored: E, new: E) -> Boolean,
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
        val changed = latest.filter { item -> old[id(item)]?.let { same(it, item) } != true }
        if (changed.isNotEmpty()) write(changed)
    }
}
