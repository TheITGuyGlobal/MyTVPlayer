package com.biskyt.mytvplayer.ui.settings

import android.app.DownloadManager
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.vod.DownloadNames
import com.biskyt.mytvplayer.data.StreamAgent
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.NavHost
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.ScreenContent
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Settings › Playback › User agent (the owner, 2026-12-29): the choice is saved, and downloads use it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class StreamAgentUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    /** The value in the row's box, not the help text, which names VLC too. */
    private fun waitForValue(shown: String) = compose.waitForText("◀ $shown ▶")

    private fun step(to: StreamAgent, shown: String) {
        compose.onNode(hasText("User agent") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock { runBlocking { app.container.settings.current().streamAgent } == to }
        waitForValue(shown)
    }

    @Test
    fun `User agent steps through the app, VLC and a web browser, and a download uses the choice`() {
        val navigator = navigators.new(Screen.PlaybackSettings)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Skip back")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("User agent"))
        waitForValue("MyTVPlayer")
        step(StreamAgent.VLC, "VLC")

        val place = DownloadNames.movie("Dune", 2021, "mkv")
        runBlocking { app.container.startDownload("http://example.com/501.mkv", place) }
        val manager = shadowOf(app.getSystemService(DownloadManager::class.java))
        // Its id is not known here: Robolectric counts them on for the whole test process.
        val id = app.getSystemService(DownloadManager::class.java).query(DownloadManager.Query()).use { c ->
            c.moveToFirst()
            c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
        }
        val request = shadowOf(manager.getRequest(id))
        assertEquals(StreamAgent.VLC.value, request.requestHeaders.single { it.first == "User-Agent" }.second)

        step(StreamAgent.BROWSER, "Web browser")
        step(StreamAgent.APP, "MyTVPlayer")
    }
}
