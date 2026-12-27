package com.biskyt.mytvplayer.ui

import android.content.pm.PackageManager
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.testutil.FakeProvider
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A long channel name takes two lines (then is cut off): in the TV guide, the channel list and Home's cards. On Search's
 * cards it takes three over its category, and scrolls with focus if it is longer still (the owner, 2026-12-23).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class ChannelNameLinesUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private lateinit var navigator: Navigator

    @Before
    fun setUp() = runBlocking {
        provider.streams = provider.streams.map { if (it.id == 101L) it.copy(name = LONG) else it }
        val playlistId = app.container.addHomeTv(provider)
        // Beside a short name (UK: KITE KIDZ), for the cards' heights.
        listOf(101L, 103L).forEach { app.container.channels.setFavourite(playlistId, it, true) }
    }

    @After
    fun tearDown() = provider.close()

    private fun show(screen: Screen) {
        navigator = navigators.new(screen)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText(LONG, stepMs = 50)
    }

    /** Shows [screen] in place of the screen shown, as a tab of the top bar does. */
    private fun open(screen: Screen) {
        compose.runOnUiThread { navigator.reset(screen) }
        compose.waitForText(LONG, stepMs = 50)
    }

    private fun cardHeight(name: String) = compose.onAllNodes(hasText(name, substring = true) and hasClickAction()).fetchSemanticsNodes()
        .single().boundsInRoot.height

    private fun assertFullLines(lines: Int = 2) {
        val name = nameLayout()
        assertEquals(lines, name.lineCount)
        assertTrue("cut off after $lines lines", name.hasVisualOverflow)
    }

    /** The name's own text (not, say, the guide's line above the grid that also names the channel). */
    private fun nameLayout(): TextLayoutResult {
        // Unmerged: a card's texts are merged into it for accessibility, each keeping its own layout here.
        val layouts = compose.onAllNodes(hasText(LONG, substring = true), useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
            val result = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(result)
            result
        }
        // The narrowest: in the guide the line above the grid shows the name too, across the screen.
        return checkNotNull(layouts.filter { it.layoutInput.text.text == LONG }.minByOrNull { it.size.width }) {
            "No text of its own: ${layouts.map { it.layoutInput.text.text to it.lineCount }}"
        }
    }

    @Test
    fun `two lines in the TV guide, the channel list and Home's cards, and three on Search's cards`() {
        // In the TV guide.
        show(Screen.Live(ChannelFilter.All, guide = true))
        assertFullLines()

        // In the channel list.
        open(Screen.Live(ChannelFilter.All))
        assertFullLines()

        // On Home's cards, which keep one height.
        open(Screen.Home)
        compose.waitForText("KITE KIDZ", stepMs = 50)
        assertFullLines()
        assertEquals(cardHeight(LONG), cardHeight("KITE KIDZ"), 0.5f)

        // On Search's cards, three lines over the category, and a longer name scrolls with focus.
        // In both names: "KITE" and "Detroit".
        open(Screen.Search("it"))
        compose.waitForText("KITE KIDZ", stepMs = 50)
        compose.waitForText("UK | ENTERTAINMENT", stepMs = 50)
        assertFullLines(lines = 3)
        val height = cardHeight(LONG)
        assertEquals("one height, whatever the name", height, cardHeight("KITE KIDZ"), 0.5f)

        compose.onNode(hasText(LONG, substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitAdvancingClock(stepMs = 50) { nameLayout().lineCount == 1 }
        assertFalse("the whole name is there to scroll", nameLayout().isLineEllipsized(0))
        assertEquals(height, cardHeight(LONG), 0.5f)
    }

    @Test
    @Config(qualifiers = "+w390dp-h844dp-xxhdpi")
    fun `on a phone's Search, the whole name`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        autoFindsTv = { false } // the phone layout (TestApp sets the TV's)
        show(Screen.Search("Northbridge"))
        compose.waitForText("UK | ENTERTAINMENT", stepMs = 50)
        assertFalse(nameLayout().hasVisualOverflow)
    }

    private companion object {
        // Longer than two lines anywhere (whatever the test's fonts measure), so each shows all its lines of it.
        const val LONG = "US: Northbridge News 4 (WNBN) Detroit HD East Coast Feed with Local Weather and Traffic (backup stream)"
    }
}
