package com.biskyt.mytvplayer.ui.settings

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.NavHost
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.ScreenContent
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Catch-up time" on a playlist's edit page: automatic at first, and saved with the playlist. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class CatchupTimeUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()
    private val provider = FakeProvider()
    private val c = ApplicationProvider.getApplicationContext<TestApp>().container

    @After
    fun tearDown() = provider.close()

    private fun press(text: String) =
        compose.onAllNodes(hasText(text) and hasClickAction())[0].performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun `the catch-up time steps by half hours from automatic, and is saved`() {
        val id = runBlocking { c.addHomeTv(provider) }
        compose.setContent { MyTvTheme { NavHost(remember { navigators.new(Screen.PlaylistEdit(id)) }) { ScreenContent(it) } } }
        // The form is filled in.
        compose.waitForText("Home TV")
        compose.waitForText("◀ Automatic ▶")
        for (next in listOf("0:00", "+0:30", "+1:00")) {
            press("Catch-up time")
            compose.waitForText("◀ $next ▶")
        }
        press("Save")
        compose.waitAdvancingClock { runBlocking { c.playlists.get(id)?.catchupShiftMin } == 60 }
    }
}
