package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.BuildConfig
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Favourites marked with a heart on their logo or poster wherever they're listed; series before movies; the version. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class FavouriteMarksUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private lateinit var navigator: Navigator

    @Before
    fun setUp() = runBlocking {
        val pid = app.container.addHomeTv(provider, vod = true, guide = true)
        // Channel One and Kite Kidz, Paddington 2 and Line of Duty.
        listOf(101L, 103L).forEach { app.container.channels.setFavourite(pid, it, true) }
        app.container.vod.setFavourite(pid, CAT_MOVIE, 502, true)
        app.container.vod.setFavourite(pid, CAT_SERIES, 77, true)
    }

    @After
    fun tearDown() = provider.close()

    private fun show(start: Screen) {
        navigator = navigators.new(start)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
    }

    /** Shows [screen] in place of the screen shown, as a tab of the top bar does. */
    private fun open(screen: Screen) = compose.runOnUiThread { navigator.reset(screen) }

    private fun waitFor(text: String) = compose.waitForText(text, stepMs = 50)

    private fun hearts(mark: String) = compose.onAllNodes(hasContentDescription(mark)).fetchSemanticsNodes().size

    /** Waits for [count] hearts (favourites are read after the list itself). */
    private fun waitForHearts(count: Int, mark: String = "Favourite") = compose.waitAdvancingClock(stepMs = 50) { hearts(mark) == count }

    private fun left(text: String) = compose.onNode(hasText(text) and hasClickAction()).fetchSemanticsNode().boundsInRoot.left

    private fun top(text: String) = compose.onNode(hasText(text)).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `favourites have a heart in every list, series come before movies, and Settings shows the version`() {
        // The channel list marks favourite channels.
        show(Screen.Live(ChannelFilter.All))
        waitFor("KITE KIDZ")
        waitForHearts(2)

        // The movie grid marks favourite movies.
        open(Screen.Movies())
        waitFor("Paddington 2")
        waitForHearts(1, "In your watch list")

        // The TV guide marks favourite channels.
        open(Screen.Live(ChannelFilter.All, guide = true))
        waitFor("KITE KIDZ")
        waitForHearts(2)

        // Search marks favourite series and movies, and lists series before movies.
        // "du": Dune (a movie) and Line of Duty (a favourite series).
        open(Screen.Search("du"))
        waitFor("Dune")
        waitFor("Line of Duty")
        waitForHearts(1, "In your watch list")
        assertTrue(top("Line of Duty") < top("Dune"))

        // Search marks favourite channels.
        open(Screen.Search("kite"))
        waitFor("KITE KIDZ")
        waitForHearts(1)

        // The top bar lists series before movies.
        open(Screen.Home)
        waitFor("Series")
        assertTrue(left("Series") < left("Movies"))

        // Settings shows the app's version on the About row.
        open(Screen.Settings)
        waitFor("Playlists")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("About"))
        waitFor("Version ${BuildConfig.VERSION_NAME},")
    }
}
