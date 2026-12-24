package com.biskyt.mytvplayer.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.epg.SectionTitles
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.CategoryEntity
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.MovieEntity
import com.biskyt.mytvplayer.data.db.SeriesEntity
import com.biskyt.mytvplayer.testutil.PlainApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Search shows the closest matches first, 30 of a kind, and more of a kind when asked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class SearchOrderTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries().build()
    private val search = SearchRepository(db)

    @After
    fun tearDown() = db.close()

    private fun series(id: Long, title: String) = SeriesEntity(1, id, title, null, "1", null, null, 0, position = id.toInt())

    @Test
    fun `the whole title comes first, then titles that start with the text, then words, then the rest`() = runBlocking {
        db.categories().upsert(listOf(CategoryEntity(1, "1", "Drama", null, true, 0, type = CAT_SERIES)))
        // In the provider's order, the closest is last.
        db.vod().insertSeries(
            listOf(
                series(1, "Uncisive"),
                series(2, "Agents of NCIS"),
                series(3, "NCIS: Sydney"),
                series(4, "NCIS New Orleans"),
                series(5, "ncis"),
                series(6, "NCIS"),
            )
        )
        db.vod().insertMovies(
            listOf("The Batman", "Batman", "Batman Begins").mapIndexed { i, t ->
                MovieEntity(1, i + 1L, t, null, "1", null, null, 0, "mkv", position = i)
            }
        )
        val found = search.search(1, "ncis")!!
        assertEquals(
            // Equal matches are in the order of their titles.
            listOf("NCIS", "ncis", "NCIS New Orleans", "NCIS: Sydney", "Agents of NCIS", "Uncisive"),
            found.series.map {
                it.title
            }
        )
        assertEquals(listOf("Batman", "Batman Begins", "The Batman"), search.search(1, "batman")!!.movies.map { it.title })
    }

    @Test
    fun `channels are ranked by the name shown, with the channel of a typed number first`() = runBlocking {
        fun channel(id: Long, number: Int, name: String, short: String? = null) =
            ChannelEntity(1, id, number, name, "1", null, null, 0, shortName = short)
        db.channels().upsert(
            listOf(
                channel(1, 1, "UK: Sky Sports News", "Sky Sports News"),
                channel(2, 2, "UK: BBC News", "BBC News"),
                channel(3, 3, "UK: News", "News"),
                channel(4, 4, "News 24"),
                channel(5, 240, "Film 4"),
                channel(6, 24, "Cartoons"),
            )
        )
        // Equal matches stay in the channel list's order.
        assertEquals(listOf("News", "News 24", "Sky Sports News", "BBC News"), search.search(1, "news")!!.channels.map { it.shownName })
        // Words in the order typed, with a word between them (the owner's example).
        db.channels().upsert(listOf(channel(7, 7, "UK: Sky Sports Tennis", "Sky Sports Tennis"), channel(8, 8, "Tennis Sky")))
        assertEquals(listOf("Sky Sports Tennis"), search.search(1, "sky tennis")!!.channels.map { it.shownName })
        // The channel numbered 24, then the name with 24 in it, then the number that starts with 24.
        assertEquals(listOf("Cartoons", "News 24", "Film 4"), search.search(1, "24")!!.channels.map { it.shownName })
    }

    @Test
    fun `a section title among the channels is not a search result`() = runBlocking {
        fun channel(id: Long, name: String) = ChannelEntity(1, id, id.toInt(), name, "1", null, null, 0)
        // The owner's providers, 2026-12-23: a title has "#" signs around it, and sometimes a space after them.
        db.channels().upsert(
            listOf(channel(1, "##### NEWS #####"), channel(2, "### US - NEWS ### "), channel(3, "News #1"), channel(4, "## News"))
        )
        assertEquals(listOf("News #1", "## News"), search.search(1, "news")!!.channels.map { it.name })
        // Nor for a typed channel number: 1 and 2 are titles.
        db.channels().upsert(listOf(ChannelEntity(1, 10, 10, "Ten", "1", null, null, 0)))
        assertEquals(listOf("Ten"), search.search(1, "1")!!.channels.map { it.name })
        assertEquals(emptyList<String>(), search.search(1, "2")!!.channels.map { it.name })
    }

    @Test
    fun `a section title with symbols around it is not a search result`() = runBlocking {
        fun channel(id: Long, name: String) = ChannelEntity(1, id, id.toInt(), name, "1", null, null, 0)
        // The owner's provider, 2026-12-24. The search and the lists use the same rule (core's SectionTitles).
        val names = listOf(
            "✦●✦ SPORT NEWS ✦●✦",
            "✦●✦NEWS✦●✦.",
            " ✦●✦ NEWS ●✦ ",
            "★★ NEWS ★★",
            "US| NEWS HD ◉",
            "★ NEWS ★",
            "★★ NEWS",
            "NEWS ★★"
        )
        db.channels().upsert(names.mapIndexed { i, name -> channel(i + 1L, name) })
        val found = search.search(1, "news")!!.channels.map { it.name }
        assertEquals(names.filter { SectionTitles.of(it) == null }.toSet(), found.toSet())
        assertEquals(setOf("US| NEWS HD ◉", "★ NEWS ★", "★★ NEWS", "NEWS ★★"), found.toSet())
        // Names too short to be titles, and an empty one, are found by their numbers as before.
        val short = listOf("★★", "✦●✦", "★", "", "ⓈⓀⓎ ⓃⒺⓌⓈ")
        db.channels().upsert(short.mapIndexed { i, name -> channel(i + 21L, name) })
        assertEquals(short, (21..25).map { search.search(1, it.toString())!!.channels.single().name })
        short.forEach { assertEquals(it, null, SectionTitles.of(it)) }
    }

    @Test
    fun `each word must be in the name, in the order typed, with anything between them`() = runBlocking {
        db.vod().insertSeries(
            listOf(
                series(1, "Romesh and Rob"),
                series(2, "Rob and Romesh Vs"),
                series(3, "Rob & Romesh"),
                series(4, "Robbie Romeshing"),
                series(5, "Rob")
            )
        )
        // "Rob & Romesh" is the whole text with something between the words; "Robbie Romeshing" only has them inside.
        assertEquals(
            listOf("Rob & Romesh", "Rob and Romesh Vs", "Robbie Romeshing"),
            search.search(1, "rob  romesh")!!.series.map {
                it.title
            }
        )
        // A "%" or "_" typed is itself, not "anything".
        assertEquals(emptyList<String>(), search.search(1, "r%b")!!.series.map { it.title })
        // The least length counts the longest word typed, not the words together: two single letters are too short.
        assertNull(search.search(1, "r r"))
        assertTrue("Robbie Romeshing" in search.search(1, "ro ro")!!.series.map { it.title })
    }

    @Test
    fun `a kind with more than 30 results says so, and More results reads 30 more of that kind only`() = runBlocking {
        db.vod().insertSeries((1L..70L).map { series(it, "Show ${it + 100}") } + series(71, "Other"))
        db.vod().insertMovies((1L..40L).map { MovieEntity(1, it, "Show film $it", null, "1", null, null, 0, "mkv", position = it.toInt()) })
        val first = search.search(1, "show")!!
        assertEquals(listOf(30, 30), listOf(first.series.size, first.movies.size))
        assertEquals(setOf(SearchKind.SERIES, SearchKind.MOVIES), first.more)

        var limits = SearchLimits().more(SearchKind.SERIES)
        val second = search.more(first, SearchKind.SERIES, SearchRepository.Asked(1, "show", ChannelKinds.ALL, limits))
        assertEquals((101..160).map { "Show $it" }, second.series.map { it.title })
        // The films are as they were, with their "more".
        assertEquals(first.movies, second.movies)
        assertEquals(setOf(SearchKind.SERIES, SearchKind.MOVIES), second.more)

        limits = limits.more(SearchKind.SERIES)
        val third = search.more(second, SearchKind.SERIES, SearchRepository.Asked(1, "show", ChannelKinds.ALL, limits))
        assertEquals(70, third.series.size)
        assertEquals(setOf(SearchKind.MOVIES), third.more)
        // A whole search with those limits gives the same.
        assertEquals(third, search.search(1, "show", limits = limits))
    }
}
