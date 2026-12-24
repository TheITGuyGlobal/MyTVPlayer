package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The episode list shows the size of each episode's picture, when the provider gives it (the owner, 2026-12-24: a
 * provider's English entry of a series had files of 640 by 360, and its entry in another section 1920 by 1080).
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
                  "info":{"duration_secs":1320,"video":{"codec_name":"h264","width":640,"height":360}}},
                 {"id":"9002","episode_num":2,"title":"High","container_extension":"mp4","season":1,
                  "info":{"duration_secs":1320,"video":{"codec_name":"h264","width":1920,"height":1080}}},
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

    @Test
    fun `each episode's line has the size of its picture after its length`() {
        val navigator = navigators.new(Screen.SeriesDetails(playlistId, 77))
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Not said", stepMs = 50)
        compose.waitForText("22 min · 360p", stepMs = 50)
        compose.waitForText("22 min · 1080p", stepMs = 50)
        // No size from the provider: only the length, as before.
        compose.onNodeWithText("25 min").assertExists()
    }
}
