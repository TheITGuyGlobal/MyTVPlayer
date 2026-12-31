package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.NewEpisodeEntity
import com.biskyt.mytvplayer.data.db.VOD_EPISODE
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.focusedText
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import com.biskyt.mytvplayer.ui.theme.autoFindsTv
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

/** Home's row of new episodes (issue 287), on a TV and on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class NewEpisodesUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var pid = 0L
    private lateinit var navigator: Navigator

    @Before
    fun setUp() = runBlocking {
        pid = app.container.addHomeTv(provider, vod = true)
        app.container.vod.setFavourite(pid, CAT_SERIES, 77, true)
        app.container.db.newEpisodes().insert(listOf(NewEpisodeEntity(pid, 77, 2, 1, 9003, System.currentTimeMillis())))
    }

    @After
    fun tearDown() = provider.close()

    private fun show() {
        navigator = navigators.new(Screen.Home)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("New episodes", stepMs = 50)
    }

    /** The new episode's card (the series is in the watch list's row too, with its year). */
    private fun card(action: SemanticsMatcher) = compose.onNode(hasText("S2E1") and action)

    private fun opensTheSeriesOnTheEpisode() {
        card(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(Screen.SeriesDetails(pid, 77, 2, 1), navigator.current.screen)
    }

    /** Its options are those of the series, without Move. Out of the watch list, it goes from the row. */
    private fun goesWithTheWatchList() {
        card(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForText("Remove from watch list", stepMs = 50)
        assertTrue(compose.onAllNodes(hasText("Move")).fetchSemanticsNodes().isEmpty())
        compose.onNode(hasText("Remove from watch list")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock(stepMs = 50) { compose.onAllNodes(hasText("New episodes")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `on a TV, the row is the first one, with the focus on its card, which opens the episode`() {
        show()
        compose.waitAdvancingClock(stepMs = 50) { "S2E1" in compose.focusedText() }
        opensTheSeriesOnTheEpisode()
    }

    @Test
    fun `on a TV, back from the episode watched, the first card takes the focus as the row goes`() {
        runBlocking { app.container.channels.setFavourite(pid, 101, true) }
        show()
        compose.waitAdvancingClock(stepMs = 50) { "S2E1" in compose.focusedText() }
        opensTheSeriesOnTheEpisode()
        runBlocking {
            app.container.vod.saveProgress(
                WatchProgressEntity(pid, VOD_EPISODE, 9003, 1_000, 1_000, 5, "Line of Duty", null, seriesId = 77, season = 2, episode = 1)
            )
        }
        compose.runOnUiThread { navigator.back() }
        compose.waitAdvancingClock(stepMs = 50) { "CHANNEL ONE" in compose.focusedText() }
        assertTrue(compose.onAllNodes(hasText("New episodes")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `on a TV, the card goes with the watch list`() {
        show()
        goesWithTheWatchList()
    }

    @Test
    @Config(qualifiers = "+w390dp-h844dp-xxhdpi")
    fun `on a phone, a tap opens the episode`() {
        autoFindsTv = { false }
        show()
        opensTheSeriesOnTheEpisode()
    }

    @Test
    @Config(qualifiers = "+w390dp-h844dp-xxhdpi")
    fun `on a phone, the card goes with the watch list`() {
        autoFindsTv = { false }
        show()
        goesWithTheWatchList()
    }
}
