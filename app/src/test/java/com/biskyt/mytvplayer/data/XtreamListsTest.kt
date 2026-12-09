package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.xtream.XtreamList
import com.biskyt.mytvplayer.core.xtream.XtreamLiveStream
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.PlainApp
import java.util.Collections
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * An Xtream refresh downloads each list first, and reads it only when it changed since the last refresh that wrote it
 * (see XtreamLists). A channel list that is read gives a progress count; one that is not read gives none.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class XtreamListsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val provider = FakeProvider()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var playlists: PlaylistRepository
    private lateinit var vod: VodRepository
    private lateinit var categoryStore: CategoryStore
    private lateinit var settings: SettingsRepository
    private lateinit var epg: EpgRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val http = OkHttpClient()
        settings = SettingsRepository(context)
        epg = EpgRepository(db, http, context.cacheDir.resolve("test-epg"), scope)
        categoryStore = CategoryStore(db) { Locale.UK }
        playlists = PlaylistRepository(db, http, settings, epg, context.cacheDir.resolve("test-playlists"), categoryStore)
        vod = VodRepository(db, playlists, categoryStore)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        provider.close()
    }

    /**
     * Refreshes the films and series; true when a list was read. A read writes again each row that differs from its
     * list, so an image address changed here first shows a read. A list not read gives a progress count too.
     */
    private suspend fun vodRead(id: Long): Boolean {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("UPDATE movie SET posterUrl = '$CHANGED' WHERE playlistId = $id")
        sql.execSQL("UPDATE series SET coverUrl = '$CHANGED' WHERE playlistId = $id")
        vod.sync(playlists.get(id)!!)
        return sql.query(
            "SELECT (SELECT COUNT(*) FROM movie WHERE playlistId = $id AND posterUrl != '$CHANGED') + " +
                "(SELECT COUNT(*) FROM series WHERE playlistId = $id AND coverUrl != '$CHANGED')"
        ).use { it.moveToFirst() && it.getInt(0) > 0 }
    }

    /** Refreshes the channels; true when their list was read. */
    private suspend fun channelsRead(id: Long): Boolean {
        var read = false
        playlists.syncChannels(id) { read = true }
        return read
    }

    private suspend fun titles(id: Long) = db.vod().searchMovies(id, "%", 10).map { it.title }.toSet()

    @Test
    fun `unchanged lists are not read again`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        assertTrue(channelsRead(id))
        assertTrue(vodRead(id))

        assertEquals(false, channelsRead(id))
        assertEquals(false, vodRead(id))
        assertEquals(3, db.channels().count(id))
        assertEquals(setOf("Dune", "Paddington 2", "Heat"), titles(id))
    }

    @Test
    fun `a changed list is read`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        channelsRead(id)
        vodRead(id)

        provider.movies = provider.movies.map { if (it.first == 701L) it.copy(second = "Heated (1995)") else it }
        assertTrue(vodRead(id))
        assertTrue("Heated" in titles(id))
        provider.streams = provider.streams.map { if (it.id == 101L) it.copy(name = "UK: CHANNEL ONE FHD") else it }
        assertTrue(channelsRead(id))
        assertEquals("UK: CHANNEL ONE FHD", db.channels().get(id, 101)!!.name)
    }

    @Test
    fun `a category's new name makes the next refresh read the channels, for their short names`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        channelsRead(id)
        vodRead(id)
        assertEquals("CHANNEL ONE HD", db.channels().get(id, 101)!!.shownName)

        provider.categories = provider.categories.map { if (it.first == "1") it.copy(second = "FR: ENTERTAINMENT") else it }
        assertTrue(channelsRead(id))
        assertEquals("UK: CHANNEL ONE HD", db.channels().get(id, 101)!!.shownName)
        assertEquals("films and series are not read again", false, vodRead(id))
    }

    @Test
    fun `a category ticked or unticked makes the next refresh read the list`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        channelsRead(id)
        vodRead(id)

        // FR | FILMS: left out by default on a UK TV.
        categoryStore.choose(id, CAT_MOVIE, listOf("11"), included = true)
        assertTrue(vodRead(id))
        assertTrue("Amélie" in titles(id))
        categoryStore.choose(id, CAT_LIVE, listOf("2"), included = false)
        assertTrue(channelsRead(id))
        assertEquals(null, db.channels().get(id, 102))
    }

    @Test
    fun `a refresh that fails before its write is saved reads the list again next time`() = runBlocking {
        provider.seriesCategories = emptyList() // films only, so the read seen next is theirs
        val id = playlists.add("Home", provider.url, "me", "secret")
        channelsRead(id)
        // The progress count comes after each batch is written: a failure there stops the refresh before it ends.
        val failed = runCatching { vod.sync(playlists.get(id)!!) { error("stopped") } }
        assertTrue(failed.isFailure)

        assertTrue(vodRead(id))
        assertEquals(false, vodRead(id))
    }

    @Test
    fun `a list that changes back after a refresh stopped part way is read again`() = runBlocking {
        provider.seriesCategories = emptyList() // films only, so the read seen next is theirs
        val id = playlists.add("Home", provider.url, "me", "secret")
        vodRead(id)

        // A changed list whose rows are written, but the refresh stops before the end.
        val heat = provider.movies
        provider.movies = heat.map { if (it.first == 701L) it.copy(second = "Heated (1995)") else it }
        // At the first count: once rows are written (the steps before it are told too).
        assertTrue(runCatching { vod.sync(playlists.get(id)!!) { if (it.movies.count != null) error("stopped") } }.isFailure)
        assertTrue("Heated" in titles(id))

        // The list as it was at the last refresh that completed.
        provider.movies = heat
        assertTrue(vodRead(id))
        assertEquals(setOf("Dune", "Paddington 2", "Heat"), titles(id))
    }

    @Test
    fun `a category hidden and ticked again before a refresh makes the next refresh read the list`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        channelsRead(id)

        playlists.hideCategory(db.categories().all(id, CAT_LIVE).single { it.categoryId == "1" })
        categoryStore.choose(id, CAT_LIVE, listOf("1"), included = true)
        assertTrue(channelsRead(id))
        assertEquals(3, db.channels().count(id))
    }

    @Test
    fun `a category hidden during a refresh makes the next refresh read the list`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        channelsRead(id)

        provider.streams = provider.streams.map { if (it.id == 101L) it.copy(name = "UK: CHANNEL ONE FHD") else it }
        val one = db.categories().all(id, CAT_LIVE).single { it.categoryId == "1" }
        // After the channels are written, before the refresh ends.
        playlists.syncChannels(id) { runBlocking { playlists.hideCategory(one) } }
        categoryStore.choose(id, CAT_LIVE, listOf("1"), included = true)
        assertTrue(channelsRead(id))
        assertEquals(3, db.channels().count(id))
    }

    /** The playlist's saved list keys. */
    private suspend fun keys(id: Long) = listOf(CAT_LIVE, CAT_MOVIE, CAT_SERIES).mapNotNull { db.listSums().key(id, it) }

    /** Adds a playlist and refreshes it: each of its three lists has a key. */
    private suspend fun refreshed(): Long {
        val id = playlists.add("Home", provider.url, "me", "secret")
        channelsRead(id)
        vodRead(id)
        assertEquals(3, keys(id).size)
        return id
    }

    @Test
    fun `a refresh that reads no list of films and series reports their stored count`() = runBlocking {
        val id = refreshed()
        var progress = 0
        vod.sync(playlists.get(id)!!) { progress = (it.movies.count ?: 0) + (it.series.count ?: 0) }
        assertEquals(db.vod().titleCount(id), progress)
        assertTrue(progress > 0)
    }

    @Test
    fun `each list says that it downloads before it is read, and the download is timed`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        val told = Collections.synchronizedList(mutableListOf<VodCount>())
        val took = vod.sync(playlists.get(id)!!) { told += it }
        for (list in listOf(VodCount::movies, VodCount::series)) {
            val steps = told.map { list(it).step }.distinct() - ListStep.WAITING
            assertEquals(listOf(ListStep.DOWNLOADING, ListStep.READING, ListStep.DONE), steps)
        }
        assertNotNull(took)

        var downloaded = false
        playlists.syncChannels(id, onDownloaded = { downloaded = true }) { assertTrue("downloaded before it is read", downloaded) }
        assertTrue(downloaded)
    }

    @Test
    fun `a refresh cancelled during a list download leaves no list file`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        val dir = context.cacheDir.resolve("test-playlists")
        fun listFiles() = dir.listFiles().orEmpty().map { it.name }.filter { it.startsWith("list") }
        provider.streamsDelayMs = 1_000
        val refresh = launch(Dispatchers.IO) { playlists.syncChannels(id) }
        // The file is made before its download starts.
        withTimeout(5_000) { while (listFiles().isEmpty()) delay(10) }
        refresh.cancelAndJoin()
        assertEquals(emptyList<String>(), listFiles())
    }

    @Test
    fun `a cache that cannot hold the list files still refreshes, with each list read as it downloads`() = runBlocking {
        // A file where the folder must be: no list file can be made.
        val notAFolder = context.cacheDir.resolve("not-a-folder").apply { writeText("") }
        val repo = PlaylistRepository(db, OkHttpClient(), settings, epg, notAFolder, categoryStore)
        val id = repo.add("Home", provider.url, "me", "secret")
        assertEquals(3, repo.syncChannels(id))
        assertEquals(3, db.channels().count(id))
        VodRepository(db, repo, categoryStore).sync(repo.get(id)!!)
        assertEquals(setOf("Dune", "Paddington 2", "Heat"), titles(id))
        // No key is saved: the next refresh reads the lists again.
        assertEquals(emptyList<Long>(), keys(id))
    }

    @Test
    fun `with too little free space, a list is read as it downloads, with no file and no skip`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        val dir = context.cacheDir.resolve("test-low-space")
        val lists = XtreamLists(categoryStore, db.listSums(), dir, { dir.mkdirs() }) { 0L }
        val client = playlists.client(playlists.get(id)!!)
        repeat(2) {
            val names = mutableListOf<String>()
            val key = lists.readIfChanged(id, CAT_LIVE, client, XtreamList.LIVE, client::liveStreams, XtreamLiveStream::categoryId) {
                names += it.name
            }
            assertEquals(listOf("UK: CHANNEL ONE HD", "UK: ARENA SPRTS 1 FHD", "UK: KITE KIDZ"), names)
            assertEquals(null, key!!.value)
            assertEquals(emptyList<String>(), dir.list().orEmpty().toList())
        }
    }

    @Test
    fun `deleting a playlist deletes its list keys`() = runBlocking {
        val id = refreshed()
        playlists.delete(id)
        assertEquals(emptyList<Long>(), keys(id))
    }

    @Test
    fun `a new login makes the next refresh read every list`() = runBlocking {
        val id = refreshed()
        playlists.update(playlists.get(id)!!.copy(username = "you"))
        assertEquals(emptyList<Long>(), keys(id))
        assertTrue(channelsRead(id))
        assertTrue(vodRead(id))
    }

    @Test
    fun `a backup restore makes the next refresh read every list`() = runBlocking {
        val id = refreshed()
        val backup = BackupRepository(db, settings, epg, SyncManager(scope, playlists, vod, epg, settings))
        backup.apply(backup.read(backup.export().inputStream()))
        assertEquals(listOf(id), playlists.allIds())
        assertEquals(emptyList<Long>(), keys(id))
        assertTrue(channelsRead(id))
        assertEquals(3, db.channels().count(id))
    }

    /** The lists give each picture's address with [key] (as the owner's provider does, 2026-12-06). */
    /** As the owner's provider: one address for all pictures, and a key that names each one, coded again each time. */
    private fun imagesWithKey(key: Char) {
        val k = key.toString().repeat(88)
        provider.moviePoster = { "http://img/logo.php?k=${k}m$it" }
        provider.seriesCover = { "http://img/logo.php?k=${k}s$it" }
        provider.streams = provider.streams.map { it.copy(logo = "http://img/logo.php?k=${k}c${it.id}") }
    }

    /** The stored address of each picture of [id]. */
    private suspend fun storedImages(id: Long): List<String?> = db.vod().moviesByIds(id, listOf(701)).map { it.posterUrl } +
        db.vod().seriesByIds(id, listOf(77)).map { it.coverUrl } + db.channels().get(id, 101)?.logoUrl

    private suspend fun refreshAll(id: Long) {
        playlists.syncChannels(id) {}
        vod.sync(playlists.get(id)!!)
    }

    @Test
    fun `new keys do not write the rows again, until the stored keys are 3 days old`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        imagesWithKey('a')
        refreshAll(id)
        val first = storedImages(id)
        assertEquals(3, first.size)
        assertTrue(first.all { it!!.contains("a".repeat(88)) })

        imagesWithKey('b')
        refreshAll(id)
        assertEquals("the keys from the first refresh stay", first, storedImages(id))

        val sql = db.openHelper.writableDatabase
        sql.execSQL("UPDATE list_sum SET imagesAt = ${System.currentTimeMillis() - XtreamLists.RENEW_IMAGES_MS - 1} WHERE playlistId = $id")
        imagesWithKey('c')
        refreshAll(id)
        assertTrue("the new keys are written", storedImages(id).all { it!!.contains("c".repeat(88)) })
    }

    @Test
    fun `another address is written at once`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        imagesWithKey('a')
        refreshAll(id)

        provider.moviePoster = { "http://img/new$it.jpg?k=${"b".repeat(88)}" }
        refreshAll(id)
        assertEquals("http://img/new701.jpg?k=${"b".repeat(88)}", db.vod().moviesByIds(id, listOf(701)).single().posterUrl)
    }

    private companion object {
        /** An image address that no list gives (see vodRead). */
        const val CHANGED = "changed"
    }
}
