package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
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
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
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

/**
 * The series page shows the picture and sound labels of the episode with focus, when the provider gives them, as
 * MyPlexPlayer does (the owner, 2026-12-24: a provider's English entry of a series had files of 640 by 360, and its
 * entry in another section 1920 by 1080).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class EpisodeQualityUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider().apply {
        seriesInfo = {
            """{"seasons":[{"season_number":1,"name":"Series 1"}],
               "info":{"plot":"Anti-corruption.","genre":"Crime","episode_run_time":"60"},
               "episodes":{"1":[
                 {"id":"9001","episode_num":1,"title":"Low","container_extension":"mp4","season":1,
                  "info":{"duration_secs":1320,"video":{"codec_name":"h264","width":640,"height":360},"audio":{"codec_name":"aac","channels":2}}},
                 {"id":"9002","episode_num":2,"title":"High","container_extension":"mp4","season":1,
                  "info":{"duration_secs":1320,"video":{"codec_name":"h264","width":1920,"height":1080},
                          "audio":{"codec_name":"ac3","channels":6}}},
                 {"id":"9003","episode_num":3,"title":"Not said","container_extension":"mp4","season":1,
                  "info":{"duration_secs":1500,"video":[]}}]}}"""
        }
    }
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var playlistId = 0L

    @Before
    fun setUp() = runBlocking {
        playlistId = app.container.addHomeTv(provider, vod = true)
    }

    @After
    fun tearDown() = provider.close()

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun focus(episode: String) {
        compose.onNode(hasText(episode) and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
    }

    /** The label rows on the page. (An episode's card merges its texts: its row's tag is only in the unmerged tree.) */
    private fun labelRows() = compose.onAllNodes(hasTestTag("labels"), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun `the episode with focus has its picture's size and its sound as labels`() {
        val navigator = navigators.new(Screen.SeriesDetails(playlistId, 77))
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Not said", stepMs = 50)
        focus("High")
        compose.waitAdvancingClock(stepMs = 50) { shown("1080p") && shown("Dolby Digital 5.1") }
        assertEquals(1, labelRows())
        // Only that episode's: the others show their length, and no size in it.
        assertTrue(!shown("SD") && !shown("AAC"))
        focus("Low")
        compose.waitAdvancingClock(stepMs = 50) { shown("SD") && shown("AAC") }
        assertTrue(!shown("1080p"))
        // No details from the provider: no labels.
        focus("Not said")
        compose.waitAdvancingClock(stepMs = 50) { !shown("SD") }
        assertEquals(0, labelRows())
        assertTrue(shown("22 min") && shown("25 min"))
    }
}
