package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A catch-up address uses the provider's own clock (the owner's provider in Amsterdam, 2026-12-27). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class CatchupClockTest {
    private val provider = FakeProvider()
    private val c = ApplicationProvider.getApplicationContext<TestApp>().container

    @After
    fun tearDown() = provider.close()

    /** The start in channel 101's catch-up address for 2026-12-27 14:00 UTC. */
    private fun startAsked() = runBlocking {
        val p = c.playlists.get(c.addHomeTv(provider))!!
        val ch = c.channels.get(p.id, 101)!!
        c.catchup.url(p, ch, c.catchup.listing(p, ch), 1_798_380_000_000L).split('/').let { it[it.size - 2] }
    }

    @Test
    fun `a channel with no listing uses the clock that the account gives`() {
        provider.catchupListed = false
        // The two times are a second apart, as they can be.
        provider.serverInfo = ""","server_info":{"timestamp_now":1798389151,"time_now":"2026-12-27 17:32:30"}"""
        assertEquals("2026-12-27:15-00", startAsked())
    }

    @Test
    fun `a restored backup forgets the correction found for another provider with the same playlist id`() = runBlocking {
        val id = c.addHomeTv(provider)
        c.settings.rememberCatchupShift(id, 3_600_000)
        c.backup.apply(c.backup.read(c.backup.export().inputStream()))
        assertEquals(0L, c.settings.catchupShift(id))
    }

    @Test
    fun `a listing's own clock comes first, and the account is not asked`() {
        provider.serverInfo = ""","server_info":{"timestamp_now":1798389151,"time_now":"2026-12-27 17:32:30"}"""
        assertEquals("2026-12-27:14-00", startAsked())
        // The last request is the listing's.
        assertTrue(provider.requests.last(), "get_simple_data_table" in provider.requests.last())
    }
}
