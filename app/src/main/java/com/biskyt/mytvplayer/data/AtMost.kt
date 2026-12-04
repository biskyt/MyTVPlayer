package com.biskyt.mytvplayer.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore

/**
 * Runs [block] for each item, at most [n] at the same time. They start in the order of the items. Returns the results in
 * that order.
 */
internal suspend fun <T, R> Iterable<T>.mapAtMost(n: Int, block: suspend (T) -> R): List<R> = coroutineScope {
    val slots = Semaphore(n)
    // A place is taken here, in the items' order, before each starts: started first, they could take them in any order.
    map { item ->
        slots.acquire()
        async {
            try {
                block(item)
            } finally {
                slots.release()
            }
        }
    }.awaitAll()
}
