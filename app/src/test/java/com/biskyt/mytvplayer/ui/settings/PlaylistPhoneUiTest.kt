package com.biskyt.mytvplayer.ui.settings

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.NavHost
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.ScreenContent
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A playlist's details typed on a phone: the page that the QR code opens fills in the TV's form. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class PlaylistPhoneUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val http = OkHttpClient()

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** The phone page's address, from the QR code's description ("QR code for http://…"). */
    private fun pageUrl(): String {
        val qr = hasContentDescription("QR code for http://", substring = true)
        compose.waitAdvancingClock { compose.onAllNodes(qr).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onAllNodes(qr).fetchSemanticsNodes().single()
        return node.config.getOrNull(SemanticsProperties.ContentDescription)!!.single().substringAfter("QR code for ")
    }

    private fun page(url: String) = http.newCall(Request.Builder().url(url).build()).execute().use { it.body!!.string() }

    @Test
    fun `the phone page has the boxes of the type chosen, and what it sends fills in the form`() {
        compose.setContent { MyTvTheme { NavHost(remember { navigators.new(Screen.PlaylistEdit(null)) }) { ScreenContent(it) } } }
        val url = pageUrl()
        page(url).let {
            assertTrue(it.contains("Server address"))
            assertTrue(it.contains("Password"))
            assertFalse(it.contains("Movies playlist"))
        }
        val body = FormBody.Builder()
            .add("name", "Home")
            .add("server", "http://tv.example:8080")
            .add("username", "me")
            .add("password", "secret")
            .build()
        http.newCall(Request.Builder().url(url).post(body).build()).execute().use { assertTrue(it.isSuccessful) }
        compose.waitForText("Details received from your phone. Check them, then select Save.")
        compose.waitForText("http://tv.example:8080")
        assertTrue(shown("Home") && shown("me") && shown("secret"))

        // M3U chosen on the TV: the page, opened again, has its boxes.
        compose.onAllNodes(hasText("M3U playlist URL") and hasClickAction())[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("Movies playlist (optional)")
        page(url).let {
            assertTrue(it.contains("Playlist address"))
            assertTrue(it.contains("Movies playlist (optional)"))
            assertFalse(it.contains(">Password<"))
        }
    }

    @Test
    fun `the phone page opens with the form's details, to change, and sets the proxy too`() {
        compose.setContent { MyTvTheme { NavHost(remember { navigators.new(Screen.PlaylistEdit(null)) }) { ScreenContent(it) } } }
        val url = pageUrl()
        page(url).let {
            // No proxy on the TV: None is chosen at first.
            assertTrue(it.contains("""<option value="none" selected>None</option>"""))
            assertTrue(it.contains("""name="proxyPort" inputmode="numeric""""))
        }
        fun send(vararg pairs: Pair<String, String>) {
            val body = FormBody.Builder().apply { pairs.forEach { (k, v) -> add(k, v) } }.build()
            http.newCall(Request.Builder().url(url).post(body).build()).execute().use { assertTrue(it.isSuccessful) }
        }
        send(
            "name" to "Home",
            "server" to "http://tv.example:8080",
            "username" to "me",
            "password" to "secret",
            "proxy" to "SOCKS",
            "proxyHost" to "proxy.example",
            "proxyPort" to "10 81x",
            "proxyUsername" to "pu"
        )
        // The TV shows the proxy's boxes, filled in: the port as its box takes it, digits only.
        compose.waitForText("proxy.example")
        assertTrue(shown("1081") && shown("pu"))

        // Opened again, the page shows what the form holds, passwords too, and the proxy's type.
        page(url).let {
            listOf(
                """name="name" value="Home"""",
                """name="server" value="http://tv.example:8080"""",
                """name="username" value="me"""",
                """name="password" value="secret"""",
                """name="proxyHost" value="proxy.example"""",
                """name="proxyPort" value="1081"""",
                """<option value="SOCKS" selected>SOCKS5</option>""",
            ).forEach { box -> assertTrue(box, it.contains(box)) }
        }
        // A box emptied on the phone is emptied on the TV; None chosen there: no proxy.
        send("name" to "Home", "proxyUsername" to "", "proxy" to "none")
        compose.waitAdvancingClock { !shown("Proxy address") }
        page(url).let { assertTrue(it.contains("""name="proxyUsername" autocomplete""")) }
    }
}
