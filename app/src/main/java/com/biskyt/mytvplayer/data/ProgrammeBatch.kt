package com.biskyt.mytvplayer.data

import android.content.Context
import com.biskyt.mytvplayer.SpareMemory

/**
 * How many programmes a guide update writes to the database in one go. Larger batches write less to the TV's flash
 * memory on a first load: each batch changes pages all over the programme table's indexes. But they hold more memory.
 * The owner (2026-11-30): "I don't want MyTVPlayer to use more memory than it needs to, to ensure it doesn't slow the
 * device down. But it can use more if there is plenty available." So, as the player's buffer does (BufferBytes):
 *
 * - With little free memory, or when Android says memory is short, a batch has [LEAST] rows, as before.
 * - Larger batches only when the batches held at once take at most an eighth of the device's free memory and of the
 *   app's free heap, whichever is less. The most is [MOST] rows.
 * - When two guides are read at the same time, each read holds its own batches: they share that eighth.
 */
internal object ProgrammeBatch {
    /** Fewer, larger writes are faster, above all on a TV's flash memory (1,000 to 2,500: a sixth less time writing). */
    const val LEAST = 2_500
    private const val MORE = 5_000
    const val MOST = 10_000

    /**
     * The memory one row holds, at most: the largest batch measured, from the iptv-epg.org UK and US guides, on Android
     * 7.1 (where text takes 2 bytes a character), divided by its rows. A batch of 10,000 rows held 3.6 MB on average and
     * 5.6 MB at most.
     */
    const val ROW_BYTES = 600L

    /** Batches held at once: the one being filled, one waiting and the one being written (see ProgrammeWriter). */
    private const val HELD = 3
    private const val SHARE = 8

    /**
     * The rows in a batch with [freeBytes] of the device's memory and [heapBytes] of the app's heap free, for each of
     * [reads] guides read at the same time.
     */
    fun rows(freeBytes: Long, heapBytes: Long, lowMemory: Boolean, reads: Int = 1): Int {
        if (lowMemory) return LEAST
        val share = minOf(freeBytes, heapBytes) / (SHARE * reads)
        return listOf(MOST, MORE).firstOrNull { HELD * it * ROW_BYTES <= share } ?: LEAST
    }

    /**
     * How guides are read on this device now, with [heapBytes] of the app's heap free and [cores]: [MOST_READS] at the
     * same time if they can be read [together] and the device can update movies with the channels (UpdatesTogether),
     * else one.
     */
    fun reads(
        context: Context,
        together: Boolean,
        heapBytes: Long = SpareMemory.freeHeap(),
        cores: Int = Runtime.getRuntime().availableProcessors()
    ): ProgrammeReads {
        val memory = SpareMemory.read(context, heapBytes) ?: return ProgrammeReads()
        val reads = if (together && UpdatesTogether.allowed(cores, memory)) MOST_READS else 1
        return ProgrammeReads(reads, rows(memory.deviceBytes, memory.heapBytes, memory.low, reads))
    }

    /** The most guides whose programmes are read at the same time (see EpgRepository.matchAndLoad). */
    const val MOST_READS = 2
}

/** How a guide update reads programmes: [reads] guides at the same time, each writing [batch] rows in one go. */
data class ProgrammeReads(val reads: Int = 1, val batch: Int = ProgrammeBatch.LEAST)
