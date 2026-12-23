package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A guide whose programmes end soon (the owner's provider, 2026-12-23: a new file each day, which ends a day later): an
 * update asks its server for a newer file, and does not wait for the daily read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class GuideEndsSoonTest {
    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val c get() = app.container

    @After
    fun tearDown() = provider.close()

    private fun guideRequests() = provider.requests.count { it.startsWith("/xmltv.php") }

    @Test
    fun `as the app opens, it asks again for a guide that ends within the hour, and not for one with a day left`() = runBlocking<Unit> {
        val pid = c.addHomeTv(provider, guide = true)
        val guide = c.db.epg().providerSource(pid)!!.id
        val now = System.currentTimeMillis()

        /** As if the guide was read 3 hours ago, with programmes until [until]. */
        suspend fun readWith(until: Long) {
            c.db.epg().setLastImport(guide, now - 3 * HOUR)
            c.db.epg().setProgrammesUntil(guide, until)
        }
        val before = guideRequests()
        readWith(until = now + 24 * HOUR)
        c.sync.updateGuidesThatEndSoon(pid).join()
        assertEquals("a day left: not asked for", before, guideRequests())

        readWith(until = now + HOUR / 2)
        c.sync.updateGuidesThatEndSoon(pid).join()
        assertEquals("half an hour left: asked for once", before + 1, guideRequests())
        // The server said "not changed": nothing was read again, so the last read stays.
        assertEquals(now - 3 * HOUR, c.db.epg().source(guide)!!.lastImportAt)
        // Not again so soon.
        c.sync.updateGuidesThatEndSoon(pid).join()
        assertEquals(before + 1, guideRequests())
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
