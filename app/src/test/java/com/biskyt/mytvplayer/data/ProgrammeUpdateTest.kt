package com.biskyt.mytvplayer.data

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import com.biskyt.mytvplayer.data.db.ProgrammeEntity
import com.biskyt.mytvplayer.testutil.PlainApp
import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A guide's update writes only the programmes that are new or changed, and deletes those that the file no longer has. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class ProgrammeUpdateTest {
    private val writes = ArrayList<String>()
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryCallback({ sql, _ ->
            if (sql.contains("programme") &&
                !sql.trimStart().startsWith("SELECT")
            ) {
                writes += sql
            }
        }, Runnable::run)
        .build()
    private val source = runBlocking { db.epg().insertSource(EpgSourceEntity(name = "Guide", url = "http://g")) }

    @After
    fun tearDown() = db.close()

    private fun programme(xmlId: String, hour: Int, title: String, stamp: Long, description: String? = null) =
        ProgrammeEntity(source, xmlId, hour * HOUR, (hour + 1) * HOUR, title, null, description, stamp)

    /** One update that reads [rows], all with the stamp [stamp]; with [only], a read of those guide channels alone. */
    private fun update(stamp: Long, rows: List<ProgrammeEntity>, only: List<String>? = null) = runBlocking {
        val writer = ProgrammeWriter(db, batchSize = 2, stored = db.epg().hasProgrammes(source))
        writer.write({ ByteArrayInputStream(ByteArray(0)) }, allAtEnd = false) { _, add -> rows.forEach { add(it) } }
        db.withTransaction { writer.deleteOthers(source, stamp, only) }
    }

    /** Each stored programme as "channel hour title", with the stamp of the update that wrote it. */
    private fun stored() =
        db.openHelper.readableDatabase.query("SELECT xmlId, startMs, title, stamp FROM programme ORDER BY xmlId, startMs").use { c ->
            buildList { while (c.moveToNext()) add("${c.getString(0)} ${c.getLong(1) / HOUR} ${c.getString(2)}" to c.getLong(3)) }
        }

    @Test
    fun `an update writes the new and changed programmes, deletes the ones gone, and leaves the others as they are`() {
        update(
            1,
            listOf(
                programme("a", 1, "One", 1),
                programme("a", 2, "Two", 1, "About two"),
                programme("a", 3, "Three", 1),
                programme("b", 1, "B", 1)
            )
        )
        writes.clear()

        // The same file again: nothing is written.
        update(
            2,
            listOf(
                programme("a", 1, "One", 2),
                programme("a", 2, "Two", 2, "About two"),
                programme("a", 3, "Three", 2),
                programme("b", 1, "B", 2)
            )
        )
        assertEquals(emptyList<String>(), writes)

        // Hour 1 is gone, hour 2 has a new description, hour 4 is new. The channel b is no longer in the file.
        update(3, listOf(programme("a", 2, "Two", 3, "More about two"), programme("a", 3, "Three", 3), programme("a", 4, "Four", 3)))
        assertEquals(listOf("a 2 Two" to 3L, "a 3 Three" to 1L, "a 4 Four" to 3L), stored())
    }

    @Test
    fun `a read of some guide channels deletes only their programmes`() {
        update(1, listOf(programme("a", 1, "One", 1), programme("a", 2, "Two", 1), programme("b", 1, "B", 1)))
        update(2, listOf(programme("a", 2, "Two", 2), programme("a", 3, "Three", 2)), only = listOf("a"))
        assertEquals(listOf("a 2 Two" to 1L, "a 3 Three" to 2L, "b 1 B" to 1L), stored())
    }

    @Test
    fun `a programme that is in the file two times, the second time changed, is stored as the last one`() {
        update(1, listOf(programme("a", 1, "One", 1)))
        update(2, listOf(programme("a", 1, "One", 2), programme("a", 1, "Uno", 2)))
        assertEquals(listOf("a 1 Uno" to 2L), stored())
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
