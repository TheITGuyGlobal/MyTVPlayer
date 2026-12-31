package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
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
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Favourites and watch progress copied from one playlist to another, and matched again in the same playlist after its
 * provider changed its lists (the owner, 2026-12-13).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class PlaylistCopyTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val home = FakeProvider()

    // The same lists with other ids, as another provider (or the same one after a change of backend) gives them.
    private val other = FakeProvider().apply { shiftIds(1000) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var playlists: PlaylistRepository
    private lateinit var channels: ChannelRepository
    private lateinit var vod: VodRepository
    private lateinit var copy: PlaylistCopy
    private var a = 0L
    private var b = 0L

    private fun FakeProvider.shiftIds(by: Long) {
        streams = streams.map { it.copy(id = it.id + by) }
        movies = movies.map { (id, name, cat) -> Triple(id + by, name, cat) }
        series = series.map { (id, name, cat) -> Triple(id + by, name, cat) }
    }

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val http = OkHttpClient()
        val categoryStore = CategoryStore(db) { Locale.UK }
        val epg = EpgRepository(db, http, context.cacheDir.resolve("test-epg"), scope)
        playlists =
            PlaylistRepository(db, http, SettingsRepository(context), epg, context.cacheDir.resolve("test-playlists"), categoryStore)
        channels = ChannelRepository(db)
        vod = VodRepository(db, playlists, categoryStore)
        copy = PlaylistCopy(db, playlists, channels, vod)
        a = load("Home", home)
        b = load("Other", other)
    }

    private suspend fun load(name: String, provider: FakeProvider): Long {
        val id = playlists.add(name, provider.url, "me", "secret")
        playlists.syncChannels(id)
        vod.sync(playlists.get(id)!!)
        return id
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        home.close()
        other.close()
    }

    private fun film(pid: Long, id: Long, at: Long) = WatchProgressEntity(pid, VOD_MOVIE, id, 60_000, 6_000_000, at, "Dune", null)

    private fun episode(pid: Long, at: Long) =
        WatchProgressEntity(pid, VOD_EPISODE, 9002, 60_000, 3_500_000, at, "Line of Duty", null, seriesId = 77, season = 1, episode = 2)

    @Test
    fun `favourites and progress are copied by name, in their order, with the other playlist's ids`() = runBlocking {
        channels.setFavourite(a, 102, true)
        channels.setFavourite(a, 101, true)
        vod.setFavourite(a, CAT_MOVIE, 501, true)
        vod.setFavourite(a, CAT_SERIES, 77, true)
        vod.saveProgress(film(a, 501, 1_000))
        vod.saveProgress(episode(a, 2_000))

        val result = copy.copy(a, b)

        assertEquals(PlaylistCopy.Result(2, 1, 1, 2, emptyList()), result)
        assertEquals(listOf(1102L, 1101L), channels.favouriteOrder(b))
        assertEquals(listOf(1501L), vod.favouriteOrder(b, CAT_MOVIE))
        assertEquals(listOf(1077L), vod.favouriteOrder(b, CAT_SERIES))
        assertEquals(1_000L, vod.progress(b, VOD_MOVIE, 1501)?.updatedAt)
        // The episode by its season and number in the other playlist's episode list.
        assertEquals(1077L, vod.progress(b, VOD_EPISODE, 9002)?.seriesId)
        // Nothing in the first playlist changes, and a second copy adds nothing.
        assertEquals(listOf(102L, 101L), channels.favouriteOrder(a))
        assertEquals(PlaylistCopy.Result(0, 0, 0, 0, emptyList()), copy.copy(a, b))
    }

    @Test
    fun `copied progress has the pictures of the playlist that it goes to`() = runBlocking {
        // The owner, 2026-12-24: after a copy, Continue watching had no posters. The other playlist's address stayed.
        vod.saveProgress(film(a, 501, 1_000).copy(imageUrl = "http://a.example/dune.jpg?k=old"))
        vod.saveProgress(episode(a, 2_000).copy(imageUrl = "http://a.example/duty.jpg?k=old"))
        copy.copy(a, b)
        val poster = vod.movie(b, 1501)!!.posterUrl
        val cover = vod.series(b, 1077)!!.coverUrl
        assertTrue("the lists have pictures", poster != null && cover != null)
        assertEquals(poster, vod.progress(b, VOD_MOVIE, 1501)?.imageUrl)
        assertEquals(cover, vod.progress(b, VOD_EPISODE, 9002)?.imageUrl)
        // One copied before with the other playlist's picture: a second copy puts it right.
        vod.saveProgress(vod.progress(b, VOD_MOVIE, 1501)!!.copy(imageUrl = "http://a.example/dune.jpg?k=old"))
        copy.copy(a, b)
        assertEquals(poster, vod.progress(b, VOD_MOVIE, 1501)?.imageUrl)
        assertEquals(1_000L, vod.progress(b, VOD_MOVIE, 1501)?.updatedAt)
        // Without a picture in the lists, a copy does not put the other playlist's picture over the one that is there.
        db.vod().insertMovies(listOf(vod.movie(b, 1501)!!.copy(posterUrl = null)))
        copy.copy(a, b)
        assertEquals(poster, vod.progress(b, VOD_MOVIE, 1501)?.imageUrl)
    }

    @Test
    fun `after the provider's ids change, favourites and progress are matched again by the names they saved`() = runBlocking {
        channels.setFavourite(a, 101, true)
        vod.setFavourite(a, CAT_MOVIE, 501, true)
        vod.setFavourite(a, CAT_MOVIE, 502, true)
        vod.saveProgress(film(a, 502, 1_000).copy(title = "Paddington 2"))
        vod.saveProgress(episode(a, 2_000))
        // An episode that the new list does not have.
        vod.saveProgress(episode(a, 1_500).copy(itemId = 9099, season = 5, episode = 9))
        val added = db.vod().favourites(a, CAT_MOVIE).associate { it.itemId + 2000 to it.addedAt }
        // The provider's new lists: new ids, and an old id (501) now names another film.
        home.shiftIds(2000)
        home.movies += Triple(501L, "EN - Another Film (2020)", "10")
        playlists.syncChannels(a)
        vod.sync(playlists.get(a)!!)

        val result = copy.rematch(a)

        assertEquals(PlaylistCopy.Result(1, 2, 0, 2, emptyList()), result)
        assertEquals(listOf(2101L), channels.favouriteOrder(a))
        assertEquals(listOf(2501L, 2502L), vod.favouriteOrder(a, CAT_MOVIE))
        assertEquals("added when they were", added, db.vod().favourites(a, CAT_MOVIE).associate { it.itemId to it.addedAt })
        assertEquals(1_000L, vod.progress(a, VOD_MOVIE, 2502)?.updatedAt)
        assertNull("the old entry goes", vod.progress(a, VOD_MOVIE, 502))
        // The episode by its season and number (its id did not change, its series' did), and the one not found kept.
        assertEquals(2077L, vod.progress(a, VOD_EPISODE, 9002)?.seriesId)
        assertEquals(77L, vod.progress(a, VOD_EPISODE, 9099)?.seriesId)
        // Matched again: nothing more to do, but the episode is still not found.
        assertEquals(PlaylistCopy.Result(0, 0, 0, 0, listOf("Line of Duty")), copy.rematch(a))
    }
}
