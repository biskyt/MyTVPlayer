package com.biskyt.mytvplayer.data

import android.os.Process
import com.biskyt.mytvplayer.testutil.PlainApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An update's work runs at priority 5 (the owner, 2026-12-04), and its threads get their own priority back after. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class UpdatePriorityTest {
    private fun priority() = Process.getThreadPriority(Process.myTid())

    @Test
    fun `an update runs at its priority, and the thread gets its own back`() {
        val worker = Thread {
            val before = priority()
            runBlocking(UpdatePriority) {
                assertEquals(UpdatePriority.PRIORITY, priority())
                yield()
                assertEquals(UpdatePriority.PRIORITY, priority())
            }
            assertEquals(before, priority())
        }
        var failure: Throwable? = null
        worker.setUncaughtExceptionHandler { _, e -> failure = e }
        worker.start()
        worker.join()
        failure?.let { throw it }
    }

    @Test
    fun `the work also has it on the threads it moves to`() = runBlocking {
        assertEquals(UpdatePriority.PRIORITY, withContext(Dispatchers.IO + UpdatePriority) { priority() })
    }

    @Test
    fun `the main thread keeps its priority`() {
        val before = priority()
        runBlocking(UpdatePriority) { assertEquals(before, priority()) }
    }
}
