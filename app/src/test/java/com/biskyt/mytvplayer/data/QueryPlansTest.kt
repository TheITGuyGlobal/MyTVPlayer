package com.biskyt.mytvplayer.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.sortedCards
import com.biskyt.mytvplayer.testutil.PlainApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * How SQLite reads the tables for the queries that were slow on large playlists (45,000 channels, 300,000 programmes).
 * SQLite chooses the order and the index itself, and an equal-looking index took its choice: these keep it.
 *
 * The plan here is that of the tests' SQLite (3.32 in Robolectric), which is older than a new device's (3.53). It can
 * choose the fast plan also without the words that fix it, where a newer one does not (MyPlexPlayer's finding,
 * 2026-12-24: its favourites query). So each test also checks that the query's own text has those words (CROSS JOIN
 * for the order of the tables, a "+" before a column to keep an index from it): they hold on every version.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class QueryPlansTest {
    private val asked = ArrayList<Pair<String, List<Any?>>>()
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryCallback({ sql, args -> if (reads.containsMatchIn(sql)) asked += sql to args }, Runnable::run)
        .build()
    private val kinds = ChannelKinds.ALL.values

    /** A query that reads: it starts with SELECT, or with WITH for one that names its parts first. */
    private val reads = Regex("""^\s*(SELECT|WITH)\b""")

    @After
    fun tearDown() = db.close()

    /** The text of the query that [block] runs, with its spaces and line ends as single spaces. */
    private var sql = ""

    /** The steps of SQLite's plan for the query that [block] runs, in order. Its text is then in [sql]. */
    private fun plan(block: suspend () -> Unit): List<String> {
        asked.clear()
        runBlocking { block() }
        val (text, args) = asked.single()
        sql = text.replace(spaces, " ")
        return db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $text", args.toTypedArray()).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("detail"))) }
        }
    }

    private val spaces = Regex("""\s+""")

    /** Whether the plan's [step] reads [table], named [alias] in the query: "SEARCH TABLE t AS a" up to SQLite 3.35, "SEARCH a" since. */
    private fun reads(step: String, table: String, alias: String) =
        step.contains("$table AS $alias") || Regex("""^(SEARCH|SCAN) $alias\b""").containsMatchIn(step)

    /** The query's text has [words]: what fixes its plan on every SQLite version. */
    private fun assertSql(words: String) = assertTrue("\"$words\" is not in: $sql", sql.contains(words))

    @Test
    fun `new episodes are read from their own few rows, and the watch list's series from the watch list`() {
        val queries = listOf<suspend () -> Unit>(
            { db.newEpisodes().observe(1, 0, 20, 0.9).first() },
            { db.newEpisodes().observeLauncher(1, 0, 20, 0.9).first() },
            { db.newEpisodes().toContinue(1, 0.9) },
        )
        for (query in queries) {
            val steps = plan(query)
            assertSql("new_episode n CROSS JOIN vod_favourite f")
            assertSql("CROSS JOIN series s")
            assertTrue("$steps", steps.any { reads(it, "series", "s") && "SEARCH" in it && "seriesId=?" in it })
        }
        val steps = plan { db.newEpisodes().due(1) }
        assertSql("vod_favourite f CROSS JOIN series s")
        assertTrue("$steps", steps.any { reads(it, "series", "s") && "SEARCH" in it && "seriesId=?" in it })
    }

    @Test
    fun `favourite channels are read from the favourites, not from every channel`() {
        val queries = listOf<suspend () -> Unit>(
            { db.channels().observeFavourites(1, 50, kinds).first() },
            { db.channels().observeLauncherFavourites(1, 50).first() },
            { db.channels().idsFavourites(1, kinds) },
            { db.channels().launcherMayOpen(1, 2) },
        )
        for (query in queries) {
            val steps = plan(query)
            // The first table read is the favourites, then each one's channel by its key.
            // (Not "SCAN CONSTANT ROW", which reads no table.)
            val tables = steps.filter { (it.startsWith("SEARCH") || it.startsWith("SCAN")) && "CONSTANT ROW" !in it }
            assertTrue(steps.toString(), reads(tables[0], "favourite", "f"))
            assertTrue(steps.toString(), reads(tables[1], "channel", "c") && tables[1].contains("streamId=?"))
            assertSql("FROM favourite f CROSS JOIN channel c")
        }
    }

    @Test
    fun `the deleted playlists that left rows are found in each table's index, not in all its rows`() {
        val steps = plan { db.playlists().deletedWithRows() }
        val tables = listOf("channel", "category", "channel_epg_mapping", "movie", "series", "episode")
        // Every read of a large table is a search in its index (the least id, then the next id over the last).
        for (table in tables) {
            val ofTable = steps.filter { Regex("""(SEARCH|SCAN)( TABLE)? $table\b""").containsMatchIn(it) }
            assertEquals(steps.toString(), 2, ofTable.size)
            assertTrue(steps.toString(), ofTable.all { it.startsWith("SEARCH") && it.contains("INDEX") })
        }
    }

    @Test
    fun `a typed channel number uses the index on the number`() {
        val steps = plan { db.channels().byNumber(1, 101, kinds) }
        assertTrue(steps.toString(), steps.first().contains("index_channel_playlistId_number"))
        assertSql("AND +hidden = 0")
    }

    @Test
    fun `a Catch-up category's channels come from the category's index, in its order`() {
        val steps = plan { db.channels().idsCatchupCategory(1, "5", kinds) }
        assertTrue(steps.toString(), steps.first().contains("index_channel_playlistId_categoryId_hidden_position_name"))
        assertFalse(steps.toString(), steps.any { it.contains("ORDER BY") })
        assertSql("AND +archiveDays > 0")
    }

    @Test
    fun `programme search reads each guide channel's programmes from now once, then finds a title's channels`() {
        val steps = plan { db.epg().searchProgrammes(1, "news", 0, 50) }
        // After the guide channels in use (a subquery), the tables in this order.
        val p = steps.indexOfFirst { reads(it, "programme", "p") }
        val m = steps.indexOfFirst { reads(it, "channel_epg_mapping", "m") }
        val c = steps.indexOfFirst { reads(it, "channel", "c") }
        assertTrue(steps.toString(), p in 0 until m && m < c)
        assertSql("CROSS JOIN programme p ON")
        assertSql("CROSS JOIN channel_epg_mapping m ON")
        assertSql("AND +m.playlistId = ")
        assertSql("CROSS JOIN channel c ON")
        // Only the programmes from now, by the key.
        assertTrue(steps.toString(), steps[p].contains("sourceId=? AND xmlId=? AND startMs>?"))
        // The channels that use a guide channel, by the index on it.
        assertTrue(steps.toString(), steps[m].contains("index_channel_epg_mapping_sourceId_xmlId"))
    }

    @Test
    fun `film and series search tests the titles in an index that has them, not in the table`() {
        for (steps in listOf(plan { db.vod().searchMovies(1, "ncis", 31) }, plan { db.vod().searchSeries(1, "ncis", 31) })) {
            val scan = steps.first { it.contains("playlistId=?") && it.contains("title_categoryId") }
            // Either of the indexes with the title and the category: both are much smaller than the table.
            assertTrue(steps.toString(), scan.contains("COVERING INDEX"))
        }
        // The titles found, then each one's row: in that order.
        plan { db.vod().searchMovies(1, "ncis", 31) }
        assertSql(") h CROSS JOIN movie m ON m.rowid = h.found")
        plan { db.vod().searchSeries(1, "ncis", 31) }
        assertSql(") h CROSS JOIN series s ON s.rowid = h.found")
    }

    @Test
    fun `a grid of all the films or series in a sorted order is read in an index's order, with no sort`() {
        for (movies in listOf(true, false)) {
            val orders = mapOf(
                VodSort.TITLE to "_playlistId_title_categoryId",
                VodSort.RATING_HIGH to "_playlistId_rating_title_categoryId",
                VodSort.RATING_LOW to "_playlistId_rating_title_categoryId",
            )
            for ((sort, index) in orders) {
                val query = sortedCards(movies, 1, null, "", sort)
                val steps = db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN ${query.sql}").use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("detail"))) }
                }
                assertTrue("$sort $steps", steps.first().contains(index))
                assertFalse("$sort $steps", steps.any { it.contains("ORDER BY") })
            }
        }
    }
}
