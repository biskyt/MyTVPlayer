package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.SpareMemory
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * On a device with cores and memory to spare, movies and series update at the same time as the channels and the guide,
 * and the update shows each part. Otherwise they update after the guide, as before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class UpdatesTogetherTest {
    private val server = FakeProvider()
    private val c = ApplicationProvider.getApplicationContext<TestApp>().container
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Every state the update showed, in order. */
    private val states = Collections.synchronizedList(mutableListOf<SyncState>())

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    private fun saw(part: (SyncState) -> Boolean) = synchronized(states) { states.any { s -> s.parts().any(part) } }

    private fun sawMovies() = saw { it is SyncState.Vod }

    private fun SyncState.parts() = (this as? SyncState.Together)?.parts ?: listOf(this)

    /** Waits, at most [ms], until [done]. */
    private fun waitFor(ms: Long, done: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!done() && System.currentTimeMillis() < end) Thread.sleep(10)
    }

    /**
     * Refreshes the playlist with [together]. The movie list waits, at most [WAIT_MS], until the guide shows: movies
     * and series that update at the same time are then sure to show with the guide.
     */
    private fun refresh(together: Boolean, onMovies: () -> Unit = { waitFor(WAIT_MS) { saw { it is SyncState.Guide } } }) = runBlocking {
        val id = c.addHomeTv(server)
        server.onMovies = onMovies
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings, together = { together })
        scope.launch { sync.state.collect { states += it } }
        assertTrue(sync.refreshNow(id).isSuccess)
        assertEquals(SyncState.Idle, sync.state.value)
    }

    @Test
    fun `movies and series update while the guide downloads, and each shows`() {
        refresh(together = true)

        val both = synchronized(states) { states.filterIsInstance<SyncState.Together>() }
        assertTrue(
            "the guide and the movies show together: $states",
            both.any { parts -> parts.parts.any { it is SyncState.Guide } && parts.parts.any { it is SyncState.Vod } }
        )
        assertTrue("movies and series show last: $both", both.all { it.parts.last() is SyncState.Vod })
    }

    @Test
    fun `without cores and memory to spare, movies and series wait for the guide`() {
        refresh(together = false)

        assertFalse(states.toString(), synchronized(states) { states.any { it is SyncState.Together } })
        assertTrue("movies and series still update", sawMovies())
    }

    @Test
    fun `only a device with cores and memory to spare updates them together`() {
        val plenty = SpareMemory(deviceBytes = 1_000_000_000, heapBytes = 200_000_000, low = false)
        assertTrue(UpdatesTogether.allowed(4, plenty))
        assertFalse("too few cores", UpdatesTogether.allowed(2, plenty))
        assertFalse("memory short", UpdatesTogether.allowed(4, plenty.copy(low = true)))
        assertFalse("little heap", UpdatesTogether.allowed(4, plenty.copy(heapBytes = 100_000_000)))
        assertFalse("little memory", UpdatesTogether.allowed(4, plenty.copy(deviceBytes = 100_000_000)))
        assertFalse("not known", UpdatesTogether.allowed(4, null))
    }

    private companion object {
        /** The longest that the movie list waits for the guide to show. It waits this long only if the test fails. */
        const val WAIT_MS = 10_000L
    }
}
