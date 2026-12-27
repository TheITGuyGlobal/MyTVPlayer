package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.PlainApp
import com.biskyt.mytvplayer.ui.common.ratingText
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The provider's rating on posters (the owner, 2026-12-13): read with each card, at no cost. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class PosterRatingTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val provider = FakeProvider().apply { movieRating = { id -> "6.5".takeIf { id == 701L } } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var vod: VodRepository
    private var pid = 0L

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val http = OkHttpClient()
        val settings = SettingsRepository(context)
        val epg = EpgRepository(db, http, context.cacheDir.resolve("test-epg"), scope)
        val categoryStore = CategoryStore(db) { Locale.UK }
        val playlists = PlaylistRepository(db, http, settings, epg, context.cacheDir.resolve("test-playlists"), categoryStore)
        vod = VodRepository(db, playlists, categoryStore)
        pid = playlists.add("Home", provider.url, "me", "secret")
        vod.sync(playlists.get(pid)!!)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        provider.close()
    }

    @Test
    fun `a film's card has its rating, in favourites and in search too, and the badge shows it out of 10 with one decimal`() = runBlocking {
        vod.setFavourite(pid, CAT_MOVIE, 701, true)
        assertEquals(6.5, vod.favouriteCard(pid, CAT_MOVIE, 701)?.rating)
        assertEquals(6.5, db.vod().searchMovies(pid, "Heat", 10).single { it.id == 701L }.card.rating)
        // A film with no rating has none.
        val others = db.vod().searchMovies(pid, "", 50).filter { it.id != 701L }
        assertEquals(listOf<Double?>(null), others.map { it.rating }.distinct())

        // The badge shows a rating out of 10, with one decimal.
        assertEquals("★ 6.5", ratingText(6.5))
        assertEquals("★ 7.0", ratingText(7.0))
        // None for no rating, 0, or a value that is not out of 10 (seen in a provider's list: 2025).
        listOf(null, 0.0, 2025.0).forEach { assertNull("$it", ratingText(it)) }
    }
}
