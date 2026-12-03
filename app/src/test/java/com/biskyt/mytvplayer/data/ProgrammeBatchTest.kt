package com.biskyt.mytvplayer.data

import android.app.ActivityManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.PlainApp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A guide update's batch of programmes follows the free memory, as the player's buffer does (the owner, 2026-11-30). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class ProgrammeBatchTest {
    private val mb = 1024L * 1024

    @Test
    fun `with little free memory, a batch has today's rows`() {
        assertEquals(ProgrammeBatch.LEAST, ProgrammeBatch.rows(freeBytes = 60 * mb, heapBytes = 512 * mb, lowMemory = false))
        assertEquals(ProgrammeBatch.LEAST, ProgrammeBatch.rows(freeBytes = 2_000 * mb, heapBytes = 60 * mb, lowMemory = false))
    }

    @Test
    fun `when Android says memory is short, a batch has today's rows`() {
        assertEquals(ProgrammeBatch.LEAST, ProgrammeBatch.rows(freeBytes = 2_000 * mb, heapBytes = 512 * mb, lowMemory = true))
    }

    @Test
    fun `larger batches only while the batches held take at most an eighth of the free memory and heap`() {
        assertEquals(5_000, ProgrammeBatch.rows(freeBytes = 2_000 * mb, heapBytes = 100 * mb, lowMemory = false))
        assertEquals(5_000, ProgrammeBatch.rows(freeBytes = 100 * mb, heapBytes = 512 * mb, lowMemory = false))
        assertEquals(ProgrammeBatch.MOST, ProgrammeBatch.rows(freeBytes = 2_000 * mb, heapBytes = 512 * mb, lowMemory = false))
        // Exactly at the edge: three batches of 10,000 rows of ROW_BYTES each are an eighth of the heap.
        val edge = 8 * 3 * ProgrammeBatch.MOST * ProgrammeBatch.ROW_BYTES
        assertEquals(ProgrammeBatch.MOST, ProgrammeBatch.rows(freeBytes = 4_000 * mb, heapBytes = edge, lowMemory = false))
        assertEquals(5_000, ProgrammeBatch.rows(freeBytes = 4_000 * mb, heapBytes = edge - 1, lowMemory = false))
    }

    @Test
    fun `on a device, the batch follows Android's free memory`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val heap = 1_024 * mb // fixed: the test JVM's own free heap changes with the tests that run beside it
        val activities = shadowOf(context.getSystemService(ActivityManager::class.java))
        activities.setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 60 * mb })
        assertEquals(ProgrammeBatch.LEAST, ProgrammeBatch.rows(context, heap))
        activities.setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 2_000 * mb })
        assertEquals(ProgrammeBatch.MOST, ProgrammeBatch.rows(context, heap))
        activities.setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                availMem = 2_000 * mb
                lowMemory = true
            }
        )
        assertEquals(ProgrammeBatch.LEAST, ProgrammeBatch.rows(context, heap))
    }
}
