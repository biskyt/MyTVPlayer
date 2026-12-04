package com.biskyt.mytvplayer.data

import android.os.Looper
import android.os.Process
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement

/**
 * Runs an update's work at a lower priority than the app's other threads (the owner, 2026-12-04), so that playback
 * and the screens get the processor first. While a coroutine with this element runs on a thread, the thread has the
 * priority [PRIORITY]. When it suspends, the thread gets its own priority back.
 *
 * [PRIORITY] is 5, not Android's background priority (10): from 10, Android also moves the thread to the background
 * group, which gets less of the processor even when nothing else runs. The main thread is not changed. Room's threads
 * also get it while they run an update's queries and writes (Room keeps the caller's context). Reads from the screens
 * are not held up by them: the database lets reads run during a write.
 */
internal object UpdatePriority : ThreadContextElement<Int?> {
    /** Android's priority (its nice value) for an update's threads. */
    const val PRIORITY = 5

    private object Key : CoroutineContext.Key<UpdatePriority>

    override val key: CoroutineContext.Key<*> get() = Key

    override fun updateThreadContext(context: CoroutineContext): Int? = lower()

    override fun restoreThreadContext(context: CoroutineContext, oldState: Int?) {
        if (oldState != null) runCatching { Process.setThreadPriority(oldState) }
    }

    /**
     * Gives this thread [PRIORITY] and returns its priority from before. Null when it is not changed: on the main
     * thread, or when the thread's priority is already [PRIORITY] or lower.
     */
    fun lower(): Int? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val old = Process.getThreadPriority(Process.myTid())
        if (old >= PRIORITY) return null
        return old.takeIf { runCatching { Process.setThreadPriority(PRIORITY) }.isSuccess }
    }
}
