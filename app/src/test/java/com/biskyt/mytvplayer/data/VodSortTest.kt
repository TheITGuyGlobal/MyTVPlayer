package com.biskyt.mytvplayer.data

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.CategoryEntity
import com.biskyt.mytvplayer.data.db.MovieEntity
import com.biskyt.mytvplayer.data.db.SeriesEntity
import com.biskyt.mytvplayer.data.db.sortedCards
import com.biskyt.mytvplayer.testutil.PlainApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The films and series grids in each order: the provider's, by title, and by rating. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class VodSortTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries().build()

    @After
    fun tearDown() = db.close()

    private suspend fun titles(type: String, filter: VodFilter, sort: VodSort, query: String = ""): List<String> {
        val cat = (filter as? VodFilter.Category)?.id
        val cards = sortedCards(type == CAT_MOVIE, 1, cat, likeArg(query), sort)
        val paging = if (type == CAT_MOVIE) db.vod().pageMovieCards(cards) else db.vod().pageSeriesCards(cards)
        val page = paging.load(PagingSource.LoadParams.Refresh(null, 50, false)) as PagingSource.LoadResult.Page
        return page.data.map { it.title }
    }

    @Test
    fun `films are in the order chosen, all of them or one category's`() = runBlocking {
        db.categories().upsert(listOf("1", "2").map { CategoryEntity(1, it, "Cat $it", null, true, 0, type = CAT_MOVIE) })
        fun film(id: Long, title: String, rating: Double?, cat: String = "1") =
            MovieEntity(1, id, title, null, cat, null, rating, 0, "mkv", position = id.toInt())
        db.vod().insertMovies(
            listOf(
                film(1, "Heat", 8.3),
                film(2, "Alien", 8.5, "2"),
                film(3, "Zodiac", 7.7),
                film(4, "Casino", 8.3),
                film(5, "Dune", 0.0),
                film(6, "Brazil", null)
            )
        )
        val all = VodFilter.All
        assertEquals(listOf("Alien", "Brazil", "Casino", "Dune", "Heat", "Zodiac"), titles(CAT_MOVIE, all, VodSort.TITLE))
        // The highest first, equal ones by title, and those with no rating last.
        assertEquals(listOf("Alien", "Casino", "Heat", "Zodiac", "Dune", "Brazil"), titles(CAT_MOVIE, all, VodSort.RATING_HIGH))
        // The lowest first, without those that have no rating.
        assertEquals(listOf("Zodiac", "Heat", "Casino", "Alien"), titles(CAT_MOVIE, all, VodSort.RATING_LOW))
        val one = VodFilter.Category("1")
        assertEquals(listOf("Brazil", "Casino", "Dune", "Heat", "Zodiac"), titles(CAT_MOVIE, one, VodSort.TITLE))
        assertEquals(listOf("Casino", "Heat", "Zodiac", "Dune", "Brazil"), titles(CAT_MOVIE, one, VodSort.RATING_HIGH))
        assertEquals(listOf("Zodiac", "Heat", "Casino"), titles(CAT_MOVIE, one, VodSort.RATING_LOW))
        // With the grid's filter.
        assertEquals(listOf("Casino", "Zodiac"), titles(CAT_MOVIE, all, VodSort.TITLE, "o"))
    }

    @Test
    fun `series are in the order chosen too`() = runBlocking {
        db.categories().upsert(listOf(CategoryEntity(1, "1", "Cat", null, true, 0, type = CAT_SERIES)))
        db.vod().insertSeries(
            listOf("Taboo" to 8.1, "Barry" to 8.4, "Lost" to 8.3).mapIndexed { i, (t, r) ->
                SeriesEntity(1, i + 1L, t, null, "1", null, r, 0, position = i)
            }
        )
        assertEquals(listOf("Barry", "Lost", "Taboo"), titles(CAT_SERIES, VodFilter.All, VodSort.TITLE))
        assertEquals(listOf("Barry", "Lost", "Taboo"), titles(CAT_SERIES, VodFilter.All, VodSort.RATING_HIGH))
        assertEquals(listOf("Taboo", "Lost", "Barry"), titles(CAT_SERIES, VodFilter.All, VodSort.RATING_LOW))
    }
}
