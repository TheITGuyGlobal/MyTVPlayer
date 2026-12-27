package com.biskyt.mytvplayer.ui.player

import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.idleFrames
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.ui.Screen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Leaving the app (Home) while a stream is still being looked up: nothing plays in the background, and coming back plays it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class HiddenPlaybackTest {
    @get:Rule val compose = createUiComposeRule()
    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var playlistId = 0L

    @Before
    fun setUp() = runBlocking {
        provider.streamsTrickle = true // a stream that never fails (its retries would play it too)
        playlistId = app.container.addHomeTv(provider)
    }

    @After
    fun tearDown() = provider.close()

    @Test
    fun `catch-up left while its listing loads stays stopped, and on coming back starts at the programme`() {
        // The listing is asked for, and held until the app is left.
        val listing = provider.hold()
        provider.onCatchup = listing::untilReleased
        val vm = CatchupPlayerViewModel(app.container, app, Screen.CatchupPlayer(playlistId, 101))
        try {
            compose.waitAdvancingClock { provider.requests.any { it.endsWith("get_simple_data_table") } }
            vm.onAppHidden()
            listing.release()
            // The listing arrives and the programme on now is opened.
            compose.waitAdvancingClock { vm.engine?.player?.currentMediaItem != null }
            compose.idleFrames()
            assertEquals("nothing loading in the background", Player.STATE_IDLE, vm.engine!!.player.playbackState)

            vm.onAppShown()
            compose.waitAdvancingClock { vm.engine!!.player.playbackState != Player.STATE_IDLE }
            val uri = vm.engine!!.player.currentMediaItem!!.localConfiguration!!.uri.toString()
            assertTrue(uri, vm.engine!!.player.playWhenReady)
            // The address starts at the programme on now (as in FakeProvider, half an hour ago), not at 1970.
            assertTrue(uri, !uri.contains("/1970-"))
        } finally {
            vm.engine?.release()
        }
    }

    @Test
    fun `catch-up left while it plays carries on from there on coming back`() {
        val vm = CatchupPlayerViewModel(app.container, app, Screen.CatchupPlayer(playlistId, 101))
        try {
            compose.waitAdvancingClock { vm.engine?.player?.playbackState == Player.STATE_BUFFERING }
            val opened = vm.engine!!.player.currentMediaItem!!.localConfiguration!!.uri.toString()
            vm.onAppHidden()
            compose.idleFrames()
            assertEquals(Player.STATE_IDLE, vm.engine!!.player.playbackState)

            vm.onAppShown()
            compose.waitAdvancingClock { vm.engine!!.player.playbackState != Player.STATE_IDLE }
            // Reopened (timeshift streams start where they're asked to) from where it had got to: the same moment here.
            assertEquals(opened, vm.engine!!.player.currentMediaItem!!.localConfiguration!!.uri.toString())
            assertTrue(vm.engine!!.player.playWhenReady)
        } finally {
            vm.engine?.release()
        }
    }

    @Test
    fun `a stream that still loads is at the second that it will skip to, so one that fails then opens there again`() {
        // A moment inside a minute, half an hour ago (FakeProvider has catch-up then).
        val minute = 60_000L
        val startMs = System.currentTimeMillis() - 30 * minute
        val asked = startMs - startMs % minute + 42_000
        val vm = CatchupPlayerViewModel(app.container, app, Screen.CatchupPlayer(playlistId, 101, asked))
        try {
            compose.waitAdvancingClock { vm.engine?.player?.playbackState == Player.STATE_BUFFERING }
            // The stream starts at its minute, and skips to the second asked for when it is ready (it counts from the
            // minute's start: the owner, 2026-12-02). Until then, where it is counts as that second: a stream that failed
            // before it was ready opened again at the minute's start (2026-12-24: a skip of 30 s went back).
            assertEquals(0L, vm.engine?.player?.currentPosition)
            assertEquals(asked, vm.position())
        } finally {
            vm.engine?.release()
        }
    }

    @Test
    fun `when the playlist's catch-up can be skipped in, a stream is asked for its second as it opens`() {
        // 1.66.5: known from the playlist's last catch-up stream. The stream then loads once, from that second.
        app.container.catchup.noteSkipsInStream(playlistId, true)
        val minute = 60_000L
        val startMs = System.currentTimeMillis() - 30 * minute
        val asked = startMs - startMs % minute + 42_000
        val vm = CatchupPlayerViewModel(app.container, app, Screen.CatchupPlayer(playlistId, 101, asked))
        try {
            compose.waitAdvancingClock { vm.engine?.player?.playbackState == Player.STATE_BUFFERING }
            assertEquals(42_000L, vm.engine?.player?.currentPosition)
            // While it loads, it is at the second asked for: another skip counts from there.
            assertEquals(asked, vm.position())
        } finally {
            vm.engine?.release()
            app.container.catchup.noteSkipsInStream(playlistId, false)
        }
    }
}
