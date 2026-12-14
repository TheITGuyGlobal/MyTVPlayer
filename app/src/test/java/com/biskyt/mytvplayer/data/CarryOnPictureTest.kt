package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.VOD_EPISODE
import com.biskyt.mytvplayer.data.db.VOD_MOVIE
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.PlainApp
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "Continue watching" shows the picture that the film's or series' page shows (the owner, 2026-12-14): a provider can
 * give its pictures a new key at each download, and the address saved with the progress then names no picture that the
 * cache has. With the provider unreachable, the card had no picture although the series' page had one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class CarryOnPictureTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val provider = FakeProvider()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var vod: VodRepository
    private var pid = 0L

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val http = OkHttpClient()
        val categoryStore = CategoryStore(db) { Locale.UK }
        val epg = EpgRepository(db, http, context.cacheDir.resolve("test-epg"), scope)
        val playlists =
            PlaylistRepository(db, http, SettingsRepository(context), epg, context.cacheDir.resolve("test-playlists"), categoryStore)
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
    fun `a card shows its title's picture as the lists have it now, and the saved one for a title not in them`() = runBlocking {
        val old = "http://img/s77.jpg?k=old"
        vod.saveProgress(
            WatchProgressEntity(
                pid, VOD_EPISODE, 9002, 60_000, 3_500_000, 3_000, "Line of Duty", old, seriesId = 77, season = 1, episode = 2
            )
        )
        vod.saveProgress(WatchProgressEntity(pid, VOD_MOVIE, 501, 60_000, 6_000_000, 2_000, "Dune", "http://img/501.jpg?k=old"))
        vod.saveProgress(WatchProgressEntity(pid, VOD_MOVIE, 999, 60_000, 6_000_000, 1_000, "Gone", "http://img/999.jpg?k=old"))
        // Another picture than the listed one: the provider can give an old id to another title. The saved one stays.
        vod.saveProgress(WatchProgressEntity(pid, VOD_MOVIE, 502, 60_000, 6_000_000, 500, "Old Title", "http://img/old-title.jpg"))

        val pictures = vod.observeCarryOn(pid).first().associate { it.itemId to it.imageUrl }

        assertEquals(
            mapOf(
                9002L to provider.seriesCover(77),
                501L to provider.moviePoster(501),
                999L to "http://img/999.jpg?k=old",
                502L to "http://img/old-title.jpg"
            ),
            pictures
        )
    }
}
