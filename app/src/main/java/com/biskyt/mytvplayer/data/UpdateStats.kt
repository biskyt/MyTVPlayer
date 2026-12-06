package com.biskyt.mytvplayer.data

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The last run of one part of an update: when it started ([startedAt], epoch ms), how long it took ([ms]) and what it
 * loaded. [channels] is for the channels. [movies] and [series] are for the movies and series: null when the lists
 * were not read again, because they did not change. [failed] is true when the part stopped with an error.
 * [downloadMs] is how long the part's lists took to download (null: not timed, as before 1.55.0).
 */
@Serializable
data class PartStats(
    val startedAt: Long,
    val ms: Long,
    val channels: Int? = null,
    val movies: Int? = null,
    val series: Int? = null,
    val failed: Boolean = false,
    val downloadMs: Long? = null,
) {
    /** When the part ended (epoch ms). */
    val endedAt: Long get() = startedAt + ms
}

/** How long one guide's steps took in its last update. The page shows the source's name and lastError. */
@Serializable
data class GuideStats(val sourceId: Long, val times: GuideTimes)

/** The last run of each part of the updates, for the "Last update" page. A part that did not run yet is null. */
@Serializable
data class UpdateStats(
    val channels: PartStats? = null,
    val vod: PartStats? = null,
    val guide: PartStats? = null,
    val guides: List<GuideStats> = emptyList(),
)

/**
 * Keeps [UpdateStats] in a file, so that the page shows them after a restart too. Only numbers, times and the guides'
 * ids are saved: the page puts them in words (see "Saved data stays language-neutral" in CLAUDE.md).
 */
class UpdateStatsStore(dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val file = File(dir, "last-update.json")

    /** Read when first used, not while the app starts. */
    private val _stats by lazy { MutableStateFlow(read()) }
    val stats: StateFlow<UpdateStats> get() = _stats.asStateFlow()
    private val writing = Mutex()

    /**
     * Runs [block] and records it with [record]: it gets the part's stats and the block's result (null when the block
     * failed). A failure is recorded and then thrown again. A part that is stopped (a switch to another playlist) is not
     * recorded.
     */
    @Suppress("TooGenericExceptionCaught") // recorded, then thrown again
    suspend fun <T> measure(record: UpdateStats.(PartStats, T?) -> UpdateStats, block: suspend () -> T): T {
        val start = clock()
        val result = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            save { it.record(PartStats(start, clock() - start, failed = true), null) }
            throw e
        }
        save { it.record(PartStats(start, clock() - start), result) }
        return result
    }

    /** Parts that run at the same time end at different times: one write at a time, of the newest stats. */
    private suspend fun save(change: (UpdateStats) -> UpdateStats) = withContext(Dispatchers.IO + NonCancellable) {
        writing.withLock {
            val now = _stats.updateAndGet(change)
            runCatching { file.writeText(json.encodeToString(UpdateStats.serializer(), now)) }
        }
    }

    private fun read(): UpdateStats = runCatching {
        json.decodeFromString(UpdateStats.serializer(), file.readText())
    }.getOrDefault(UpdateStats())

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
