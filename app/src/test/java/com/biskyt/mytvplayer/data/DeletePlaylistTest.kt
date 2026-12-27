package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A deleted playlist goes at once, and its large tables go afterwards in pieces (the owner, 2026-12-24: the playlist's
 * page said "Please wait" for a long time). See PlaylistRepository.remove and clearRemains.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class DeletePlaylistTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val provider = FakeProvider()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var epg: EpgRepository
    private lateinit var playlists: PlaylistRepository
    private lateinit var channels: ChannelRepository
    private lateinit var vod: VodRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val http = OkHttpClient()
        settings = SettingsRepository(context)
        epg = EpgRepository(db, http, context.cacheDir.resolve("test-epg"), scope)
        val categoryStore = CategoryStore(db) { Locale.UK }
        playlists = PlaylistRepository(db, http, settings, epg, context.cacheDir.resolve("test-playlists"), categoryStore)
        channels = ChannelRepository(db)
        vod = VodRepository(db, playlists, categoryStore)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        provider.close()
    }

    private suspend fun addPlaylist(): Long = playlists.add("Home", provider.url, "me", "secret")

    @Test
    fun `a deleted playlist goes at once, and its lists and guide go afterwards in pieces`() = runBlocking {
        val id = addPlaylist()
        val other = playlists.add("Other", provider.url, "me", "secret")
        for (pid in listOf(id, other)) playlists.syncChannels(pid)
        epg.importAll(listOf(id, other))
        vod.sync(playlists.get(id)!!)
        vod.sync(playlists.get(other)!!)
        channels.setFavourite(id, 101, true)
        channels.leftAt(id, 101, 1_000)
        settings.update { it.copy(activePlaylistId = id) }
        val guide = db.epg().providerSource(id)!!.id
        val kept = db.epg().providerSource(other)!!.id
        val rows = suspend { rowsOf(id) }
        assertTrue(rows().all { it.value > 0 })
        // The keys of its three lists, which a refresh saves.
        val keys = suspend { listOf(CAT_LIVE, CAT_MOVIE, CAT_SERIES).mapNotNull { db.listSums().key(id, it) } }
        assertEquals(3, keys().size)

        playlists.remove(id)
        // The playlist, and what the user made in it, are gone. The other playlist is the one in use.
        assertEquals(listOf(other), playlists.allIds())
        assertEquals(other, settings.current().activePlaylistId)
        assertTrue(channels.observeFavouriteIds(id).first().isEmpty())
        assertNull(channels.observeResumePoint(id, 101).first())
        assertEquals("its list keys go with it", emptyList<Long>(), keys())
        // Its lists and its guide are still there, for the background.
        assertTrue(rows().all { it.value > 0 })
        assertEquals(listOf(id), db.playlists().deletedWithRows())
        assertEquals(listOf(guide), db.epg().sourcesOfDeleted())
        // A backup made now, and the list of guides, leave out what it left.
        assertTrue(db.backup().categories().none { it.playlistId == id })
        assertTrue(db.backup().epgSources().none { it.id == guide })
        assertEquals(listOf(kept), db.epg().observeSources().first().map { it.id })

        // A piece deletes that many rows, and no more.
        val channelsBefore = rows().getValue("channel")
        assertEquals(1, db.playlists().deleteSomeChannels(id, 1))
        assertEquals(channelsBefore - 1, rows().getValue("channel"))

        playlists.clearRemains()
        assertTrue(rows().all { it.value == 0 })
        assertTrue(db.playlists().deletedWithRows().isEmpty())
        assertEquals(listOf(kept), db.epg().allSourceIds())
        // The other playlist has all its rows and its guide's programmes.
        assertTrue(rowsOf(other).all { it.value > 0 })
        assertTrue(count("SELECT count(*) FROM programme WHERE sourceId = $kept") > 0)
        assertEquals(0, count("SELECT count(*) FROM programme WHERE sourceId = $guide"))
    }

    @Test
    fun `a piece deletes nothing of a playlist that is there`() = runBlocking {
        // As after a backup restored while the rest of a deleted playlist went: the same id, with new rows.
        val id = addPlaylist()
        playlists.syncChannels(id)
        epg.importAll(listOf(id))
        val guide = db.epg().providerSource(id)!!.id
        val before = rowsOf(id)
        assertEquals(0, db.playlists().deleteSomeChannels(id, 100))
        assertEquals(0, db.playlists().deleteSomeCategories(id, 100))
        assertEquals(0, db.playlists().deleteSomeMappings(id, 100))
        assertEquals(0, db.epg().clearSomeProgrammes(guide, 100))
        playlists.clearRemains()
        assertEquals(before, rowsOf(id))
        assertTrue(count("SELECT count(*) FROM programme WHERE sourceId = $guide") > 0)
    }

    private fun count(sql: String): Int = db.openHelper.readableDatabase.query(sql).use { c ->
        c.moveToFirst()
        c.getInt(0)
    }

    /** How many rows a playlist has in each of its large tables. */
    private fun rowsOf(id: Long) = listOf("channel", "category", "channel_epg_mapping", "movie", "series")
        .associateWith { count("SELECT count(*) FROM $it WHERE playlistId = $id") }
}
