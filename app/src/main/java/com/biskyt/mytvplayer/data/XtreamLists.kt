package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.BuildConfig
import com.biskyt.mytvplayer.core.xtream.XtreamClient
import com.biskyt.mytvplayer.core.xtream.XtreamList
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads the long Xtream lists (live channels, films, series) of a refresh. Each list is downloaded to a file first.
 * When the files, the categories chosen and the app are the same as at the last refresh that wrote them, and the
 * stored rows are all still there, a read would change nothing: it is not read. Reading a list makes several kilobytes of
 * objects for each item, which is slow on a TV, and most refreshes find nothing new.
 */
class XtreamLists(private val categoryStore: CategoryStore, private val sums: ListSums, private val workDir: File) {
    /**
     * Reads the items of [type] in the included categories from [list], with [read], and gives each to [onItem]. Returns
     * the key to [save] once the items are written, or null when nothing changed (nothing is read then). [storedRows]:
     * the number of stored rows of [type] for the playlist.
     */
    @Suppress("LongParameterList") // the kinds of list differ only in these
    suspend fun <T> readIfChanged(
        playlistId: Long,
        type: String,
        client: XtreamClient,
        list: XtreamList,
        read: suspend (File, suspend (T) -> Unit) -> Int,
        categoryOf: (T) -> String,
        storedRows: suspend () -> Int,
        onItem: suspend (T) -> Unit
    ): Long? {
        val requests = categoryStore.requests(playlistId, type)
        val key = CRC32()
        key.update("${BuildConfig.VERSION_CODE}|$type|${requests?.included.orEmpty().sorted()}".toByteArray())
        val files = mutableListOf<File>()
        try {
            for (category in requests?.categories.orEmpty()) {
                val file = withContext(Dispatchers.IO) {
                    workDir.mkdirs()
                    // Lists left by a refresh that the system stopped part way.
                    val old = System.currentTimeMillis() - LEFT_OVER_MS
                    workDir.listFiles { f -> f.name.startsWith("list") && f.lastModified() < old }?.forEach { it.delete() }
                    File.createTempFile("list", ".json", workDir)
                }
                files += file
                val crc = client.download(list, category, file)
                key.update("|$category:$crc".toByteArray())
            }
            if (sums.matches(playlistId, type, key.value, storedRows())) return null
            // Items are checked in both cases: some panels ignore the category asked for and send everything.
            val included = requests?.included.orEmpty()
            files.forEach { file -> read(file) { item -> if (categoryOf(item) in included) onItem(item) } }
            return key.value
        } finally {
            withContext(Dispatchers.IO) { files.forEach { it.delete() } }
        }
    }

    /** After the items read with the [key] from [readIfChanged] are written, and [storedRows] are there now. */
    suspend fun save(playlistId: Long, type: String, key: Long, storedRows: Int) = sums.save(playlistId, type, key, storedRows)

    private companion object {
        const val LEFT_OVER_MS = 60 * 60_000L
    }
}

/**
 * The key of each list that a playlist's last refresh wrote (see XtreamLists), with the number of rows stored then. One
 * small file for each playlist and list, in the cache: if the system clears it, the next refresh reads every list again.
 * Simpler than a DataStore key: a write to the settings would make every screen that watches them update.
 */
class ListSums(private val dir: File) {
    private fun file(playlistId: Long, type: String) = File(dir, "$playlistId-$type")

    suspend fun matches(playlistId: Long, type: String, key: Long, storedRows: Int): Boolean = withContext(Dispatchers.IO) {
        val saved = try {
            file(playlistId, type).readText()
        } catch (_: IOException) {
            null // none saved yet
        }
        saved == "$key $storedRows"
    }

    suspend fun save(playlistId: Long, type: String, key: Long, storedRows: Int) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        // Whole or not at all: a half-written file must not match.
        val tmp = File.createTempFile("sum", ".tmp", dir)
        tmp.writeText("$key $storedRows")
        if (!tmp.renameTo(file(playlistId, type))) tmp.delete()
    }

    /** After [playlistId]'s address, login or proxy changed, or it was deleted: its next refresh reads every list. */
    suspend fun forget(playlistId: Long) = withContext(Dispatchers.IO) {
        dir.listFiles()?.filter { it.name.startsWith("$playlistId-") }?.forEach { it.delete() }
    }

    /** After the playlists were replaced (a backup restored). */
    suspend fun forgetAll() = withContext(Dispatchers.IO) {
        dir.listFiles()?.forEach { it.delete() }
    }
}
