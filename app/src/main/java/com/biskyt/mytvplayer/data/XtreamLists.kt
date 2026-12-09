package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.core.xtream.XtreamClient
import com.biskyt.mytvplayer.core.xtream.XtreamList
import com.biskyt.mytvplayer.data.db.ListSumDao
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
 *
 * The files of a list need free space: some panels send the whole list for each category asked for, and films and
 * series refresh at the same time. When the cache has less than [RESERVE_BYTES] free, or a file cannot be written, the
 * refresh reads each list as it downloads, with no file. That refresh reads every list and saves no key.
 */
class XtreamLists(
    private val categoryStore: CategoryStore,
    private val sums: ListSumDao,
    private val workDir: File,
    /** Makes [workDir], and deletes the old files that it holds (see PlaylistRepository). */
    private val prepareWorkDir: () -> Unit,
    /** The free space in [workDir], in bytes. A test can give less. */
    private val freeSpace: (File) -> Long = File::getUsableSpace,
) {
    /**
     * Reads the items of [type] in the included categories from [list], with [read], and gives each to [onItem]. Returns
     * the key to [save] once the items are written, or null when nothing changed (nothing is read then). [extra] goes in
     * the key too: what else the rows made from the items depend on (for channels, the rules of their short names and the
     * names of their categories). [onDownloaded]
     * runs once the download ends, before any item is read: with how long the download took, or null when the list is
     * read as it downloads (too little space for its files).
     */
    @Suppress("LongParameterList") // the kinds of list differ only in these
    suspend fun <T> readIfChanged(
        playlistId: Long,
        type: String,
        client: XtreamClient,
        list: XtreamList,
        read: suspend (InputStream, suspend (T) -> Unit) -> Int,
        categoryOf: (T) -> String,
        extra: String = "",
        onDownloaded: (Long?) -> Unit = {},
        onItem: suspend (T) -> Unit
    ): ListKey? {
        val requests = categoryStore.requests(playlistId, type)
        val included = requests?.included.orEmpty()
        val categories = requests?.categories.orEmpty()
        // Items are checked in all cases: some panels ignore the category asked for and send everything.
        val readIncluded: suspend (T) -> Unit = { item -> if (categoryOf(item) in included) onItem(item) }
        val files = mutableListOf<File>()
        try {
            var parts: List<String>? = null
            val took = measureTimeMillis {
                parts = try {
                    download(client, list, categories, files)
                } catch (_: NoSpace) {
                    // Give the space back before the lists are read again from the network.
                    deleteAll(files)
                    null
                }
            }
            onDownloaded(took.takeIf { parts != null })
            if (parts == null) {
                sums.forget(playlistId, type)
                categories.forEach { category -> client.fetch(list, category) { read(it, readIncluded) } }
                return ListKey(null, included)
            }
            val key = key(type, included, parts, extra)
            if (sums.key(playlistId, type) == key) return null
            // Before the first row is written: if this refresh stops part way, the old key must not match a later list.
            sums.forget(playlistId, type)
            files.forEach { file -> withContext(Dispatchers.IO) { file.inputStream().buffered().use { read(it, readIncluded) } } }
            return ListKey(key, included)
        } finally {
            deleteAll(files)
        }
    }

    /**
     * Downloads each of [categories] (null: the whole list) of [list] to a file, and adds the file to [files]. Returns the
     * category, the CRC-32 and the length of each, for the key. Throws [NoSpace] when the cache has too little space or
     * a file cannot be written. A network failure is thrown as it is.
     */
    private suspend fun download(
        client: XtreamClient,
        list: XtreamList,
        categories: List<String?>,
        files: MutableList<File>
    ): List<String> {
        withContext(Dispatchers.IO) { prepareWorkDir() }
        return categories.map { category ->
            val file = withContext(Dispatchers.IO) {
                if (freeSpace(workDir) < RESERVE_BYTES) throw NoSpace(null)
                disk { File.createTempFile("list", ".json", workDir) }
            }
            files += file
            val out = withContext(Dispatchers.IO) { ListFile(file) }
            val crc = out.use { client.download(list, category, it) }
            "$category:$crc:${out.bytes}"
        }
    }

    /**
     * Deletes [files], also when the refresh was cancelled. A plain withContext throws at once in a cancelled coroutine,
     * and the files then stay.
     */
    private suspend fun deleteAll(files: MutableList<File>) {
        withContext(NonCancellable + Dispatchers.IO) { files.forEach { it.delete() } }
        files.clear()
    }

    /**
     * The key of a list: its [FILING], its type, the categories included, the category, the CRC-32 and the length of
     * each request, and the [extra] text. The CRC-32 is fast on a weak CPU, but it has only 32 bits. With the length, a changed list must also
     * keep its length to give the same key. SHA-256 joins this short text into the 64 bits of the key, so the key does not
     * add the collisions of a 32-bit sum.
     */
    private fun key(type: String, included: Set<String>, parts: List<String>, extra: String): Long {
        val text = "$FILING|$type|${included.sorted()}|${parts.joinToString("|")}|$extra"
        return ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(text.toByteArray())).long
    }

    /**
     * Saves the [key] from [readIfChanged] once its items are written. Call it in the transaction that deletes the stale
     * rows of the list, so that a key is never saved for a write that did not complete. If the categories chosen changed
     * during the refresh (a category hidden deletes its rows), no key is saved: the next refresh reads the list.
     */
    suspend fun save(playlistId: Long, type: String, key: ListKey, images: Images) {
        val value = key.value ?: return
        if (categoryStore.requests(playlistId, type)?.included.orEmpty() == key.included) sums.save(playlistId, type, value, images.at)
    }

    /**
     * Whether this refresh of a list writes the image addresses with their new keys (see ImageAddress): at the first
     * refresh, and then once in [RENEW_IMAGES_MS], so that the stored keys do not get too old. The other refreshes keep
     * a stored address that differs only in its key. Call it before [readIfChanged], which forgets the stored key.
     */
    suspend fun images(playlistId: Long, type: String, now: Long = System.currentTimeMillis()): Images {
        val at = sums.imagesAt(playlistId, type)
        return if (at == null || now - at !in 0 until RENEW_IMAGES_MS) Images(true, now) else Images(false, at)
    }

    /** Whether a refresh writes the new image keys ([renew]), and when they were last written, to [save]. */
    class Images(val renew: Boolean, val at: Long)

    /**
     * The key of a list that was read, and the categories included when it was read. The [value] is null when the list was
     * read with no file: no key is saved then.
     */
    class ListKey(val value: Long?, val included: Set<String>)

    /**
     * A list file. It counts the [bytes] written. A failed write, or less than [RESERVE_BYTES] free, throws [NoSpace], so
     * that a disk failure is not taken for a network failure.
     */
    private inner class ListFile(file: File) : OutputStream() {
        private val out = disk { FileOutputStream(file) }
        var bytes = 0L
            private set
        private var checkedAt = 0L

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (bytes - checkedAt >= CHECK_BYTES) {
                checkedAt = bytes
                if (freeSpace(workDir) < RESERVE_BYTES) throw NoSpace(null)
            }
            disk { out.write(b, off, len) }
            bytes += len
        }

        override fun close() = disk { out.close() }
    }

    /** The cache has too little space for the files of a list, or a file cannot be written. */
    private class NoSpace(cause: IOException?) : IOException("Too little space for the list files", cause)

    /** Runs [block], a step that uses the disk. Its IOException becomes [NoSpace]. */
    private inline fun <T> disk(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw NoSpace(e)
    }

    companion object {
        /**
         * How often a refresh writes the new image keys: a key that is two days old still works (the owner's provider,
         * 2026-12-06). If pictures stop loading, check first that the stored keys did not expire, and make this shorter.
         */
        const val RENEW_IMAGES_MS = 3 * 24 * 3_600_000L

        /**
         * How a list is read and filed. Bump it when the reading of a list (XtreamClient), the rows made from its items,
         * VodTitles.clean or the form of the key change: each playlist's lists are then read once more. The app's version
         * is not in the key, so an update that changes none of these reads no list again. 1: the first. 2: the length of
         * each request in the key, and a 64-bit key. 3: more tags taken out of titles (1.55.2). The rules of channels'
         * short names are in the key of the channels only (ShortChannelNames.RULES).
         */
        private const val FILING = 3

        /** The free space that the list files leave in the cache, for the database and the system. */
        private const val RESERVE_BYTES = 256L * 1024 * 1024

        /** How often a list file checks the free space, in bytes written. */
        private const val CHECK_BYTES = 1024L * 1024
    }
}
