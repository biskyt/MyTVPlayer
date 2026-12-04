package com.biskyt.mytvplayer.data

import android.content.Context
import com.biskyt.mytvplayer.SpareMemory

/**
 * Whether movies and series can update at the same time as the channels and the guide (the owner, 2026-12-04). That
 * uses more cores and memory, so only a device with cores and memory to spare does it. The device needs:
 * - at least [CORES] cores,
 * - no warning from Android that memory is short,
 * - [SHARE] times [NEED_BYTES] in free memory, on the device and in the app's heap (as for a guide's write batch,
 *   ProgrammeBatch).
 *
 * The movie lists read their files a part at a time. Their batches and read buffers need about [NEED_BYTES].
 */
internal object UpdatesTogether {
    const val CORES = 4
    const val NEED_BYTES = 16L * 1024 * 1024
    private const val SHARE = 8

    fun allowed(cores: Int, memory: SpareMemory?): Boolean =
        cores >= CORES && memory != null && !memory.low && NEED_BYTES * SHARE <= minOf(memory.deviceBytes, memory.heapBytes)

    fun allowed(context: Context): Boolean = allowed(Runtime.getRuntime().availableProcessors(), SpareMemory.read(context))
}
