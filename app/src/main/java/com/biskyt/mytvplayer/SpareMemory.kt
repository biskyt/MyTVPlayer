package com.biskyt.mytvplayer

import android.app.ActivityManager
import android.content.Context

/**
 * The memory free now: [deviceBytes] of the device's memory and [heapBytes] of the app's heap. [low] is true when
 * Android says that memory is short. The player's buffer (BufferBytes) and a guide's write batch (ProgrammeBatch) use
 * more memory only when much is free.
 */
internal data class SpareMemory(val deviceBytes: Long, val heapBytes: Long, val low: Boolean) {
    companion object {
        /** The memory free on this device now, with [heapBytes] of the app's heap free. Null when Android does not say. */
        fun read(context: Context, heapBytes: Long = freeHeap()): SpareMemory? {
            val activities = context.getSystemService(ActivityManager::class.java) ?: return null
            val memory = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
            return SpareMemory(memory.availMem, heapBytes, memory.lowMemory)
        }

        /** The app's heap that is free now: what it can still grow by, plus what is free inside it. */
        fun freeHeap() = Runtime.getRuntime().run { maxMemory() - (totalMemory() - freeMemory()) }
    }
}
