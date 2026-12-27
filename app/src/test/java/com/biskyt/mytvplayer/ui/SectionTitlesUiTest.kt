package com.biskyt.mytvplayer.ui

import android.content.pm.PackageManager
import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.player.RemoteKey
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.ChannelKinds
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.press
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.player.ChannelGuide
import com.biskyt.mytvplayer.ui.player.PlayerViewModel
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import com.biskyt.mytvplayer.ui.theme.autoFindsTv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A provider's section title among the channels ("##### KIDS #####") is a divider in the channel lists and the TV
 * guide, not a channel (the owner, 2026-12-24): it shows its text, it does not play, and a channel change passes over it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class SectionTitlesUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var playlistId = 0L
    private lateinit var navigator: Navigator

    @Before
    fun setUp() = runBlocking {
        // After channel 2 and before channel 3, as a provider puts a title before its group.
        provider.streams =
            provider.streams.flatMap {
                if (it.id ==
                    103L
                ) {
                    listOf(FakeProvider.Stream(150, 3, TITLE, "1", null), it.copy(num = 4))
                } else {
                    listOf(it)
                }
            }
        playlistId = app.container.addHomeTv(provider)
    }

    @After
    fun tearDown() = provider.close()

    private fun show(screen: Screen) {
        navigator = navigators.new(screen)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("KITE KIDZ", stepMs = 50)
    }

    private fun assertDivider() {
        compose.waitForText("KIDS", stepMs = 50)
        assertTrue("its number signs do not show", compose.onAllNodes(hasText("#", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `in the channel list it is a divider, and OK on it plays nothing`() {
        show(Screen.Live(ChannelFilter.All))
        assertDivider()
        compose.onNode(hasText("KIDS") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock(stepMs = 50) { true }
        assertTrue(navigator.current.screen.toString(), navigator.current.screen is Screen.Live)
        // A channel's row plays, as before.
        compose.onNode(hasText("KITE KIDZ", substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock { navigator.current.screen is Screen.Player }
    }

    @Test
    fun `its options only take it out of a list`() {
        // One that was made a favourite before it was a divider can so be removed, and one in the way hidden.
        show(Screen.Live(ChannelFilter.All))
        compose.onNode(hasText("KIDS") and hasClickAction()).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForText("Hide channel", stepMs = 50)
        compose.waitForText("Add to favourites", stepMs = 50)
        assertTrue("it has no Watch", compose.onAllNodes(hasText("Watch")).fetchSemanticsNodes().isEmpty())
        assertTrue("its number signs do not show", compose.onAllNodes(hasText("#", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `in the TV guide it is a divider, also with the highlight on it`() {
        show(Screen.Live(ChannelFilter.All, guide = true))
        assertDivider()
        // Down to its row (channels 1 and 2 are before it): the line over the grid shows its text too.
        repeat(2) { compose.press(NativeKeyEvent.KEYCODE_DPAD_DOWN) }
        compose.waitAdvancingClock(stepMs = 50) { compose.onAllNodes(hasText("KIDS")).fetchSemanticsNodes().size >= 2 }
        assertDivider()
    }

    private fun player(streamId: Long): PlayerViewModel {
        val vm = PlayerViewModel(app.container, app, Screen.Player(playlistId, streamId, ChannelFilter.All))
        compose.waitAdvancingClock { vm.channel != null && vm.channelListLoaded }
        return vm
    }

    @Test
    fun `quick presses of the channel button each count, and pass over it`() {
        val vm = player(101)
        try {
            // Two presses before any channel is read: to channel 2, then past the title to channel 3.
            compose.runOnUiThread { repeat(2) { vm.onKey(RemoteKey.CHANNEL_DOWN) } }
            compose.waitAdvancingClock { vm.channel?.streamId == 103L } // a lost press would leave it on channel 2
        } finally {
            vm.engine?.release()
        }
    }

    @Test
    fun `OK in the player's channel panel straight after a move watches the channel after it`() {
        val vm = player(102)
        try {
            compose.runOnUiThread {
                vm.openGuide()
                vm.previewGuide(1) // onto the title, which the panel passes over
                vm.watchGuideChannel() // before the panel has read where it goes
            }
            compose.waitAdvancingClock { vm.channel?.streamId == 103L }
        } finally {
            vm.engine?.release()
        }
    }

    @Test
    @Config(qualifiers = "+w390dp-h844dp-xxhdpi")
    fun `on a phone it is a divider in the channel list and in the guide`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        autoFindsTv = { false } // the phone layout (TestApp sets the TV's)
        show(Screen.Live(ChannelFilter.All))
        assertDivider()
        compose.runOnUiThread { navigator.reset(Screen.Live(ChannelFilter.All, guide = true)) }
        compose.waitAdvancingClock(stepMs = 50) { navigator.current.screen.let { it is Screen.Live && it.guide } }
        assertDivider()
    }

    @Test
    fun `a channel change passes over it, in both directions`() = runBlocking {
        val guide = ChannelGuide(CoroutineScope(Dispatchers.Unconfined), app.container, playlistId, ChannelFilter.All) { ChannelKinds.ALL }
        guide.load()
        // The title is in the list, between channels 2 and 3 (the list has no names: it is read when it is reached).
        assertEquals(listOf(101L, 102L, 150L, 103L), guide.ids)
        assertEquals(103L, guide.nextChannel(102, 1))
        assertEquals(102L, guide.nextChannel(103, -1))
        assertEquals(102L, guide.nextChannel(101, 1))
        // The player's channel panel moves past it too.
        guide.show(app.container.channels.get(playlistId, 102))
        guide.step(1)
        assertEquals(103L, guide.settled())
        assertEquals(103L, guide.channel?.streamId)
        // A channel that an update removed since the list was read is passed over too, not stopped at: channel 2 is
        // in another category than channels 1 and 3.
        app.container.db.channels().deleteCategory(playlistId, "2")
        assertEquals(103L, guide.nextChannel(101, 1))
    }

    private companion object {
        const val TITLE = "##### KIDS ##### "
    }
}
