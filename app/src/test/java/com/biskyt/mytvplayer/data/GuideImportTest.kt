package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.PlainApp
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A guide's programmes are read and written at the same time, in batches: every programme is stored once, also when
 * read again, and how long each step took is kept for the guide sources screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class GuideImportTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val provider = FakeProvider().apply { laterHours = 40 }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

    /** Whether the guides' programmes are read two at a time, and the reads asked for. */
    private var together = false
    private val batchesFor = mutableListOf<Int>()

    // Small batches, so that many pass from the reading to the writing.
    private val epg = EpgRepository(
        db,
        OkHttpClient(),
        context.cacheDir.resolve("import-epg"),
        scope,
        programmeReads = { asked ->
            val reads = if (asked && together) 2 else 1
            synchronized(batchesFor) { batchesFor += reads }
            ProgrammeReads(reads, batch = 7)
        }
    )
    private val playlists = PlaylistRepository(
        db,
        OkHttpClient(),
        SettingsRepository(context),
        epg,
        context.cacheDir.resolve("import-playlists"),
        CategoryStore(db) { Locale.UK }
    )

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        provider.close()
    }

    @Test
    fun `every programme is stored once, in batches, also when the guide is read again`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        playlists.syncChannels(id)
        epg.importAll(listOf(id))
        val now = System.currentTimeMillis()
        // Now, next and 40 later ones.
        val first = epg.programmes(id, listOf(101), now - 3_600_000, now + 50 * 3_600_000).getValue(101)
        assertEquals(42, first.size)
        assertEquals(first.size, first.distinctBy { it.startMs }.size)

        epg.importAll(listOf(id))
        val again = epg.programmes(id, listOf(101), now - 3_600_000, now + 50 * 3_600_000).getValue(101)
        assertEquals(first.map { it.startMs to it.title }, again.map { it.startMs to it.title })
    }

    @Test
    fun `an update writes again only the programmes that changed`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        playlists.syncChannels(id)
        epg.importAll(listOf(id))
        val before = storedRows()
        provider.nextTitle = mapOf("one.uk" to "Changed")
        epg.importAll(listOf(id))
        val after = storedRows()

        assertEquals(before.keys, after.keys)
        // A row written again gets a new rowid: those unchanged keep theirs, with only the new stamp.
        val rewritten = after.filter { (key, row) -> row.first != before.getValue(key).first }.keys
        val next = after.keys.single { (xmlId, startMs) -> xmlId == "one.uk" && after.getValue(xmlId to startMs).second == "Changed" }
        assertEquals(setOf(next), rewritten)
        assertEquals(1, after.values.map { it.third }.distinct().size) // one stamp: none is removed by the clean-up
    }

    /** Each stored programme, by guide channel and start: its rowid, title and stamp. */
    private suspend fun storedRows() = withContext(Dispatchers.IO) {
        db.query("SELECT xmlId, startMs, rowid, title, stamp FROM programme", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0) to c.getLong(1), Triple(c.getLong(2), c.getString(3), c.getLong(4))) }
        }
    }

    @Test
    fun `channels with catch-up keep their past programmes, others only the last two hours`() = runBlocking {
        // A day ago, on Channel One (catch-up, 3 days) and on Kite Kids (none).
        provider.guideShiftMin = mapOf("one.uk" to -26 * 60, "kite.uk" to -26 * 60)
        val id = playlists.add("Home", provider.url, "me", "secret")
        playlists.syncChannels(id)
        epg.importAll(listOf(id))
        val now = System.currentTimeMillis()
        val dayAgo = now - 26 * 3_600_000L
        val past = epg.programmes(id, listOf(101, 103), dayAgo - 3_600_000, dayAgo + 3_600_000)
        assertEquals(listOf("Now on one.uk", "Next on one.uk"), past[101].orEmpty().map { it.title }.take(2))
        assertEquals(emptyList<String>(), past[103].orEmpty().map { it.title })

        // An update keeps them too (the clean-up leaves them).
        epg.importAll(listOf(id))
        assertTrue(epg.programmes(id, listOf(101), dayAgo - 3_600_000, dayAgo + 3_600_000)[101].orEmpty().isNotEmpty())
    }

    @Test
    fun `two guides read at the same time store the same programmes as one after the other`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        playlists.syncChannels(id)
        epg.addSource("Extra", provider.url + "xmltv.php?username=me&password=secret&extra=1", id)
        val now = System.currentTimeMillis()
        fun stored() = runBlocking { epg.programmes(id, listOf(101, 102, 103), now - 3_600_000, now + 50 * 3_600_000) }
            .mapValues { (_, list) -> list.map { it.startMs to it.title } }
        epg.importAll(listOf(id))
        val oneAtATime = stored()

        together = true
        synchronized(batchesFor) { batchesFor.clear() }
        provider.nextTitle = mapOf("one.uk" to "Changed") // so that both guides are downloaded and read in full again
        epg.importAll(listOf(id))

        assertEquals("two reads", setOf(2), synchronized(batchesFor) { batchesFor.toSet() })
        val twoAtATime = stored()
        assertEquals(oneAtATime.keys, twoAtATime.keys)
        assertEquals(42, twoAtATime.getValue(101).size)
        assertTrue("read again", twoAtATime.getValue(101).any { it.second == "Changed" })
        val sources = db.epg().sourcesFor(listOf(id))
        assertEquals(2, sources.size)
        sources.forEach { assertNotNull("${it.name} read", epg.times.value.getValue(it.id).programmes) }
    }

    @Test
    fun `an update keeps how long each of its steps took`() = runBlocking {
        val id = playlists.add("Home", provider.url, "me", "secret")
        playlists.syncChannels(id)
        epg.importAll(listOf(id))
        val source = db.epg().sourcesFor(listOf(id)).single()
        val t = epg.times.value.getValue(source.id)
        assertNotNull(t.download)
        assertNotNull(t.channels)
        assertNotNull(t.matching)
        assertNotNull(t.programmes)
        assertNotNull(t.saving)
    }
}
