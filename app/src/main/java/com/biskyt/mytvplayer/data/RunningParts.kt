package com.biskyt.mytvplayer.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/**
 * The last state of each part of some work that runs now (for example, guides that download at the same time), in the
 * order they started, or in the order of their keys with [order]. [onShow] gets the state alone when one part runs, or
 * all of them through [together] when several run. When a part ends, the others show again. A cancelled part shows
 * nothing more: the work has stopped.
 */
internal class RunningParts<K, S : Any>(
    private val together: (List<S>) -> S,
    private val order: Comparator<in K>? = null,
    private val onShow: (S) -> Unit
) {
    private val running = LinkedHashMap<K, S?>()

    /** Runs [block] as the part [key]. It gives its states to the function that it gets. */
    suspend fun <T> run(key: K, block: suspend (show: (S) -> Unit) -> T): T {
        synchronized(running) { running[key] = null }
        try {
            return block { state ->
                synchronized(running) {
                    running[key] = state
                    show()
                }
            }
        } finally {
            val shows = currentCoroutineContext().isActive
            synchronized(running) {
                running -= key
                if (shows) show()
            }
        }
    }

    private fun show() {
        val parts = order?.let { running.entries.sortedWith(compareBy(it) { e -> e.key }) } ?: running.entries
        val states = parts.mapNotNull { it.value }
        when (states.size) {
            0 -> Unit
            1 -> onShow(states.single())
            else -> onShow(together(states))
        }
    }
}
