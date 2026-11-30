package com.biskyt.mytvplayer.player

import android.app.ActivityManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.PlainApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The player's byte limit follows the free memory (the owner, 2026-11-30). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class BufferBytesTest {
    private val mb = 1024L * 1024
    private val normal = (16 * mb).toInt()

    @Test
    fun `with little free memory, the Buffer setting's bytes are the limit`() {
        assertEquals(normal, limit(free = 40 * mb, heap = 256 * mb))
    }

    @Test
    fun `when Android says memory is short, the Buffer setting's bytes are the limit`() {
        assertEquals(normal, BufferBytes.limit(normal, 2_000 * mb, 512 * mb, lowMemory = true))
    }

    @Test
    fun `with plenty free, the limit is a quarter of the free memory or of the free heap, whichever is less`() {
        assertEquals(100 * mb, limit(free = 400 * mb, heap = 512 * mb).toLong())
        assertEquals(48 * mb, limit(free = 2_000 * mb, heap = 192 * mb).toLong())
    }

    @Test
    fun `the limit is never more than media3's own default`() {
        assertEquals(BufferBytes.MOST_BYTES, limit(free = 8_000 * mb, heap = 1_024 * mb))
    }

    @Test
    fun `on a device, the limit follows Android's free memory`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val heap = 1_024 * mb // fixed: the test JVM's own free heap changes with the tests that run beside it
        val activities = shadowOf(context.getSystemService(ActivityManager::class.java))
        activities.setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 40 * mb })
        assertEquals(normal, BufferBytes.limit(context, normal, heap))
        activities.setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 400 * mb })
        assertTrue(BufferBytes.limit(context, normal, heap) > normal)
        activities.setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                availMem = 400 * mb
                lowMemory = true
            }
        )
        assertEquals(normal, BufferBytes.limit(context, normal, heap))
    }

    private fun limit(free: Long, heap: Long) = BufferBytes.limit(normal, free, heap, lowMemory = false)
}
