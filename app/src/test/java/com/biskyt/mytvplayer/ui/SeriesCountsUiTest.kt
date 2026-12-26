package com.biskyt.mytvplayer.ui

import android.content.pm.PackageManager
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.VOD_EPISODE
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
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
import com.biskyt.mytvplayer.ui.vod.Counted
import com.biskyt.mytvplayer.ui.vod.counted
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The series page's counts as labels (the owner, 2026-12-26): the whole show's status, seasons and episodes in the
 * left column, the open season's year and episodes over its episode list, and the episodes not watched in each
 * season's button and (the show's) over its poster. A count says what the playlist has of TMDB's total when it has fewer.
 * FakeProvider's show has 2 seasons (2 episodes and 1), and FakeTmdb's has 6 seasons and 36 episodes (5 in season 1,
 * 6 in season 2).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class SeriesCountsUiTest {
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

    private fun open(season: Int) {
        val navigator = navigators.new(Screen.SeriesDetails(playlistId, 77, season = season))
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Episode 1", stepMs = 50)
    }

    /** What a screen reader says of each label inside the row tagged [tag], in order. */
    private fun said(tag: String): List<String> {
        val row = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull() ?: return emptyList()
        return row.children.flatMap(::labels)
    }

    /** A label's own description, else its text, else those of the nodes inside it. */
    private fun labels(node: SemanticsNode): List<String> = node.config.getOrNull(SemanticsProperties.ContentDescription)
        ?: node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }
        ?: node.children.flatMap(::labels)

    private fun waitFor(tag: String, labels: List<String>) = try {
        compose.waitAdvancingClock(stepMs = 50) { said(tag) == labels }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("$tag says ${said(tag)}, not $labels", e)
    }

    private fun badge() = compose.onAllNodes(hasTestTag("unwatched-badge"), useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.ContentDescription].single() }

    private fun watch(id: Long, season: Int, episode: Int) = runBlocking {
        app.container.vod.saveProgress(
            WatchProgressEntity(playlistId, VOD_EPISODE, id, 3_600_000, 3_600_000, 1_700_000_000_000 + id, "T", null, 77L, season, episode)
        )
    }

    /** The count in the button of the season called [name]: what a screen reader says of it, or null with none. */
    private fun inButton(name: String): String? {
        val buttons = compose.onAllNodes(hasText(name), useUnmergedTree = true).fetchSemanticsNodes()
        val row = buttons.firstNotNullOfOrNull { it.parent } ?: return null
        return row.children.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() }
    }

    @Test
    fun `with TMDB, each count says what the playlist has of the total`() {
        tmdb.use(app.container)
        open(season = 1)
        waitFor("show-counts", listOf("Continuing", "2 of 6 seasons", "3 of 36 episodes"))
        // Season 1: its year from its first episode, and 2 of TMDB's 5 episodes.
        waitFor("season-counts", listOf("2014", "2 of 5 episodes"))
        assertEquals(listOf("3 unwatched"), badge())
    }

    @Test
    fun `without TMDB, the counts are the playlist's own`() {
        open(season = 2)
        waitFor("show-counts", listOf("2 seasons", "3 episodes"))
        waitFor("season-counts", listOf("2014", "1 episode"))
    }

    @Test
    fun `each season's button and the poster say how many episodes are not watched`() {
        watch(9001, season = 1, episode = 1)
        open(season = 1)
        compose.waitAdvancingClock(stepMs = 50) { inButton("Series 1") == "1 unwatched" && inButton("Series 2") == "1 unwatched" }
        compose.waitAdvancingClock(stepMs = 50) { badge() == listOf("2 unwatched") }
        // All of a season watched: its button has no count. All of the show watched: nor has the poster.
        watch(9002, season = 1, episode = 2)
        compose.waitAdvancingClock(stepMs = 50) { inButton("Series 1") == null && badge() == listOf("1 unwatched") }
        assertEquals("1 unwatched", inButton("Series 2"))
        watch(9003, season = 2, episode = 1)
        compose.waitAdvancingClock(stepMs = 50) { badge().isEmpty() && inButton("Series 2") == null }
    }

    @Test
    @Config(qualifiers = "+w390dp-h844dp-xxhdpi")
    fun `a phone has the same labels`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        autoFindsTv = { false } // the phone layout (TestApp sets the TV's)
        tmdb.use(app.container)
        watch(9001, season = 1, episode = 1)
        open(season = 1)
        compose.waitAdvancingClock(stepMs = 50) { compose.onAllNodes(hasText("Continuing")).fetchSemanticsNodes().isNotEmpty() }
        // The show's two counts, the season's, the poster's count (2) and each season button's (1).
        mapOf(
            "2 of 6 seasons" to 1,
            "3 of 36 episodes" to 1,
            "2 of 5 episodes" to 1,
            "2 unwatched" to 1,
            "1 unwatched" to 2
        ).forEach { (said, times) ->
            compose.waitAdvancingClock(stepMs = 50) {
                compose.onAllNodes(hasContentDescription(said), useUnmergedTree = true).fetchSemanticsNodes().size == times
            }
        }
    }

    @Test
    fun `a count is beside the total only when it is lower`() {
        assertEquals(Counted(4, 6), counted(4, 6))
        assertEquals(Counted(6, null), counted(6, 6))
        // More than the total (another way to number the episodes), or no total: the app's own count.
        assertEquals(Counted(8, null), counted(8, 6))
        assertEquals(Counted(8, null), counted(8, null))
        // Not read yet, or nothing counted: the total alone.
        assertEquals(Counted(6, null), counted(null, 6))
        assertEquals(Counted(6, null), counted(0, 6))
        assertNull(counted(null, null))
        assertTrue(counted(0, null) == null)
    }
}
