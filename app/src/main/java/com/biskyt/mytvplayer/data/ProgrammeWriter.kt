package com.biskyt.mytvplayer.data

import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteStatement
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.MAX_SQL_ARGS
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

    /** The rows (by rowid) found stored as the file has them: they keep their old stamp. Only when [stored]. */
    private var inFile = LongArray(0)
    private var inFileCount = 0

    private fun keep(rowId: Long) {
        if (inFileCount == inFile.size) inFile = inFile.copyOf(maxOf(inFile.size * 2, batchSize))
        inFile[inFileCount++] = rowId
    }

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
     * Writes the [rows] that are new or changed. A programme stored already as it is is only read: nothing of it is
     * written. (Up to 1.64.5 it got the update's stamp, which wrote its whole row again: 49 MB for 300,000 programmes
     * that did not change.) On a TV's flash memory, the writes are much of an update's time. The rows found are noted,
     * for [deleteOthers]. Plain SELECT and INSERT: SQLite 3.9 (Android 7.1) has them.
     */
    private suspend fun write(rows: List<ProgrammeEntity>) = db.withTransaction {
        if (!stored) {
            epg.insertProgrammes(rows)
            return@withTransaction
        }
        val changed = db.openHelper.writableDatabase.compileStatement(FIND).use { find ->
            rows.filterNot { row -> find.rowId(row).let { id -> (id != NONE).also { found -> if (found) keep(id) } } }
        }
        // These carry the update's stamp, which tells them from the rows to delete (see deleteOthers).
        if (changed.isNotEmpty()) epg.insertProgrammes(changed)
    }

    /**
     * Deletes the source's stored programmes that the file read no longer has (of [xmlIds] only, if given): those with a
     * stamp before this update's [stamp] that were not found as the file has them. Call it once the whole file is
     * written, in the transaction that ends the update.
     *
     * The rows are known by their rowids, which only VACUUM changes: it does not run while programmes are read (see
     * EpgRepository.compact). They are read for a few guide channels at a time: Android reads a long list of rows in
     * parts, and starts the query again for each part.
     */
    suspend fun deleteOthers(sourceId: Long, stamp: Long, xmlIds: List<String>? = null) {
        // Nothing was stored before, so all that is stored now is from this file.
        if (!stored) return
        inFile.sort(0, inFileCount)
        val gone = (xmlIds ?: epg.programmeXmlIds(sourceId)).chunked(CHANNELS_AT_ONCE).flatMap { ids ->
            epg.olderProgrammeRowIds(sourceId, ids, stamp).filter { inFile.binarySearch(it, 0, inFileCount) < 0 }
        }
        gone.chunked(MAX_SQL_ARGS).forEach { epg.deleteProgrammeRows(it) }
    }

    /** The rowid of [p] if it is stored as it is, or [NONE] (it is new, or changed). */
    private fun SupportSQLiteStatement.rowId(p: ProgrammeEntity): Long {
        clearBindings()
        bindLong(1, p.sourceId)
        bindString(2, p.xmlId)
        bindLong(3, p.startMs)
        bindLong(4, p.stopMs)
        bindString(5, p.title)
        bindOrNull(6, p.subtitle)
        bindOrNull(7, p.description)
        bindLong(8, p.kind.toLong())
        bindOrNull(9, p.season)
        bindOrNull(10, p.episode)
        return simpleQueryForLong()
    }

    private fun SupportSQLiteStatement.bindOrNull(i: Int, v: String?) = if (v == null) bindNull(i) else bindString(i, v)

    private fun SupportSQLiteStatement.bindOrNull(i: Int, v: Int?) = if (v == null) bindNull(i) else bindLong(i, v.toLong())

    internal companion object {
        private const val NONE = -1L

        /** Guide channels whose rows [deleteOthers] reads in one query: a few thousand rows, with past days kept too. */
        private const val CHANNELS_AT_ONCE = 50

        /**
         * The rowid of a programme stored with these values, or [NONE]. `IS` compares nulls as equal values. It names
         * every column apart from the stamp (ProgrammeWriterTest checks).
         */
        const val FIND = """SELECT COALESCE((SELECT rowid FROM programme WHERE sourceId = ? AND xmlId = ? AND startMs = ?
            AND stopMs = ? AND title = ? AND subtitle IS ? AND description IS ? AND kind = ? AND season IS ? AND episode IS ?),
            $NONE)"""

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
