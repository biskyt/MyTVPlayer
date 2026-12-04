package com.biskyt.mytvplayer.data

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

/** [mapAtMost]: a list worked through a few items at the same time, as the guides' programmes are read. */
class AtMostTest {
    @Test
    fun `two items run at the same time, never three, and the results keep the items' order`() = runBlocking(Dispatchers.Default) {
        val running = AtomicInteger()
        val most = AtomicInteger()
        val bothStarted = CompletableDeferred<Unit>()
        val results = withTimeout(10_000) {
            listOf(1, 2, 3, 4).mapAtMost(2) { item ->
                val now = running.incrementAndGet()
                most.accumulateAndGet(now, ::maxOf)
                if (now == 2) bothStarted.complete(Unit)
                // The first two wait for each other: one at a time, the first would wait until the timeout.
                if (item <= 2) bothStarted.await() else yield()
                running.decrementAndGet()
                item * 10
            }
        }
        assertEquals(listOf(10, 20, 30, 40), results)
        assertEquals(2, most.get())
    }

    @Test
    fun `one at a time, the items run in their order`() = runBlocking(Dispatchers.Default) {
        val order = mutableListOf<Int>()
        listOf(3, 1, 2).mapAtMost(1) { synchronized(order) { order += it } }
        assertEquals(listOf(3, 1, 2), order)
    }
}
