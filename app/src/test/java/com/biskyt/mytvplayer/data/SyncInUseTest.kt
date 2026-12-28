package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Only the playlist in use is refreshed; switching to another stops the old one's refresh, and refreshes the new one if it
 * is out of date.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class SyncInUseTest {
    private val inUse = FakeProvider()
    private val other = FakeProvider()
    private val c = ApplicationProvider.getApplicationContext<TestApp>().container
    private var inUseId = 0L
    private var otherId = 0L

    @Before
    fun setUp() = runBlocking {
        otherId = c.playlists.add("Other", other.url, "me", "secret")
        inUseId = c.playlists.add("Home", inUse.url, "me", "secret") // added last, so in use
        inUse.requests.clear()
        other.requests.clear()
    }

    @After
    fun tearDown() {
        inUse.close()
        other.close()
    }

    private fun FakeProvider.loadedChannels() = requests.any { it.endsWith("get_live_streams") }

    @Test
    fun `refreshing everything leaves a playlist not in use alone`() = runBlocking {
        c.sync.refreshAllNow()
        assertTrue("the playlist in use is refreshed", inUse.loadedChannels())
        assertTrue("the other isn't: ${other.requests}", other.requests.isEmpty())
    }

    @Test
    fun `a refresh asked for a playlist not in use does nothing`() = runBlocking {
        c.sync.refreshNow(otherId)
        c.sync.refreshVod(otherId).join()
        c.sync.updateOutOfDateGuides(otherId)
        assertTrue(other.requests.toString(), other.requests.isEmpty())
    }

    @Test
    fun `switching stops the old playlist's refresh and refreshes the new one`() = runBlocking {
        inUse.streamsDelayMs = 2_000
        val old = c.sync.refresh(inUseId)
        withTimeout(10_000) { while (!inUse.loadedChannels()) kotlinx.coroutines.delay(10) }
        c.settings.update { it.copy(activePlaylistId = otherId) }
        c.sync.switchTo(otherId).join()
        old.join() // stopped, not left running
        assertTrue("the new playlist is refreshed", other.loadedChannels())
        // Nothing of the old one after its channels: no movies or series.
        assertTrue(inUse.requests.toString(), inUse.requests.none { it.endsWith("get_vod_categories") || it.endsWith("get_vod_streams") })
    }

    private suspend fun use(id: Long) {
        c.settings.update { it.copy(activePlaylistId = id) }
        c.sync.switchTo(id).join()
    }

    @Test
    fun `switching back to a playlist updated a short time ago does not update it again`() = runBlocking {
        c.sync.refreshNow(inUseId)
        use(otherId)
        inUse.requests.clear()
        use(inUseId)
        assertTrue(inUse.requests.toString(), inUse.requests.none { it.endsWith("get_live_streams") || it.endsWith("get_vod_streams") })
        // Half a day later, it is due.
        c.db.playlists().setLastSync(inUseId, System.currentTimeMillis() - 13 * 3_600_000L)
        use(otherId)
        use(inUseId)
        assertTrue(inUse.loadedChannels())
    }

    @Test
    fun `an update asked for while a playlist is not in use, or cut short by a switch, runs at the next switch to it`() = runBlocking {
        c.sync.refreshNow(inUseId)
        use(otherId)
        c.sync.refreshVod(inUseId).join() // as after its categories, or its login, changed on another TV
        inUse.requests.clear()
        use(inUseId)
        assertTrue(inUse.loadedChannels())

        inUse.requests.clear()
        inUse.streamsDelayMs = 2_000
        val stopped = c.sync.refresh(inUseId)
        withTimeout(10_000) { while (!inUse.loadedChannels()) kotlinx.coroutines.delay(10) }
        use(otherId)
        stopped.join()
        inUse.streamsDelayMs = 0
        inUse.requests.clear()
        use(inUseId)
        assertTrue(inUse.loadedChannels())
    }

    @Test
    fun `a quick switch away and back finishes the update that it stopped`() = runBlocking {
        c.sync.refreshNow(inUseId)
        inUse.requests.clear()
        inUse.streamsDelayMs = 2_000
        c.sync.refresh(inUseId)
        withTimeout(10_000) { while (!inUse.loadedChannels()) kotlinx.coroutines.delay(10) }
        // Both before the stopped update has ended.
        c.settings.update { it.copy(activePlaylistId = otherId) }
        val away = c.sync.switchTo(otherId)
        c.settings.update { it.copy(activePlaylistId = inUseId) }
        val back = c.sync.switchTo(inUseId)
        away.join()
        back.join()
        assertTrue(inUse.requests.toString(), inUse.requests.count { it.endsWith("get_live_streams") } > 1)
    }

    @Test
    fun `an update that failed is tried again at the next switch`() = runBlocking {
        c.sync.refreshNow(inUseId)
        inUse.onMovies = { throw java.io.IOException("no movies") }
        c.db.listSums().forgetPlaylist(inUseId)
        val failed = c.sync.refreshNow(inUseId)
        assertTrue(failed.toString(), failed.isFailure)
        inUse.onMovies = {}
        use(otherId)
        inUse.requests.clear()
        use(inUseId)
        assertTrue(inUse.loadedChannels())
    }
}
