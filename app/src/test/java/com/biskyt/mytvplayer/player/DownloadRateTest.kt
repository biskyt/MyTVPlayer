package com.biskyt.mytvplayer.player

import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import com.biskyt.mytvplayer.testutil.PlainApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The download speed in Stream info (the owner, 2026-12-01). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class DownloadRateTest {
    private var clock = 1_000L
    private val rate = DownloadRate { clock }
    private val source = DefaultHttpDataSource.Factory().createDataSource()
    private val spec = DataSpec.Builder().setUri("https://example.com/film.mkv").build()

    private val mbit = 1_000_000L
    private val at8Mbit = 1_000_000 // bytes a second

    /** Starts to count, with a first read that only starts the clock. */
    private fun begin() {
        rate.start()
        read(0)
    }

    /** [seconds] of download, in 100 ms reads. */
    private fun download(seconds: Int, bytesPerSecond: Int = at8Mbit) {
        repeat(seconds * 10) {
            clock += 100
            read(bytesPerSecond / 10)
        }
    }

    private fun read(bytes: Int) = rate.onBytesTransferred(source, spec, true, bytes)

    @Test
    fun `while it is off, nothing is counted`() {
        download(5)
        assertNull(rate.recentBps())
        assertNull(rate.averageBps())
    }

    @Test
    fun `the recent speed is over the last 10 s of download, and the average since the start`() {
        begin()
        download(10, bytesPerSecond = 2 * at8Mbit)
        download(10)
        assertEquals(8 * mbit, rate.recentBps())
        assertEquals(12 * mbit, rate.averageBps())
    }

    @Test
    fun `while no bytes come, as when the buffer is full, the speeds do not fall`() {
        begin()
        download(4)
        clock += 30_000 // the download stays open with no reads, and the next read only starts the clock again
        read(at8Mbit)
        download(2)
        assertEquals(8 * mbit, rate.recentBps())
        assertEquals(8 * mbit, rate.averageBps())
    }

    @Test
    fun `after a stop, the next start counts again from nothing`() {
        begin()
        download(4, bytesPerSecond = 2 * at8Mbit)
        rate.stop()
        assertNull(rate.averageBps())
        begin()
        download(3)
        assertEquals(8 * mbit, rate.averageBps())
    }
}
