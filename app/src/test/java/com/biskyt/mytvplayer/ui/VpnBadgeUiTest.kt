package com.biskyt.mytvplayer.ui

import android.net.ConnectivityManager
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.net.HomeNetwork
import com.biskyt.mytvplayer.core.net.ProxySettings
import com.biskyt.mytvplayer.core.net.ProxyType
import com.biskyt.mytvplayer.data.ProxyUse
import com.biskyt.mytvplayer.data.db.withProxy
import com.biskyt.mytvplayer.testutil.FakeNetworks
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.reportNetwork
import com.biskyt.mytvplayer.testutil.settle
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** "Warn if VPN is not connected": the top bar says whether Android reports a VPN, as it changes; nothing when off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class VpnBadgeUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)

    private var playlistId = 0L

    @Before
    fun setUp() = runBlocking<Unit> {
        playlistId = app.container.addHomeTv(provider)
    }

    @After
    fun tearDown() = provider.close()

    private fun show() {
        val navigator = navigators.new(Screen.Live())
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Live TV")
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `off by default, with nothing in the top bar`() {
        show()
        compose.settle()
        assertFalse(shown("VPN on"))
        assertFalse(shown("VPN not connected"))
        assertTrue("nothing listens to the network", shadowOf(connectivity).networkCallbacks.isEmpty())
    }

    @Test
    fun `on, the top bar says whether a VPN is connected as it changes`() {
        runBlocking { app.container.settings.update { it.copy(warnVpn = true) } }
        show()
        compose.waitForText("VPN not connected")
        compose.waitAdvancingClock { shadowOf(connectivity).networkCallbacks.isNotEmpty() }
        connectivity.reportNetwork(vpn = true)
        compose.waitForText("VPN on")
        connectivity.reportNetwork(vpn = null)
        compose.waitForText("VPN not connected")
    }

    @Test
    fun `with Only warn when no proxy is in use, the warning shows away from home and not at home`() {
        val home = HomeNetwork("192.168.1.1", "192.168.1.0/24")
        val networks = FakeNetworks().apply { changes.value = listOf(home) }
        app.container.localNetworks = networks
        runBlocking {
            val p = app.container.playlists.get(playlistId)!!
            app.container.db.playlists().upsert(p.withProxy(ProxySettings(ProxyType.HTTP, "proxy.example", 8080)))
            app.container.settings.update {
                it.copy(warnVpn = true, warnVpnOnlyWithoutProxy = true, proxyUse = ProxyUse.HOME, homeNetwork = home)
            }
        }
        show()
        compose.waitAdvancingClock { app.container.proxyInUse.value == true }
        compose.settle()
        assertFalse(shown("VPN not connected"))
        // Out of the house.
        networks.changes.value = emptyList()
        compose.waitForText("VPN not connected")
        compose.waitAdvancingClock { shadowOf(connectivity).networkCallbacks.isNotEmpty() }
        connectivity.reportNetwork(vpn = true)
        compose.waitForText("VPN on")
        // Home again: a VPN that is on still shows.
        networks.changes.value = listOf(home)
        compose.waitAdvancingClock { app.container.proxyInUse.value == true }
        compose.settle()
        assertTrue(shown("VPN on"))
        connectivity.reportNetwork(vpn = null)
        compose.waitAdvancingClock { !shown("VPN on") }
        assertFalse(shown("VPN not connected"))
        // A playlist with no proxy, at home: the warning shows.
        runBlocking { app.container.db.playlists().upsert(app.container.playlists.get(playlistId)!!.withProxy(null)) }
        compose.waitForText("VPN not connected")
    }

    @Test
    fun `the VPN warning is in the Misc settings, and its two options show only while it is on, off by default`() {
        val navigator = navigators.new(Screen.MiscSettings)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Radio stations")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Warn if VPN is not connected"))
        assertFalse(shown("Show your external IP address"))
        assertFalse(shown("Only warn when no proxy is in use"))
        compose.onNode(hasText("Warn if VPN is not connected") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        // The row shows once the setting is saved and read back: scrolling to it before then could miss it (a race,
        // seen when other test JVMs slow this one down).
        compose.waitAdvancingClock { runBlocking { app.container.settings.current().warnVpn } }
        // The top bar then says that no VPN is connected.
        compose.waitForText("VPN not connected")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Show your external IP address"))
        assertFalse(runBlocking { app.container.settings.current().showExternalIp })
        compose.onNode(hasText("Show your external IP address") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock { runBlocking { app.container.settings.current().showExternalIp } }
        val option = "Only warn when no proxy is in use"
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(option))
        assertFalse(runBlocking { app.container.settings.current().warnVpnOnlyWithoutProxy })
        compose.onNode(hasText(option) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock { runBlocking { app.container.settings.current().warnVpnOnlyWithoutProxy } }
    }
}
