package com.biskyt.mytvplayer.ui

import android.content.pm.PackageManager
import androidx.compose.runtime.remember
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.FakeTmdb
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The film page shows the picture and sound labels of the film's file, when the provider's details give them, as
 * MyPlexPlayer's film page does (the owner, 2026-12-24). They come with the details that the page reads already.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class FilmLabelsUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val tmdb = FakeTmdb()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var playlistId = 0L

    @Before
    fun setUp() = runBlocking {
        playlistId = app.container.addHomeTv(provider, vod = true)
    }

    @After
    fun tearDown() {
        provider.close()
        tmdb.close()
    }

    private fun labelRows() = compose.onAllNodes(hasTestTag("labels"), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun open(playlist: Long = playlistId, largeText: Boolean = false) {
        val navigator = navigators.new(Screen.MovieDetails(playlist, 501))
        compose.setContent { MyTvTheme(largeText = largeText) { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("A story.", stepMs = 50)
    }

    private fun showsLabels() {
        open()
        compose.waitForText("1080p", stepMs = 50)
        compose.waitForText("Dolby Digital 5.1", stepMs = 50)
        assertEquals(1, labelRows())
    }

    @Test
    fun `on a TV, the film page has the file's picture size and its sound as labels`() = showsLabels()

    @Test
    @Config(qualifiers = "+w390dp-h844dp-xxhdpi")
    fun `on a phone, the film page has the labels too`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        autoFindsTv = { false } // the phone layout (TestApp sets the TV's)
        showsLabels()
        // The phone's page: only it has the tab bar.
        compose.onNodeWithText("Catch-up").assertExists()
        compose.onNodeWithText("Live TV").assertExists()
    }

    @Test
    fun `with large text, the buttons stay above the cast`() {
        // The fullest page: a title of two lines, TMDB's original title, score and cast, a plot that is cut, and the
        // labels.
        val full = FakeProvider().apply {
            movies =
                listOf(
                    Triple(
                        501L,
                        "EN - Dune and the Long Road Across the Sands of Arrakis to the Northern Sietch of the Fremen (2021)",
                        "10"
                    )
                )
            movieInfo = { id ->
                """{"info":{"plot":"${"A story. ".repeat(60)}","duration_secs":6000,"video":{"width":3840,"height":2160},""" +
                    """"audio":{"codec_name":"eac3","channels":6}},"movie_data":{"stream_id":$id,"container_extension":"mkv"}}"""
            }
        }
        try {
            tmdb.use(app.container)
            open(runBlocking { app.container.addHomeTv(full, vod = true) }, largeText = true)
            compose.waitForText("Original title", stepMs = 50)
            // TMDB's cast, with its heading (not the provider's "Cast: …" line).
            compose.waitAdvancingClock(stepMs = 50) { compose.onAllNodes(hasText("Cast")).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForText("Dolby Digital+ 5.1", stepMs = 50)
            compose.waitForIdle()
            val title = compose.onNodeWithText("Dune and the Long Road", substring = true).getUnclippedBoundsInRoot()
            assertTrue("the title has two lines", title.bottom - title.top > 80.dp)
            val buttons = compose.onNode(hasText("More…") and hasClickAction()).getUnclippedBoundsInRoot().bottom
            val cast = compose.onNodeWithText("Cast").getUnclippedBoundsInRoot().top
            assertTrue("the buttons end at $buttons, the cast starts at $cast", buttons <= cast)
        } finally {
            full.close()
        }
    }

    @Test
    fun `a film with no details of its file has no labels`() {
        provider.movieInfo = { id ->
            """{"info":{"plot":"A story.","duration_secs":6000,"video":[],"audio":[]},"movie_data":{"stream_id":$id,"container_extension":"mkv"}}"""
        }
        open()
        compose.waitForIdle()
        assertEquals(0, labelRows())
    }
}
