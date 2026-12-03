package com.biskyt.mytvplayer.data

import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteStatement
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.ProgrammeEntity
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Writes a guide's programmes to the database in batches of [batchSize], on another thread while they are read (see
 * EpgRepository.importProgrammes). The file is unpacked on a third (see EpgRepository.open, and ReadAhead).
 */
internal class ProgrammeWriter(
    private val db: AppDatabase,
    private val batchSize: Int,
    /** Whether the guide has programmes stored already: if not, none can be stored as it is (see [write]). */
    private val stored: Boolean
) {
    private val epg = db.epg()

    /**
     * Opens the file with [open] and lets [read] go through it, giving its rows to `add`. With [allAtEnd], all are
     * written once the reading is done. Returns how long the writes took, in ms (they overlap with the reading).
     */
    suspend fun write(
        open: () -> InputStream,
        allAtEnd: Boolean,
        read: suspend (InputStream, add: suspend (ProgrammeEntity) -> Unit) -> Unit
    ): Long {
        var savingNs = 0L
        var batch = ArrayList<ProgrammeEntity>(batchSize)
        coroutineScope {
            val writes = Channel<List<ProgrammeEntity>>(WRITES_AHEAD)
            val writer = launch(Dispatchers.IO) {
                for (rows in writes) {
                    val started = System.nanoTime()
                    write(rows)
                    savingNs += System.nanoTime() - started
                }
            }
            try {
                open().use { input ->
                    read(input) { row ->
                        batch += row
                        if (batch.size >= batchSize && !allAtEnd) {
                            writes.send(batch)
                            batch = ArrayList(batchSize)
                        }
                    }
                }
                if (batch.isNotEmpty()) writes.send(batch)
            } finally {
                writes.close()
            }
            writer.join()
        }
        return savingNs / 1_000_000
    }

    /**
     * Writes [rows] (programmes read again carry a new stamp). A programme stored already as it is gets only the new
     * stamp: it stays where it is, and so do its index entries. Written in full, each was deleted and added again with
     * both its indexes, so an update wrote about 1.5 times what the first load did. On a TV's flash memory, the writes
     * are much of an update's time. Plain UPDATE and INSERT: SQLite 3.9 (Android 7.1) has them.
     */
    private suspend fun write(rows: List<ProgrammeEntity>) = db.withTransaction {
        val changed = if (stored) {
            db.openHelper.writableDatabase.compileStatement(RESTAMP).use { restamp -> rows.filter { restamp.restamp(it) == 0 } }
        } else {
            rows
        }
        if (changed.isNotEmpty()) epg.insertProgrammes(changed)
    }

    /** Gives [p] its new stamp if it is stored as it is; returns 0 if not (it is new, or changed). */
    private fun SupportSQLiteStatement.restamp(p: ProgrammeEntity): Int {
        clearBindings()
        bindLong(1, p.stamp)
        bindLong(2, p.sourceId)
        bindString(3, p.xmlId)
        bindLong(4, p.startMs)
        bindLong(5, p.stopMs)
        bindString(6, p.title)
        bindOrNull(7, p.subtitle)
        bindOrNull(8, p.description)
        bindLong(9, p.kind.toLong())
        bindOrNull(10, p.season)
        bindOrNull(11, p.episode)
        return executeUpdateDelete()
    }

    private fun SupportSQLiteStatement.bindOrNull(i: Int, v: String?) = if (v == null) bindNull(i) else bindString(i, v)

    private fun SupportSQLiteStatement.bindOrNull(i: Int, v: Int?) = if (v == null) bindNull(i) else bindLong(i, v.toLong())

    internal companion object {
        /** `IS` compares nulls as equal values. It names every column apart from the stamp (ProgrammeWriterTest checks). */
        const val RESTAMP = """UPDATE programme SET stamp = ? WHERE sourceId = ? AND xmlId = ? AND startMs = ? AND stopMs = ?
            AND title = ? AND subtitle IS ? AND description IS ? AND kind = ? AND season IS ? AND episode IS ?"""

        /**
         * Batches read but not yet written, at most: the reading waits for the database beyond this. With the one being
         * written and the one being filled, three batches at most (see ProgrammeBatch).
         */
        private const val WRITES_AHEAD = 1
    }
}

/** Counts what is read of a file of [length] bytes and reports the percentage done, for progress messages. */
internal class CountingInputStream(input: InputStream, private val length: Long, private val onPercent: (Int) -> Unit) :
    java.io.FilterInputStream(input) {
    private var read = 0L
    private var reported = -1

    override fun read(): Int = super.read().also { if (it >= 0) count(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it.toLong()) }

    private var reportedAt = 0L

    private fun count(n: Long) {
        if (length <= 0) return
        read += n
        val percent = (read * 100 / length).toInt().coerceAtMost(100)
        // Every progress message redraws the progress shown: at most twice a second.
        val now = System.currentTimeMillis()
        if (percent != reported && (now - reportedAt >= REPORT_EVERY_MS || percent == 100)) {
            reported = percent
            reportedAt = now
            onPercent(percent)
        }
    }
}

/** How often progress is reported, at most (a file being read, a guide being matched). */
internal const val REPORT_EVERY_MS = 500L
