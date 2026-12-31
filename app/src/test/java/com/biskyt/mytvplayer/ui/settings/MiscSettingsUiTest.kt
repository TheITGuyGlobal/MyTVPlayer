package com.biskyt.mytvplayer.ui.settings

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.net.HomeNetwork
import com.biskyt.mytvplayer.data.LayoutMode
import com.biskyt.mytvplayer.data.ProxyUse
import com.biskyt.mytvplayer.testutil.FakeNetworks
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.NavHost
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.ScreenContent
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import com.biskyt.mytvplayer.ui.theme.autoFindsTv
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Radio stations and Downloads are in Misc settings, not in Playback (the owner, 2026-11-24). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class MiscSettingsUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    @After
    fun tearDown() {
        autoFindsTv = { true } // as TestApp sets it
    }

    private fun stepLayout(to: LayoutMode, shown: String) {
        compose.onNode(hasText("Layout") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock { runBlocking { app.container.settings.current().layout } == to }
        compose.waitForText(shown)
    }

    private fun openLayout() {
        val navigator = navigators.new(Screen.MiscSettings)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Layout")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Layout"))
        compose.waitForText("Automatic")
    }

    @Test
    fun `on a touch screen, Layout steps through Automatic, TV, and Phone and tablet, and saves the choice`() {
        autoFindsTv = { false }
        openLayout()
        compose.waitForText("TV for a remote, phone and tablet for a touch screen")
        stepLayout(LayoutMode.TV, "TV")
        stepLayout(LayoutMode.TOUCH, "Phone and tablet")
        stepLayout(LayoutMode.AUTO, "Automatic")
    }

    @Test
    fun `on a TV, Layout offers no touch layout, which a remote could not use to set it back`() {
        openLayout()
        compose.waitForText("A TV has the TV layout only: a remote cannot use the touch layout")
        stepLayout(LayoutMode.TV, "TV")
        stepLayout(LayoutMode.AUTO, "Automatic")
    }

    @Test
    fun `misc settings hold radio stations, downloads and the network warnings`() {
        val navigator = navigators.new(Screen.MiscSettings)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Radio stations")
        listOf("Downloads", "Warn if VPN is not connected", "Warn if the proxy is not working").forEach {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(it))
        }
    }

    @Test
    fun `the new episodes' settings step through their choices, and the row's own hide while it is off`() {
        compose.setContent { MyTvTheme { NavHost(remember { navigators.new(Screen.MiscSettings) }) { ScreenContent(it) } } }
        press("Most series in the row")
        compose.waitAdvancingClock { saved().newEpisodesMost == 30 }
        press("Remove from the row after")
        compose.waitAdvancingClock { saved().newEpisodesDays == 7 }
        compose.waitForText("7 days")
        press("Show new episodes in Continue watching")
        compose.waitAdvancingClock { !saved().newEpisodesCarryOn }
        press("Show new episodes on Home")
        compose.waitAdvancingClock { !saved().newEpisodes }
        compose.waitAdvancingClock { compose.onAllNodes(hasText("Most series in the row")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `playback settings no longer hold radio stations or downloads`() {
        val navigator = navigators.new(Screen.PlaybackSettings)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Skip back")
        // Scrolling looks through the whole list.
        listOf("Radio stations", "Downloads").forEach { text ->
            assertThrows(AssertionError::class.java) { compose.onNode(hasScrollAction()).performScrollToNode(hasText(text)) }
        }
    }

    @Test
    fun `At home only asks for the home network, and another one can replace it`() {
        val networks = FakeNetworks()
        app.container.localNetworks = networks
        val home = HomeNetwork("192.168.1.1", "192.168.1.0/24")
        networks.changes.value = listOf(home)
        compose.setContent { MyTvTheme { NavHost(remember { navigators.new(Screen.MiscSettings) }) { ScreenContent(it) } } }
        press("Use the playlists' proxies")
        compose.waitAdvancingClock { saved().proxyUse == ProxyUse.HOME }
        // Not by itself: this can be a hotel.
        compose.waitForText("Not set yet, so the proxies are always used. Select this while you are at home.")
        assertEquals(null, saved().homeNetwork)
        press("Home network")
        compose.waitAdvancingClock { saved().homeNetwork == home }
        compose.waitForText("You are on it now.")
        val other = HomeNetwork("10.0.0.1", "10.0.0.0/8")
        networks.changes.value = listOf(other)
        compose.waitForText("You are on another network now. Select this to make it your home network.")
        press("Home network")
        compose.waitAdvancingClock { saved().homeNetwork == other }
        press("Use the playlists' proxies")
        compose.waitAdvancingClock { saved().proxyUse == ProxyUse.NEVER }
    }

    /** Presses the settings row [row], once the page shows. */
    private fun press(row: String) {
        compose.waitForText("Misc")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(row))
        compose.onNode(hasText(row) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun saved() = runBlocking { app.container.settings.current() }
}
