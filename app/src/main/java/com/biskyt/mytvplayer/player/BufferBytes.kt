package com.biskyt.mytvplayer.player

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl

/**
 * How many bytes the player can hold ahead (the owner, 2026-11-30): "I don't want MyTVPlayer to use more memory than
 * it needs to, to ensure it doesn't slow the device down. But it can use more if there is plenty available."
 *
 * - The Buffer setting gives the least, and Small keeps it (PlaybackEngine). A device with little free memory gets
 *   only this, as before the memory-based limit.
 * - When more is free, the limit is a quarter of the device's free memory or a quarter of the app's free heap,
 *   whichever is less, and never more than media3's own default ([MOST_BYTES]). The player keeps its buffer on the
 *   app's heap, with the pictures and the lists.
 * - The Buffer setting's time ahead still stops the download first when the stream's bit rate is low.
 */
@OptIn(UnstableApi::class)
internal object BufferBytes {
    private const val SHARE = 4

    /** Media3's own default for video with audio, about 137 MB. */
    const val MOST_BYTES = DefaultLoadControl.DEFAULT_VIDEO_BUFFER_SIZE + DefaultLoadControl.DEFAULT_AUDIO_BUFFER_SIZE

    /**
     * The limit, at least [least], with [freeBytes] of the device's memory and [heapBytes] of the app's heap free.
     * With [lowMemory] (Android says that memory is short), it is [least].
     */
    fun limit(least: Int, freeBytes: Long, heapBytes: Long, lowMemory: Boolean): Int {
        if (lowMemory) return least
        val share = minOf(freeBytes, heapBytes) / SHARE
        return maxOf(least.toLong(), minOf(share, MOST_BYTES.toLong())).toInt()
    }

    /** The limit on this device now, at least [least], with [heapBytes] of the app's heap free. */
    fun limit(context: Context, least: Int, heapBytes: Long = freeHeap()): Int {
        val activities = context.getSystemService(ActivityManager::class.java) ?: return least
        val memory = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
        return limit(least, memory.availMem, heapBytes, memory.lowMemory)
    }

    private fun freeHeap() = Runtime.getRuntime().run { maxMemory() - (totalMemory() - freeMemory()) }
}
