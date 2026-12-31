package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.VOD_EPISODE
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The look for new episodes after an update of the series (issue 287; see NewEpisodesCheck). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class NewEpisodesCheckTest {
    /** An episode as the provider lists it: [added] in seconds, null when it does not say. */
    private data class Ep(val id: Long, val season: Int, val number: Int, val added: Long?)

    private val start = System.currentTimeMillis() / 1_000
    private val episodes = mutableListOf(Ep(1, 1, 1, OLD), Ep(2, 1, 2, OLD + 10), Ep(3, 2, 1, OLD + 20))
    private var modified = OLD
    private val provider = FakeProvider().apply {
        seriesModified = { modified }
        seriesInfo = {
            episodes.joinToString(",", """{"info":{"plot":"P"},"episodes":{"1":[""", "]}}") { e ->
                val added = e.added?.let { ""","added":"$it"""" }.orEmpty()
                """{"id":"${e.id}","episode_num":${e.number},"season":${e.season},"title":"T","container_extension":"mkv"$added}"""
            }
        }
    }
    private val c = ApplicationProvider.getApplicationContext<TestApp>().container
    private var pid = 0L

    @Before
    fun setUp() = runBlocking<Unit> {
        c.settings.newEpisodesSince()
        pid = c.addHomeTv(provider, vod = true)
        c.vod.setFavourite(pid, CAT_SERIES, 77, true)
    }

    @After
    fun tearDown() = provider.close()

    /** Updates the series, and says how many series it asked the provider about. */
    private suspend fun update(): Int {
        provider.requests.clear()
        c.sync.refreshVod(pid).join()
        c.sync.awaitNewEpisodes()
        return provider.requests.count { it.endsWith("get_series_info") }
    }

    private suspend fun add(vararg new: Ep) {
        episodes += new
        modified++
        update()
    }

    private suspend fun row(settings: Settings = Settings()) =
        c.db.newEpisodeCards(pid, flowOf(settings)).first().map { Triple(it.series.title, it.season, it.number) }

    private suspend fun watch(e: Ep, at: Long, hasNext: Boolean = false, position: Long = 1_000) = c.vod.saveProgress(
        WatchProgressEntity(
            pid, VOD_EPISODE, e.id, position, 1_000, at, "Line of Duty", null,
            seriesId = 77, season = e.season, episode = e.number, episodeTitle = "T", hasNext = hasNext
        )
    )

    private suspend fun carryOn() = c.vod.observeCarryOn(pid).first().map { it.itemId }

    @Test
    fun `a new episode of a series in the watch list shows, and a series that did not change costs no request`() = runBlocking {
        assertEquals("the first look", 1, update())
        assertEquals("nothing from before", emptyList<Any>(), row())
        assertEquals(0, update())
        add(Ep(4, 2, 2, start + 5), Ep(5, 2, 3, start + 6))
        assertEquals("once, with the most recent", listOf(Triple("Line of Duty", 2, 3)), row())
        // Watched: the one before it is left, and then none.
        watch(episodes[4], at = 1)
        assertEquals(listOf(Triple("Line of Duty", 2, 2)), row())
        watch(episodes[3], at = 2)
        assertEquals(emptyList<Any>(), row())
    }

    @Test
    fun `an episode from before the series was in the watch list is not new`() = runBlocking {
        // (Each time is after the install.)
        add(Ep(4, 2, 2, start + DAY / 1_000))
        assertEquals("added to the watch list before it", 1, row().size)
        c.vod.setFavourite(pid, CAT_SERIES, 77, false)
        c.vod.setFavourite(pid, CAT_SERIES, 77, true, at = System.currentTimeMillis() + DAY)
        assertEquals("a first look again", 1, update())
        assertEquals(emptyList<Any>(), row())
    }

    @Test
    fun `the row follows its settings, and goes with the watch list`() = runBlocking {
        update()
        add(Ep(4, 2, 2, start))
        assertEquals(1, row().size)
        assertEquals(emptyList<Any>(), row(Settings(newEpisodes = false)))
        assertEquals(emptyList<Any>(), row(Settings(newEpisodesMost = 0)))
        c.db.newEpisodes().insert(c.db.newEpisodes().of(pid, 77).map { it.copy(addedAt = System.currentTimeMillis() - 8 * DAY) })
        assertEquals(emptyList<Any>(), row(Settings(newEpisodesDays = 7)))
        assertEquals(1, row(Settings(newEpisodesDays = 14)).size)
        c.vod.setFavourite(pid, CAT_SERIES, 77, false)
        assertEquals(emptyList<Any>(), row())
        assertEquals("nothing kept", emptyList<Any>(), c.db.newEpisodes().of(pid, 77))
    }

    @Test
    fun `with both settings off, nothing is asked`() = runBlocking {
        c.settings.update { it.copy(newEpisodes = false, newEpisodesCarryOn = false) }
        assertEquals(0, update())
        c.settings.update { it.copy(newEpisodesCarryOn = true) }
        assertEquals(1, update())
    }

    @Test
    fun `a request that fails changes nothing, and the next update asks again`() = runBlocking {
        update()
        val reply = provider.seriesInfo
        provider.seriesInfo = { "<html>busy</html>" }
        add(Ep(4, 2, 2, start))
        assertEquals(emptyList<Any>(), row())
        provider.seriesInfo = reply
        assertEquals(1, update())
        assertEquals(1, row().size)
    }

    @Test
    fun `a server that keeps failing is asked for 3 series, once each`() = runBlocking {
        provider.series = (1L..5L).map { Triple(it, "UK - Show $it", "20") }
        update()
        (1L..5L).forEach { c.vod.setFavourite(pid, CAT_SERIES, it, true) }
        provider.seriesInfo = { "" }
        assertEquals(3, update())
        // An answer with nothing of the series is not a failure of the server.
        provider.seriesInfo = { "[]" }
        assertEquals(5, update())
    }

    @Test
    fun `an update has ended before the look, which cannot make its lists due again`() = runBlocking {
        val hold = CountDownLatch(1)
        provider.onSeriesInfo = { hold.await() }
        try {
            c.sync.refreshNow(pid)
            assertFalse("the lists are stored", c.playlists.get(pid)!!.isStale())
        } finally {
            hold.countDown()
        }
        c.sync.awaitNewEpisodes()
    }

    @Test
    fun `an episode uploaded again keeps its card, with its new id`() = runBlocking {
        update()
        add(Ep(4, 2, 2, start))
        episodes.removeAll { it.id == 4L }
        add(Ep(40, 2, 2, start + 5))
        assertEquals(1, row().size)
        watch(Ep(40, 2, 2, null), at = 1)
        assertEquals(emptyList<Any>(), row())
    }

    @Test
    fun `a finished series comes back to Continue watching, by the time its episode was added`() = runBlocking {
        update()
        watch(episodes[2], at = 5)
        assertEquals(emptyList<Long>(), carryOn())
        add(Ep(4, 2, 2, start), Ep(5, 2, 3, start + 1))
        assertEquals("the next one, not the newest", listOf(4L), carryOn())
        assertEquals(start * 1_000, c.vod.observeCarryOn(pid).first().single().updatedAt)
        // Taken off by the user: it stays off.
        c.vod.forgetProgress(c.vod.observeCarryOn(pid).first().single())
        add(Ep(6, 2, 4, start + 2))
        assertEquals(emptyList<Long>(), carryOn())
    }

    @Test
    fun `a series part watched, not in the watch list, or with the setting off, does not come back`() = runBlocking {
        update()
        watch(episodes[2], at = 5, position = 500)
        add(Ep(4, 2, 2, start))
        assertEquals("still on its own episode", listOf(3L), carryOn())
        watch(episodes[2], at = 6)
        c.settings.update { it.copy(newEpisodesCarryOn = false) }
        update()
        assertEquals(emptyList<Long>(), carryOn())
        c.settings.update { it.copy(newEpisodesCarryOn = true) }
        c.vod.setFavourite(pid, CAT_SERIES, 77, false)
        update()
        assertEquals(emptyList<Long>(), carryOn())
    }

    @Test
    fun `a deleted playlist takes its new episodes with it`() = runBlocking {
        update()
        add(Ep(4, 2, 2, start))
        c.playlists.remove(pid)
        assertEquals(emptyList<Any>(), c.db.newEpisodes().of(pid, 77))
    }

    @Test
    fun `an M3U playlist's series give their new episodes by their numbers`() = runBlocking {
        fun list(vararg codes: String) = codes.joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1,Show $it\nhttp://s/$it.mkv" }
        provider.seriesM3u = list("S01E01", "S01E02")
        val m3u = c.playlists.addM3u("M3U", "${provider.url}free.m3u", null, "${provider.url}series.m3u")
        c.settings.update { it.copy(activePlaylistId = m3u) }
        c.sync.refreshVod(m3u).join()
        c.sync.awaitNewEpisodes()
        val id = c.db.vod().searchSeries(m3u, "%", 10).single().id
        c.vod.setFavourite(m3u, CAT_SERIES, id, true)
        c.sync.refreshVod(m3u).join()
        c.sync.awaitNewEpisodes()
        assertTrue(c.db.newEpisodes().of(m3u, id).isEmpty())
        provider.seriesM3u = list("S01E01", "S01E02", "S01E03")
        c.sync.refreshVod(m3u).join()
        c.sync.awaitNewEpisodes()
        val found = c.db.newEpisodes().of(m3u, id).single()
        assertEquals(1 to 3, found.season to found.number)
        assertFalse(found.addedAt < start * 1_000)
    }

    private companion object {
        /** Long before the test: 2023. */
        const val OLD = 1_690_000_000L
        const val DAY = 86_400_000L
    }
}
