package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guides download at the same time, at most three. A guide that fails tries again after the other downloads from its
 * server (see ServerSlots).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class GuideDownloadsTest {
    private val servers = List(4) { FakeProvider() }
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    /** The guide downloads started, those in progress now, and the most at one time. */
    private val started = AtomicInteger()
    private val downloading = AtomicInteger()
    private val most = AtomicInteger()

    @After
    fun tearDown() = servers.forEach { it.close() }

    /**
     * Counts the guide downloads that overlap. Each one is held, as on a slow server, until [together] have started (or
     * for at most [holdMs]), so that downloads that can run at the same time do, however busy the test machine is.
     */
    private fun FakeProvider.countGuides(together: Int, holdMs: Long) {
        onGuide = {
            most.accumulateAndGet(downloading.incrementAndGet(), ::maxOf)
            started.incrementAndGet()
            val end = System.currentTimeMillis() + holdMs
            while (started.get() < together && System.currentTimeMillis() < end) Thread.sleep(10)
            downloading.decrementAndGet()
        }
    }

    private fun FakeProvider.guideUrl(n: Int) = "${url}xmltv.php?username=me&password=secret&n=$n"

    @Test
    fun `guides from different servers download at the same time, at most three`() = runBlocking {
        val c = app.container
        val id = c.addHomeTv(servers[0]) // with the provider's own guide, from the first server
        servers.forEachIndexed { i, s ->
            s.countGuides(together = 3, holdMs = WAIT_MS)
            if (i > 0) c.epg.addSource("Guide $i", s.guideUrl(i), id)
        }

        val steps = mutableListOf<GuideStep>()
        c.epg.importAll(listOf(id)) { synchronized(steps) { steps += it } }

        assertEquals(3, most.get())
        // The progress shows the step of each guide that downloads now.
        assertEquals("guides shown together", 3, steps.filterIsInstance<GuideStep.Together>().maxOfOrNull { it.steps.size })
        val sources = c.db.epg().sourcesFor(listOf(id))
        assertEquals(4, sources.size)
        assertEquals("every guide read", listOf(true, true, true, true), sources.map { it.lastError == null && it.channelCount > 0 })
    }

    @Test
    fun `guides from one server download at the same time, and one that fails tries again after the others`() = runBlocking {
        val c = app.container
        val server = servers[0]
        val id = c.addHomeTv(server) // with the provider's own guide
        server.countGuides(together = 2, holdMs = WAIT_MS)
        c.epg.addSource("Another", server.guideUrl(1), id)
        fun downloads() = server.requests.count { it.startsWith("/xmltv.php") }
        val before = downloads()
        // One of the two is refused, as a provider does with too many connections.
        server.guideFailures.set(1)

        c.epg.importAll(listOf(id))

        assertEquals("the guide refused is asked for again", 3, downloads() - before)
        assertEquals(2, most.get())
        val sources = c.db.epg().sourcesFor(listOf(id))
        assertEquals("every guide read", listOf(true, true), sources.map { it.lastError == null && it.channelCount > 0 })
    }

    @Test
    fun `a guide refused once and then not changed keeps no error`() = runBlocking {
        val c = app.container
        val server = servers[0]
        val id = c.addHomeTv(server, guide = true) // with the provider's own guide, read once
        // The next update is refused once, and the try again finds the guide not changed.
        server.guideFailures.set(1)

        c.epg.importAll(listOf(id))

        assertEquals(listOf(null), c.db.epg().sourcesFor(listOf(id)).map { it.lastError })
    }

    private companion object {
        /** The longest that a guide download waits for the others to start. It waits this long only if the test fails. */
        const val WAIT_MS = 10_000L
    }
}
