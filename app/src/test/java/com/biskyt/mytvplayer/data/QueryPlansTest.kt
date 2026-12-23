package com.biskyt.mytvplayer.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.testutil.PlainApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * How SQLite reads the tables for the queries that were slow on large playlists (45,000 channels, 300,000 programmes).
 * SQLite chooses the order and the index itself, and an equal-looking index took its choice: these keep it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class QueryPlansTest {
    private val asked = ArrayList<Pair<String, List<Any?>>>()
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryCallback({ sql, args -> if (sql.trimStart().startsWith("SELECT")) asked += sql to args }, Runnable::run)
        .build()
    private val kinds = ChannelKinds.ALL.values

    @After
    fun tearDown() = db.close()

    /** The steps of SQLite's plan for the query that [block] runs, in order. */
    private fun plan(block: suspend () -> Unit): List<String> {
        asked.clear()
        runBlocking { block() }
        val (sql, args) = asked.single()
        return db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql", args.toTypedArray()).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("detail"))) }
        }
    }

    @Test
    fun `favourite channels are read from the favourites, not from every channel`() {
        val plans = listOf(
            plan { db.channels().observeFavourites(1, 50, kinds).first() },
            plan { db.channels().observeLauncherFavourites(1, 50).first() },
            plan { db.channels().idsFavourites(1, kinds) },
            plan { db.channels().launcherMayOpen(1, 2) },
        )
        for (steps in plans) {
            // The first table read is the favourites, then each one's channel by its key.
            val tables = steps.filter { it.startsWith("SEARCH") || it.startsWith("SCAN TABLE") }
            assertTrue(steps.toString(), tables[0].contains("favourite AS f"))
            assertTrue(steps.toString(), tables[1].contains("channel AS c") && tables[1].contains("streamId=?"))
        }
    }

    @Test
    fun `a typed channel number uses the index on the number`() {
        val steps = plan { db.channels().byNumber(1, 101, kinds) }
        assertTrue(steps.toString(), steps.first().contains("index_channel_playlistId_number"))
    }

    @Test
    fun `a Catch-up category's channels come from the category's index, in its order`() {
        val steps = plan { db.channels().idsCatchupCategory(1, "5", kinds) }
        assertTrue(steps.toString(), steps.first().contains("index_channel_playlistId_categoryId_hidden_position_name"))
        assertFalse(steps.toString(), steps.any { it.contains("ORDER BY") })
    }

    @Test
    fun `programme search reads each guide channel's programmes from now once, then finds a title's channels`() {
        val steps = plan { db.epg().searchProgrammes(1, "news", 0, 50) }
        // After the guide channels in use (a subquery), the tables in this order.
        val p = steps.indexOfFirst { it.contains("programme AS p") }
        val m = steps.indexOfFirst { it.contains("channel_epg_mapping AS m") }
        val c = steps.indexOfFirst { it.contains("channel AS c") }
        assertTrue(steps.toString(), p in 0 until m && m < c)
        // Only the programmes from now, by the key.
        assertTrue(steps.toString(), steps[p].contains("sourceId=? AND xmlId=? AND startMs>?"))
        // The channels that use a guide channel, by the index on it.
        assertTrue(steps.toString(), steps[m].contains("index_channel_epg_mapping_sourceId_xmlId"))
    }
}
