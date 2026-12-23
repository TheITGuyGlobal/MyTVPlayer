package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.epg.ChannelNames
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.EpgChannelEntity
import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.PlaylistEpgSourceEntity
import com.biskyt.mytvplayer.testutil.PlainApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Channels with no guide are tried again when a guide's channels change: only a new match is written. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class MatchRetryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var writes = 0
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries()
        .setQueryCallback({ sql, _ ->
            if (sql.contains("channel_epg_mapping") &&
                !sql.trimStart().startsWith("SELECT")
            ) {
                writes++
            }
        }, Runnable::run)
        .build()
    private val epg = EpgRepository(db, OkHttpClient(), context.cacheDir.resolve("retry-epg"), scope)

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun guideChannel(source: Long, name: String) = EpgChannelEntity(source, "$name.uk", name, ChannelNames.normalize(name))

    @Test
    fun `a retry writes nothing for the channels that still have no match`() = runBlocking {
        val pid = db.playlists().insert(PlaylistEntity(name = "Home", server = "http://x", username = "u", password = "p"))
        db.channels().upsert(
            listOf("BBC One", "Film Four", "Radio Caroline").mapIndexed { i, n ->
                ChannelEntity(pid, i + 1L, i + 1, n, "1", null, null, 0)
            }
        )
        val source = db.epg().insertSource(EpgSourceEntity(name = "Guide", url = "http://g"))
        db.epg().link(listOf(PlaylistEpgSourceEntity(pid, source)))
        db.epg().upsertChannels(listOf(guideChannel(source, "BBC One")))
        epg.autoMatch(pid, MatchScope.ALL)
        fun matched() = db.openHelper.readableDatabase.query("SELECT streamId, xmlId FROM channel_epg_mapping ORDER BY streamId").use { c ->
            buildMap { while (c.moveToNext()) put(c.getLong(0), if (c.isNull(1)) null else c.getString(1)) }
        }
        assertEquals(mapOf(1L to "BBC One.uk", 2L to null, 3L to null), matched())

        // Nothing new in the guide: the two channels are tried again, and nothing is written.
        writes = 0
        epg.releaseMatcher()
        assertEquals(2, epg.autoMatch(pid, MatchScope.RETRY).size)
        assertEquals(0, writes)

        // The guide gets Film Four: only that match is written.
        db.epg().upsertChannels(listOf(guideChannel(source, "Film Four")))
        epg.releaseMatcher()
        epg.autoMatch(pid, MatchScope.RETRY)
        assertEquals(mapOf(1L to "BBC One.uk", 2L to "Film Four.uk", 3L to null), matched())
    }
}
