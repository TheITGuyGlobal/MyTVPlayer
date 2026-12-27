package com.biskyt.mytvplayer.ui.phone

import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.NavHost
import com.biskyt.mytvplayer.ui.Navigator
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.ScreenContent
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import com.biskyt.mytvplayer.ui.theme.Palette
import com.biskyt.mytvplayer.ui.theme.autoFindsTv
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A film's and a series' page on a phone (the owner, 2026-11-25): the tabs, and no empty space for a missing backdrop. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w390dp-h844dp-xxhdpi")
class PhoneDetailFrameUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var pid = 0L

    @Before
    fun setUp() = runBlocking {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        autoFindsTv = { false } // the phone layout (TestApp sets the TV's)
        pid = app.container.addHomeTv(provider, vod = true)
    }

    @After
    fun tearDown() = provider.close()

    private fun show(screen: Screen): Navigator {
        val navigator = navigators.new(screen)
        compose.setContent {
            MyTvTheme {
                Box(Modifier.fillMaxSize().background(Palette.background)) { NavHost(remember { navigator }) { ScreenContent(it) } }
            }
        }
        return navigator
    }

    @Test
    fun `a series' page has the tabs`() {
        show(Screen.SeriesDetails(pid, 77))
        compose.waitForText("Live TV", stepMs = 50)
    }

    @Test
    fun `a film's page has the tabs, its title comes up under the back button with no backdrop, and Back goes to Home`() {
        // A film's page has the tabs.
        val navigator = show(Screen.MovieDetails(pid, 501))
        compose.waitForText("Live TV", stepMs = 50)
        // When its backdrop does not load, the poster and title come up under the back button.
        // The provider gives a backdrop's address, which fails at once, and TMDB is off: with no backdrop that loads, the
        // space goes once the page's look-ups are done.
        compose.waitForText("Dune", stepMs = 50)
        // Under the space, the title ends at about 155 (its box is 230 - 70 high); under the back button, at about 105.
        // Until 1.64.1 this waited for 240, which both meet: the check below then raced the failed backdrop's load.
        compose.waitAdvancingClock(stepMs = 50) { titleBottom() < px(130) }
        assertTrue(compose.onAllNodes(hasTestTag("backdrop")).fetchSemanticsNodes().isEmpty())
        // Back on a film page with nothing under it goes to Home.
        // As when a film is opened from the TV's home screen or a link: the page is the only one.
        val back = hasContentDescription("Back")
        compose.waitAdvancingClock(stepMs = 50) { compose.onAllNodes(back).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(back)[0].performClick()
        compose.waitAdvancingClock(stepMs = 50) { navigator.current.screen == Screen.Home }
    }

    private fun px(dp: Int) = with(compose.density) { dp.dp.toPx() }

    /** Where the title ends, down the page: under the back button (72 high), or at the foot of a 230 high backdrop. */
    private fun titleBottom() = compose.onAllNodes(hasText("Dune"))[0].fetchSemanticsNode().boundsInRoot.bottom
}
