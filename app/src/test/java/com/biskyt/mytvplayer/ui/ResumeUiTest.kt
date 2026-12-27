package com.biskyt.mytvplayer.ui

import android.os.SystemClock
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.player.RemoteKey
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.common.ItemAction
import com.biskyt.mytvplayer.ui.common.formatDayTime
import com.biskyt.mytvplayer.ui.player.CatchupPlayerViewModel
import com.biskyt.mytvplayer.ui.player.PlayerViewModel
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * "Resume from last played" (the owner, 2026-12-24): a channel with catch-up keeps where its picture was when playback
 * stops, live or catch-up, and its options, its Catch-up page and the player's More menu play its catch-up from there.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class ResumeUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    // A stream that loads without end (no error panel over the player to take the keys).
    private val provider = FakeProvider().apply { streamsTrickle = true }
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val channels get() = app.container.channels
    private var playlistId = 0L
    private lateinit var navigator: Navigator

    @Before
    fun setUp() = runBlocking {
        playlistId = app.container.addHomeTv(provider, guide = true)
    }

    @After
    fun tearDown() = provider.close()

    /** Where channel 101 (3 days of catch-up) was left. */
    private fun point(streamId: Long = 101) = runBlocking { channels.observeResumePoint(playlistId, streamId).first() }

    private fun leave(at: Long) = runBlocking { channels.leftAt(playlistId, 101, at) }

    private fun show(screen: Screen) {
        navigator = navigators.new(screen)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
    }

    private fun play(streamId: Long = 101): PlayerViewModel {
        show(Screen.Player(playlistId, streamId, ChannelFilter.All))
        compose.waitForText("Channel guide")
        return ViewModelProvider(navigator.current)[PlayerViewModel::class.java]
    }

    /**
     * Waits until the channel counts as watched, not passed over. The player notes that, then saves the channel as the
     * last one played: the wait is for the save. The player writes the "Recently watched" entry before it notes that,
     * so a wait for the entry can end too soon. The player then keeps no moment.
     */
    private fun waitUntilWatched(streamId: Long = 101) {
        compose.waitAdvancingClock(stepMs = 500) { runBlocking { app.container.settings.current().lastChannelId } == streamId }
    }

    /** The stream in these tests never plays: this says that it showed a picture. */
    private fun played(vm: PlayerViewModel) = compose.runOnUiThread { vm.hasPlayed = true }

    private fun click(text: String) = compose.onAllNodes(hasText(text)).onLast().performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun `stopping a live channel keeps the moment of its picture, also behind live after a pause`() {
        val vm = play()
        waitUntilWatched()
        played(vm)
        // The picture is 10 minutes behind live, as after a pause.
        compose.runOnUiThread { vm.engine!!.liveLag.ready(SystemClock.elapsedRealtime() - 10 * 60_000L, 0) }
        val stopped = System.currentTimeMillis()
        compose.runOnUiThread { vm.stop() }
        compose.waitAdvancingClock { point() != null }
        assertEquals((stopped - 10 * 60_000L).toDouble(), point()!!.toDouble(), 5_000.0)
    }

    @Test
    fun `a channel only passed over keeps nothing`() {
        val vm = play()
        compose.runOnUiThread { vm.stop() }
        compose.waitForIdle()
        assertNull(point())
    }

    @Test
    fun `a channel that loaded and showed no picture keeps nothing`() {
        leave(1_000)
        val vm = play()
        waitUntilWatched()
        compose.runOnUiThread { vm.stop() }
        compose.waitForIdle()
        assertEquals(1_000L, point())
    }

    @Test
    fun `a channel with no catch-up keeps nothing`() {
        val vm = play(102)
        waitUntilWatched(102)
        played(vm)
        compose.runOnUiThread { vm.stop() }
        compose.waitForIdle()
        assertNull(point(102))
    }

    @Test
    fun `going to another channel keeps the moment of the channel left`() {
        val vm = play()
        waitUntilWatched()
        played(vm)
        val left = System.currentTimeMillis()
        compose.runOnUiThread { vm.onKey(RemoteKey.CHANNEL_UP) }
        compose.waitAdvancingClock { point() != null }
        assertEquals(left.toDouble(), point()!!.toDouble(), 5_000.0)
    }

    @Test
    fun `stopping catch-up keeps the moment that it had got to`() {
        // The stream is asked for its second as it opens (see CatchupPlayerViewModel.play): its position is then known.
        app.container.catchup.noteSkipsInStream(playlistId, true)
        val start = (System.currentTimeMillis() - 3_600_000) / 60_000 * 60_000 + 30_000
        show(Screen.CatchupPlayer(playlistId, 101, start))
        compose.waitForText("Channel guide")
        val vm = ViewModelProvider(navigator.current)[CatchupPlayerViewModel::class.java]
        compose.waitAdvancingClock { vm.engine?.player?.currentPosition == 30_000L }
        compose.runOnUiThread { vm.stop() }
        compose.waitAdvancingClock { point() != null }
        assertEquals(start, point())
    }

    private fun openOptions() {
        show(Screen.Live(ChannelFilter.All))
        compose.waitForText("CHANNEL ONE HD", stepMs = 50)
        // Held OK, to the screen's own window: the options open in a window of their own (see AppUiTest).
        compose.onAllNodes(isRoot())[0].performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(1_500)
            keyUp(Key.DirectionCenter)
        }
        compose.waitForText("Channel info", stepMs = 50)
    }

    @Test
    fun `a channel's options resume it from where it was left, with the day and time`() {
        val left = System.currentTimeMillis() - 3_600_000
        leave(left)
        openOptions()
        compose.waitForText("Resume from last played", stepMs = 50)
        compose.waitForText(formatDayTime(left), stepMs = 50)
        click("Resume from last played")
        compose.waitAdvancingClock { navigator.current.screen is Screen.CatchupPlayer }
        assertEquals(Screen.CatchupPlayer(playlistId, 101, left), navigator.current.screen)
    }

    @Test
    fun `a channel that was not watched has no resume option`() {
        openOptions()
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText("Resume from last played")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `a moment that the channel's catch-up no longer has says so, and nothing opens`() {
        // The channel has 3 days of catch-up.
        val left = System.currentTimeMillis() - 5 * 24 * 3_600_000L
        leave(left)
        openOptions()
        compose.waitForText("Resume from last played", stepMs = 50)
        click("Resume from last played")
        compose.waitForIdle()
        assertEquals("Catch-up from ${formatDayTime(left)} is no longer available for this channel.", ShadowToast.getTextOfLatestToast())
        assertTrue(navigator.current.screen is Screen.Live)
    }

    @Test
    fun `the live player's More menu resumes from the last time, and that moment stays as the player goes`() {
        val left = System.currentTimeMillis() - 3_600_000
        leave(left)
        val vm = play()
        waitUntilWatched()
        played(vm)
        // It still has the last time's moment, though the channel plays again.
        assertEquals(left, point())
        compose.waitAdvancingClock { vm.menuActions().any { it.label == "Resume from last played" } }
        val resume = vm.menuActions().first { it.label == "Resume from last played" } as ItemAction.Run
        assertEquals(formatDayTime(left), resume.help)
        compose.runOnUiThread { resume.run() }
        compose.waitAdvancingClock { navigator.current.screen is Screen.CatchupPlayer }
        assertEquals(left, (navigator.current.screen as Screen.CatchupPlayer).startMs)
        // Not the live picture that was left: a catch-up stream that then fails must not lose the moment.
        compose.waitForIdle()
        assertEquals(left, point())
    }

    @Test
    fun `Start over keeps the moment of the live picture`() {
        val vm = play()
        waitUntilWatched()
        played(vm)
        val pressed = System.currentTimeMillis()
        compose.runOnUiThread { vm.startOver() }
        compose.waitAdvancingClock { navigator.current.screen is Screen.CatchupPlayer }
        assertNull((navigator.current.screen as Screen.CatchupPlayer).startMs)
        compose.waitAdvancingClock { point() != null }
        assertEquals(pressed.toDouble(), point()!!.toDouble(), 5_000.0)
    }

    @Test
    fun `the catch-up player's More menu goes to the last time's moment and closes`() {
        // A whole minute: a stream starts at the start of its minute, and this one never plays on from there.
        val left = (System.currentTimeMillis() - 2 * 3_600_000) / 60_000 * 60_000
        leave(left)
        // The option is not there before the channel's catch-up is read: until then, the player can open no moment.
        val listing = provider.hold()
        provider.onCatchup = listing::untilReleased
        show(Screen.CatchupPlayer(playlistId, 101, System.currentTimeMillis() - 3_600_000))
        compose.waitForText("Channel guide")
        val vm = ViewModelProvider(navigator.current)[CatchupPlayerViewModel::class.java]
        compose.waitAdvancingClock { provider.requests.any { it.endsWith("get_simple_data_table") } }
        assertTrue("offered before the catch-up is read", vm.menuActions().none { it.label == "Resume from last played" })
        listing.release()
        compose.waitAdvancingClock { vm.menuActions().any { it.label == "Resume from last played" } }
        compose.runOnUiThread {
            vm.openMore()
            (vm.menuActions().first { it.label == "Resume from last played" } as ItemAction.Run).run()
        }
        compose.waitForIdle()
        assertNull(vm.sheet)
        assertEquals(left, vm.at)
        assertEquals(left, vm.position())
        assertTrue(navigator.current.screen is Screen.CatchupPlayer)
    }

    @Test
    fun `the channel's Catch-up page has a button that resumes it`() {
        val left = System.currentTimeMillis() - 3_600_000
        leave(left)
        show(Screen.Catchup(playlistId, 101))
        val label = "Resume: ${formatDayTime(left)}"
        compose.waitForText(label, stepMs = 50)
        click(label)
        compose.waitAdvancingClock { navigator.current.screen is Screen.CatchupPlayer }
        assertEquals(left, (navigator.current.screen as Screen.CatchupPlayer).startMs)
    }
}
