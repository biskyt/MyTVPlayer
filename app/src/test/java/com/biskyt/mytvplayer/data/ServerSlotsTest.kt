package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.core.xtream.XtreamException
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * At most three downloads from one server at the same time, and other servers don't wait (the owner, 2026-12-04). A
 * download that fails tries again once, alone, when the others from its server have ended.
 */
class ServerSlotsTest {
    private val slots = ServerSlots()
    private val running = AtomicInteger()
    private val most = AtomicInteger()

    /** A download: it counts while it runs, and holds its place until [all] run, or for at most [HOLD_MS]. */
    private suspend fun download(all: Int, everyone: CompletableDeferred<Unit>) {
        val now = running.incrementAndGet()
        most.accumulateAndGet(now, ::maxOf)
        if (now == all) everyone.complete(Unit)
        withTimeoutOrNull(HOLD_MS) { everyone.await() }
        running.decrementAndGet()
    }

    /** Runs [urls] together and returns the most that ran at the same time. */
    private fun mostAtOnce(urls: List<String>): Int = runBlocking(Dispatchers.Default) {
        val everyone = CompletableDeferred<Unit>()
        urls.map { url -> async { slots.withSlot(url) { download(urls.size, everyone) } } }.awaitAll()
        most.get()
    }

    @Test
    fun `at most three downloads at the same time from one server`() {
        assertEquals(ServerSlots.SAME_TIME, mostAtOnce(List(5) { "http://provider.example:8080/player_api.php?n=$it" }))
    }

    @Test
    fun `each download waits for its hook first, a try again too`() = runBlocking {
        val events = mutableListOf<String>()
        val hooked = ServerSlots(beforeEach = { events += "wait" })
        hooked.withSlot("http://provider.example/a", failed = { it == 1 }) {
            events += "download"
            events.size / 2
        }
        assertEquals(listOf("wait", "download", "wait", "download"), events)
    }

    @Test
    fun `other servers download at the same time`() {
        val urls = List(2) { "http://provider.example:8080/xmltv.php?n=$it" } +
            listOf("https://guides.example/uk.xml.gz", "http://provider.example:80/xmltv.php")
        assertEquals(4, mostAtOnce(urls))
    }

    @Test
    fun `a failed download tries again alone after the others`() = runBlocking(Dispatchers.Default) {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val othersStarted = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        val failing = async {
            slots.withSlot(URL) {
                if (attempts.incrementAndGet() == 1) {
                    othersStarted.await()
                    throw IOException("refused: too many connections")
                }
                events += "again, with ${running.get()} others running"
                "loaded"
            }
        }
        val others = List(2) { n ->
            async {
                slots.withSlot(URL) {
                    running.incrementAndGet()
                    if (n == 1) othersStarted.complete(Unit)
                    // Still running when the first one fails.
                    Thread.sleep(HOLD_MS)
                    events += "other $n ended"
                    running.decrementAndGet()
                }
            }
        }
        others.awaitAll()
        assertEquals("loaded", failing.await())
        assertEquals(2, attempts.get())
        assertEquals("tries again after the others: $events", "again, with 0 others running", events.last())
    }

    @Test
    fun `a result that failed tries again too, and a second failure is the answer`() = runBlocking {
        val attempts = AtomicInteger()
        val result = slots.withSlot(URL, failed = { it.isFailure }) {
            attempts.incrementAndGet()
            Result.failure<Int>(IOException("refused"))
        }
        assertFalse(result.isSuccess)
        assertEquals(2, attempts.get())
    }

    @Test
    fun `a failed login does not try again`() = runBlocking {
        val attempts = AtomicInteger()
        try {
            slots.withSlot(URL) {
                attempts.incrementAndGet()
                throw XtreamException("login", reason = XtreamException.Reason.LOGIN_FAILED)
            }
        } catch (_: XtreamException) {
        }
        assertEquals(1, attempts.get())
    }

    @Test
    fun `only failures that can go away try again`() {
        assertTrue("no connection", worthRetry(IOException("reset")))
        assertTrue("refused", worthRetry(XtreamException("503", reason = XtreamException.Reason.SERVER_ERROR, code = 503)))
        assertTrue("an M3U download refused", worthRetry(XtreamException("Refused (403)", code = 403)))
        assertFalse("a failed login", worthRetry(XtreamException("login", reason = XtreamException.Reason.LOGIN_FAILED)))
        assertFalse("data that does not read", worthRetry(XtreamException("bad", reason = XtreamException.Reason.UNEXPECTED_RESPONSE)))
        assertFalse("not an M3U file", worthRetry(XtreamException("not M3U")))
    }

    @Test
    fun `a server is its host and port`() {
        assertEquals(serverOf("http://provider.example:8080/a"), serverOf("http://PROVIDER.example:8080/b?n=2"))
        assertEquals("provider.example:80", serverOf("http://provider.example/xmltv.php"))
        assertEquals("not an address", serverOf("not an address"))
    }

    private companion object {
        const val URL = "http://provider.example:8080/player_api.php"
        const val HOLD_MS = 300L
    }
}
