package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Movies and series load once when the app opens with the sync between TVs on (the owner, 2026-12-04: they loaded two
 * times). The choices from the other TVs come first, and a request that an update covers is not run again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class MovieRequestsTest {
    private val server = FakeProvider()
    private val c = ApplicationProvider.getApplicationContext<TestApp>().container
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    /** The movie list downloads so far. */
    private fun movieLists() = server.requests.count { it.endsWith("get_vod_streams") }

    @Test
    fun `movies wait for the sync between TVs that runs, the channels and the guide do not`() = runBlocking {
        val id = c.addHomeTv(server)
        val otherTvs = CompletableDeferred<Unit>()
        val guideAsked = AtomicBoolean()
        server.onGuide = { guideAsked.set(true) }
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings, together = { true }, otherTvChoices = { otherTvs.await() })
        val before = movieLists()

        val refresh = scope.async { sync.refreshNow(id) }
        waitFor(guideAsked)
        assertTrue("the guide downloads while the sync between TVs runs", guideAsked.get())
        assertEquals("no movie list before the sync between TVs ends", before, movieLists())

        otherTvs.complete(Unit)
        assertTrue(refresh.await().isSuccess)
        assertTrue("the movies loaded after it", movieLists() > before)
    }

    @Test
    fun `when the app opens, the guides that are out of date start with the movies, not after them`() = runBlocking {
        val id = c.addHomeTv(server)
        // The movies wait while the sync between TVs runs: the guides must not wait for them (the owner, 2026-12-06).
        val otherTvs = CompletableDeferred<Unit>()
        val guideAsked = AtomicBoolean()
        server.onGuide = { guideAsked.set(true) }
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings, together = { true }, otherTvChoices = { otherTvs.await() })
        val before = movieLists()

        val refresh = scope.async { sync.refreshAllNow() }
        waitFor(guideAsked)
        assertTrue("the guide downloads before the movies end", guideAsked.get())
        assertEquals("no movie list yet", before, movieLists())

        otherTvs.complete(Unit)
        refresh.await()
        assertTrue("the movies loaded after it", movieLists() > before)
    }

    @Test
    fun `when the app opens and the channels fail, the guides that are out of date still update`() = runBlocking {
        val id = c.addHomeTv(server)
        c.playlists.get(id)?.let { c.epg.ensureProviderSource(it, c.playlists.client(it).xmltvUrl()) }
        val guideAsked = AtomicBoolean()
        server.onGuide = { guideAsked.set(true) }
        server.loginsRefused = true
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings)

        sync.refreshAllNow()

        assertTrue("the guide downloaded", guideAsked.get())
        assertTrue("the failure shows", sync.state.value is SyncState.Failed)
    }

    @Test
    fun `movies alone, after a change of categories, do not wait for the sync between TVs`() = runBlocking {
        val id = c.addHomeTv(server)
        // A sync that does not end: the change of categories started it.
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings, otherTvChoices = { CompletableDeferred<Unit>().await() })
        val before = movieLists()

        withTimeout(WAIT_MS) { sync.refreshVod(id).join() }

        assertTrue("the movies loaded", movieLists() > before)
    }

    @Test
    fun `a request for movies made before their update started is not run again`() = runBlocking {
        val id = c.addHomeTv(server)
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings)
        val request = AtomicReference<Job>()
        // As the sync between TVs does: new choices ask for movies while the update runs, before its movies start.
        server.onGuide = { request.compareAndSet(null, sync.refreshVod(id)) }
        val before = movieLists()

        assertTrue(sync.refreshNow(id).isSuccess)
        request.get().join()
        val update = movieLists() - before

        // A request made now is not covered: it loads them.
        sync.refreshVod(id).join()
        val once = movieLists() - before - update
        assertTrue(once > 0)
        assertEquals("the movie lists of one update", once, update)
    }

    /** Waits up to [WAIT_MS] for [flag] to be set. */
    private fun waitFor(flag: AtomicBoolean) {
        val end = System.currentTimeMillis() + WAIT_MS
        while (!flag.get() && System.currentTimeMillis() < end) Thread.sleep(10)
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
