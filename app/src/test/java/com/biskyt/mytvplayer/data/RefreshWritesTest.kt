package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.PlainApp
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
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
 * A refresh writes only the channels, films, series, episodes and categories that changed. Writes are slow on a TV's
 * flash storage, and each one makes the open lists read their table again. Most refreshes change nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class RefreshWritesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val provider = FakeProvider()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var playlists: PlaylistRepository
    private lateinit var vod: VodRepository

    /**
     * The SQL of each statement run, from the start or from the last clear. Room's invalidation tracker also runs its
     * queries on its own thread, during a check: a copy-on-write list can be read while they are added.
     */
    private val statements = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries()
            .setQueryCallback({ sql, _ -> statements += sql }, Runnable::run)
            .build()
        val http = OkHttpClient()
        val settings = SettingsRepository(context)
        val epg = EpgRepository(db, http, context.cacheDir.resolve("test-epg"), scope)
        val categoryStore = CategoryStore(db) { Locale.UK }
        playlists = PlaylistRepository(db, http, settings, epg, context.cacheDir.resolve("test-playlists"), categoryStore)
        vod = VodRepository(db, playlists, categoryStore)
        // Counts the rows each statement writes (inserted, changed or deleted) in each table.
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TABLE written (t TEXT PRIMARY KEY, n INTEGER NOT NULL)")
        for (t in TABLES) {
            sql.execSQL("INSERT INTO written VALUES ('$t', 0)")
            for (op in listOf("INSERT", "UPDATE", "DELETE")) {
                sql.execSQL("CREATE TRIGGER written_${t}_$op AFTER $op ON `$t` BEGIN UPDATE written SET n = n + 1 WHERE t = '$t'; END")
            }
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        provider.close()
    }

    /** The rows written in each table since the last call (tables with none left out). */
    private fun written(): Map<String, Long> {
        val sql = db.openHelper.writableDatabase
        val counts = sql.query("SELECT t, n FROM written WHERE n > 0").use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getLong(1)) }
        }
        sql.execSQL("UPDATE written SET n = 0")
        return counts
    }

    private suspend fun refresh(id: Long) {
        playlists.syncChannels(id)
        vod.sync(playlists.get(id)!!)
    }

    @Test
    fun `a refresh with nothing new writes no channels, films, series or categories`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        refresh(id)
        assertTrue(written().keys.containsAll(listOf("channel", "movie", "series")))

        refresh(id)
        assertEquals(emptyMap<String, Long>(), written() - "playlist") // the time of the last refresh is saved
    }

    @Test
    fun `a refresh with nothing new does not count the items of each category again`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        refresh(id)
        assertTrue(statements.any { "SET channelCount" in it })

        statements.clear()
        refresh(id)
        assertEquals(emptyList<String>(), statements.filter { "SET channelCount" in it })
    }

    @Test
    fun `a refresh writes what changed and removes what the provider dropped`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        refresh(id)
        db.channels().setHidden(id, 103, true)
        written()

        provider.streams = provider.streams.map { if (it.id == 101L) it.copy(name = "UK: CHANNEL ONE FHD") else it }
            .filter { it.id != 102L } + FakeProvider.Stream(104, 4, "UK: NEW ONE", "2", null)
        provider.movies = provider.movies.map { if (it.first == 501L) it.copy(second = "EN - Dune Part One (2021)") else it }
        refresh(id)

        // One channel renamed, one gone and one new; one film renamed (replaced: deleted and inserted); the count of the
        // category with the hidden channel.
        assertEquals(mapOf("channel" to 3L, "movie" to 2L, "category" to 1L), written() - "playlist")
        val channels = listOf(101L, 102L, 103L, 104L).mapNotNull { db.channels().get(id, it) }
        assertEquals(listOf("UK: CHANNEL ONE FHD", "UK: KITE KIDZ", "UK: NEW ONE"), channels.map { it.name })
        assertTrue("a channel hidden by the user stays hidden", channels.single { it.streamId == 103L }.hidden)
        assertEquals("Dune Part One", vod.movie(id, 501)!!.title)
    }

    @Test
    fun `a channel is shown without what its category says, and keeps the provider's name`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        refresh(id)
        val one = db.channels().get(id, 101)!!
        assertEquals("CHANNEL ONE HD", one.shownName) // in "UK | ENTERTAINMENT"
        assertEquals("UK: CHANNEL ONE HD", one.name) // for the guide matching
        assertEquals("ARENA SPRTS 1 FHD", db.channels().get(id, 102)!!.shownName) // in "UK | SPORT"
    }

    @Test
    fun `a changed M3U film playlist writes only the films and episodes that changed`() = runBlocking {
        provider.vodM3u = """
            #EXTM3U
            #EXTINF:-1 group-title="Animation",Big Buck Bunny (2008)
            http://vod.example/movies/bbb.mp4
            #EXTINF:-1 group-title="Animation",Sintel (2010)
            http://vod.example/movies/sintel.mp4
            #EXTINF:-1 group-title="Animated Series",Caminandes S01E01 - Llama Drama
            http://vod.example/series/cam1.mp4
            #EXTINF:-1 group-title="Animated Series",Caminandes S01E02 - Gran Dillama
            http://vod.example/series/cam2.mp4
        """.trimIndent()
        val id = playlists.addM3u("Free", provider.url + "free.m3u", moviesUrl = provider.url + "vod.m3u")
        vod.sync(playlists.get(id)!!)
        written()

        provider.vodM3u = provider.vodM3u.replace("sintel.mp4", "sintel-4k.mp4").replace("cam2.mp4", "cam2-new.mp4")
        vod.sync(playlists.get(id)!!)
        // Each replaced: deleted and inserted.
        assertEquals(mapOf("movie" to 2L, "episode" to 2L), written() - "playlist")
        assertEquals(2, db.vod().searchMovies(id, "%", 10).size)
    }

    private companion object {
        val TABLES = listOf("channel", "category", "movie", "series", "episode", "playlist")
    }
}
