package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.guideOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A change of live TV's categories (on this TV or from another) updates only the channels, and the guide only as far as
 * it must. A request that a later update covers is dropped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class ChannelRequestsTest {
    private val server = FakeProvider()
    private val c = ApplicationProvider.getApplicationContext<TestApp>().container
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    private fun count(action: String) = server.requests.count { it.endsWith(action) }

    private fun guides() = server.requests.count { it.startsWith("/xmltv.php") }

    @Test
    fun `a change of live categories updates the channels, not the movies, the series or a guide that is up to date`() = runBlocking {
        val id = c.addHomeTv(server, guide = true)
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings)
        val channels = count("get_live_streams")
        val movies = count("get_vod_streams")
        val series = count("get_series")
        val guides = guides()

        sync.refreshChannels(id).join() // as refreshFor does for live TV

        assertTrue("the channels update", count("get_live_streams") > channels)
        assertEquals("no movie list", movies, count("get_vod_streams"))
        assertEquals("no series list", series, count("get_series"))
        assertEquals("no guide download", guides, guides())
    }

    @Test
    fun `a new channel is matched to the guide as last downloaded`() = runBlocking {
        val id = c.addHomeTv(server, guide = true)
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings)
        val guides = guides()
        // A channel in a category just ticked.
        server.streams = server.streams + FakeProvider.Stream(104, 4, "UK: CHANNEL ONE", "1", "one.uk")

        sync.refreshChannels(id).join()

        assertNotNull("matched", c.guideOf(id, 104))
        assertEquals("no guide download", guides, guides())
    }

    @Test
    fun `a change of live and movie categories updates the channels, then the movies and series`() = runBlocking {
        val id = c.addHomeTv(server, vod = true)
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings)
        val from = server.requests.size

        sync.refreshFor(id, setOf(CAT_LIVE, CAT_MOVIE)).joinAll()

        val asked = server.requests.drop(from)
        val channels = asked.indexOfFirst { it.endsWith("get_live_streams") }
        val movies = asked.indexOfFirst { it.endsWith("get_vod_streams") }
        assertTrue("both update: $asked", channels >= 0 && movies >= 0)
        assertTrue("the channels first: $asked", channels < movies)
    }

    @Test
    fun `the daily refresh matches a new channel to the guide as last downloaded`() = runBlocking {
        val id = c.addHomeTv(server, guide = true)
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings)
        val guides = guides()
        server.streams = server.streams + FakeProvider.Stream(104, 4, "UK: CHANNEL ONE", "1", "one.uk")

        sync.refreshAllNow()

        assertNotNull("matched", c.guideOf(id, 104))
        assertEquals("no guide download", guides, guides())
    }

    @Test
    fun `a request for the channels made before their update started is not run again`() = runBlocking {
        val id = c.addHomeTv(server)
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings)
        val before = count("get_live_streams")
        lateinit var request: Job

        // While another update runs: a whole refresh waits for it first, then the request (from the sync between TVs).
        val refresh = sync.whileIdle {
            scope.async(start = CoroutineStart.UNDISPATCHED) { sync.refreshNow(id) }.also { request = sync.refreshChannels(id) }
        }
        assertTrue(refresh.await().isSuccess)
        request.join()
        val update = count("get_live_streams") - before

        // A request made now is not covered: it loads them.
        sync.refreshChannels(id).join()
        val once = count("get_live_streams") - before - update
        assertTrue(once > 0)
        assertEquals("the channel lists of one update", once, update)
    }
}
