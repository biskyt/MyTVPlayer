package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The "Last update" page's stats: what each part of an update records, and that they last after a restart. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class UpdateStatsTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val server = FakeProvider()
    private val c = ApplicationProvider.getApplicationContext<TestApp>().container
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    @Test
    fun `an update records each part, and the stats last after a restart`() = runBlocking {
        val id = c.addHomeTv(server)
        val stats = UpdateStatsStore(dir.root)
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings, stats = stats)

        assertTrue(sync.refreshNow(id).isSuccess)

        val s = stats.stats.value
        val channels = s.channels!!
        assertTrue("channels read: $channels", (channels.channels ?: 0) > 0)
        assertFalse(channels.failed)
        val vod = s.vod!!
        assertTrue("movies and series read: $vod", (vod.movies ?: 0) > 0 && (vod.series ?: 0) > 0)
        assertNotNull("the channels' download time: $channels", channels.downloadMs)
        assertNotNull("the movie and series download time: $vod", vod.downloadMs)
        assertNotNull(s.guide)
        assertTrue("each guide's steps: ${s.guides}", s.guides.isNotEmpty() && s.guides.all { it.times.download != null })
        assertEquals("after a restart", s, UpdateStatsStore(dir.root).stats.value)
    }

    @Test
    fun `a guide update that finds every guide up to date keeps the last one's stats`() = runBlocking {
        val id = c.addHomeTv(server)
        val stats = UpdateStatsStore(dir.root)
        val sync = SyncManager(scope, c.playlists, c.vod, c.epg, c.settings, stats = stats)
        assertTrue(sync.refreshNow(id).isSuccess)
        val before = stats.stats.value

        assertTrue(sync.updateOutOfDateGuides(id).isSuccess)

        assertSame(before, stats.stats.value)
    }

    @Test
    fun `a part that fails is recorded as failed, and a part that is stopped is not recorded`() = runBlocking {
        var now = 1_000L
        val stats = UpdateStatsStore(dir.root) { now }
        try {
            stats.measure({ part, _: Unit? -> copy(channels = part) }) {
                now += 500
                throw IOException("no answer")
            }
            fail("the failure is thrown again")
        } catch (_: IOException) {
        }
        assertEquals(PartStats(startedAt = 1_000, ms = 500, failed = true), stats.stats.value.channels)

        try {
            stats.measure({ part, _: Unit? -> copy(vod = part) }) { throw CancellationException("a switch") }
        } catch (_: CancellationException) {
        }
        assertNull(stats.stats.value.vod)
    }
}
