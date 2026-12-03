package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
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

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val http = OkHttpClient()
        val settings = SettingsRepository(context)
        val epg = EpgRepository(db, http, context.cacheDir.resolve("test-epg"), scope)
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
    fun `rows removed in some other way make the next refresh read the list`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        channelsRead(id)
        vodRead(id)

        db.playlists().deleteMovies(id) // as restoring a backup does
        assertTrue(vodRead(id))
        assertEquals(setOf("Dune", "Paddington 2", "Heat"), titles(id))
    }
}
