package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.PlainApp
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * An Xtream refresh downloads each list first, and reads it only when it changed since the last refresh that wrote it
 * (see XtreamLists). A list that is read gives a progress count; one that is not read gives none.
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

    /** Refreshes the films and series; true when a list was read. */
    private suspend fun vodRead(id: Long): Boolean {
        var read = false
        vod.sync(playlists.get(id)!!) { read = true }
        return read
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
        assertTrue(runCatching { vod.sync(playlists.get(id)!!) { error("stopped") } }.isFailure)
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
}
