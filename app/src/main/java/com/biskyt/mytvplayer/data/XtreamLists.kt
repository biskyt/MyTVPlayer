package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.core.xtream.XtreamClient
import com.biskyt.mytvplayer.core.xtream.XtreamList
import com.biskyt.mytvplayer.data.db.ListSumDao
import java.io.File
import java.util.zip.CRC32
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads the long Xtream lists (live channels, films, series) of a refresh. Each list is downloaded to a file first.
 * When the files, the categories chosen and the [FILING] are the same as at the last refresh that wrote them, a read
 * would change nothing: it is not read. Reading a list makes several kilobytes of objects for each item, which is slow
 * on a TV, and most refreshes find nothing new. The key of each list written is kept in the database (see
 * ListSumEntity).
 *
 * A list is saved whole to the cache before it is read, so the download and the reading no longer overlap. A changed
 * list takes the time of both, one after the other. This is necessary: the checksum must include the whole list before
 * the app can decide to read it.
 */
class XtreamLists(
    private val categoryStore: CategoryStore,
    private val sums: ListSumDao,
    private val workDir: File,
    /** Makes [workDir], and deletes the old files that it holds (see PlaylistRepository). */
    private val prepareWorkDir: () -> Unit,
) {
    /**
     * Reads the items of [type] in the included categories from [list], with [read], and gives each to [onItem]. Returns
     * the key to [save] once the items are written, or null when nothing changed (nothing is read then).
     */
    @Suppress("LongParameterList") // the kinds of list differ only in these
    suspend fun <T> readIfChanged(
        playlistId: Long,
        type: String,
        client: XtreamClient,
        list: XtreamList,
        read: suspend (File, suspend (T) -> Unit) -> Int,
        categoryOf: (T) -> String,
        onItem: suspend (T) -> Unit
    ): ListKey? {
        val requests = categoryStore.requests(playlistId, type)
        val included = requests?.included.orEmpty()
        val key = CRC32()
        key.update("$FILING|$type|${requests?.included.orEmpty().sorted()}".toByteArray())
        val files = mutableListOf<File>()
        try {
            withContext(Dispatchers.IO) { prepareWorkDir() }
            for (category in requests?.categories.orEmpty()) {
                val file = withContext(Dispatchers.IO) { File.createTempFile("list", ".json", workDir) }
                files += file
                val crc = client.download(list, category, file)
                key.update("|$category:$crc".toByteArray())
            }
            if (sums.key(playlistId, type) == key.value) return null
            // Before the first row is written: if this refresh stops part way, the old key must not match a later list.
            sums.forget(playlistId, type)
            // Items are checked in both cases: some panels ignore the category asked for and send everything.
            files.forEach { file -> read(file) { item -> if (categoryOf(item) in included) onItem(item) } }
            return ListKey(key.value, included)
        } finally {
            withContext(Dispatchers.IO) { files.forEach { it.delete() } }
        }
    }

    /**
     * Saves the [key] from [readIfChanged] once its items are written. Call it in the transaction that deletes the stale
     * rows of the list, so that a key is never saved for a write that did not complete. If the categories chosen changed
     * during the refresh (a category hidden deletes its rows), no key is saved: the next refresh reads the list.
     */
    suspend fun save(playlistId: Long, type: String, key: ListKey) {
        if (categoryStore.requests(playlistId, type)?.included.orEmpty() == key.included) sums.save(playlistId, type, key.value)
    }

    /** The key of a list that was read, and the categories included when it was read. */
    class ListKey(val value: Long, val included: Set<String>)

    private companion object {
        /**
         * How a list is read and filed. Bump it when the reading of a list (XtreamClient), the rows made from its items
         * or VodTitles.clean change: each playlist's lists are then read once more. The app's version is not in the key,
         * so an update that changes none of these reads no list again. 1: the first.
         */
        const val FILING = 1
    }
}
