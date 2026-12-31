package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher.Companion.keyIsDefined
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.data.VodFilter
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.FakeTmdb
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.settle
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForEnabled
import com.biskyt.mytvplayer.testutil.waitForFocus
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.common.Tab
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A card's options are the same on every screen (the owner, 2026-12-30): Home, the grids, Search, TMDB's pages and the TV guide. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class VodOptionsUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val tmdb = FakeTmdb()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var playlistId = 0L
    private lateinit var navigator: Navigator

    @Before
    fun setUp() = runBlocking {
        // Suggested by TMDB for Line of Duty.
        provider.series += Triple(FakeTmdb.BODYGUARD, "UK - Bodyguard", "20")
        playlistId = app.container.addHomeTv(provider, vod = true)
        tmdb.use(app.container)
        app.container.settings.update { it.copy(downloads = true) }
        // Dune and Line of Duty.
        app.container.vod.setFavourite(playlistId, CAT_MOVIE, 501, true)
        app.container.vod.setFavourite(playlistId, CAT_SERIES, 77, true)
    }

    @After
    fun tearDown() {
        provider.close()
        tmdb.close()
    }

    private fun show(start: Screen) {
        navigator = navigators.new(start)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
    }

    private fun card(title: String) = hasText(title) and keyIsDefined(SemanticsActions.OnLongClick)

    private fun openOptions(title: String) {
        compose.waitForText(title)
        // As with the remote: the card has the focus while OK is held.
        compose.onAllNodes(card(title))[0].performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onAllNodes(card(title))[0].performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForText("Cast and crew")
    }

    /** The options shown: each one's label, without the help under it. */
    private fun labels() = compose.onAllNodes(hasClickAction() and hasAnyAncestor(isDialog())).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.first()?.text }

    /** The options of [title]'s card on [screen], which is opened over the screen before it. */
    private fun options(screen: Screen, title: String): List<String> {
        compose.runOnUiThread { navigator.push(screen) }
        openOptions(title)
        compose.waitForText("Remove from watch list")
        compose.waitForEnabled("More like this")
        return labels()
    }

    private fun grid(type: String) = if (type == CAT_MOVIE) Screen.Movies(VodFilter.All) else Screen.Series(VodFilter.All)

    private fun assertSameOptions(type: String, title: String, downloads: Boolean) {
        show(Screen.Settings)
        val search = options(Screen.Search(title.lowercase()), title) // not the text of the search box
        assertEquals(downloads, "Download" in search)
        assertEquals(search, options(grid(type), title))
        compose.runOnUiThread { navigator.push(Screen.Home) }
        // The row of favourites is below the first screen, and comes in after the others.
        val page = compose.onNode(hasScrollToNodeAction() and keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val row = if (type == CAT_MOVIE) R.string.home_watch_list_movies else R.string.home_watch_list_series
        compose.waitAdvancingClock(stepMs = 50) { page.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](row) >= 0 }
        page.performScrollToNode(hasText(appString(row)))
        openOptions(title)
        compose.waitForEnabled("More like this")
        // Home's rows of favourites have an order of their own.
        assertEquals(search, labels() - "Move")
    }

    @Test
    fun `a film has the same options in Search, in Movies and on Home`() = assertSameOptions(CAT_MOVIE, "Dune", downloads = true)

    @Test
    fun `a series has the same options in Search, in Series and on Home`() =
        assertSameOptions(CAT_SERIES, "Line of Duty", downloads = false)

    @Test
    fun `a title in the playlist has the same options on More like this and on a person's page`() {
        show(Screen.Settings)
        val film = options(Screen.Search("dune"), "Dune")
        val person = Screen.Person(playlistId, FakeTmdb.PERSON, "Timothée Chalamet", null, null, "Dune", Tab.MOVIES)
        assertEquals(film, options(person, "Dune"))
        compose.runOnUiThread { navigator.push(person) }
        // A title that the playlist does not have: no options.
        compose.waitAdvancingClock { labels().isEmpty() }
        compose.waitForText("Little Women")
        compose.onAllNodes(card("Little Women"))[0].performSemanticsAction(SemanticsActions.OnLongClick)
        compose.settle()
        assertEquals(emptyList<String>(), labels())
        runBlocking { app.container.vod.setFavourite(playlistId, CAT_SERIES, FakeTmdb.BODYGUARD, true) }
        val series = options(Screen.Search("bodyguard"), "Bodyguard")
        assertEquals(series, options(Screen.MoreLike(playlistId, 31917, series = true, "Line of Duty", Tab.SERIES), "Bodyguard"))
    }

    @Test
    fun `back from a screen that an option opened, the focus is on the card, without its options`() {
        // "du": Line of Duty too, which was opened before.
        show(Screen.Search("du"))
        compose.waitForText("Line of Duty")
        compose.onNode(card("Line of Duty")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock { compose.onAllNodes(hasTestTag("unwatched-badge")).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { navigator.pop() }
        for (screen in listOf(null, grid(CAT_MOVIE))) {
            screen?.let { compose.runOnUiThread { navigator.push(it) } }
            openOptions("Dune")
            compose.waitForEnabled("More like this")
            compose.onNode(hasText("More like this") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            // Until the page shows: before that, the screen under it is still there.
            compose.waitForText("Suggested by TMDB")
            compose.runOnUiThread { navigator.pop() }
            compose.waitForFocus("Dune")
            assertEquals(emptyList<String>(), labels())
        }
    }

    @Test
    fun `a programme found has the TV guide's options, with what the guide says and Find`() {
        runBlocking {
            provider.nowProgramme = mapOf(
                "one.uk" to "<title>Line of Duty</title><desc>A new case.</desc><category>Drama</category>" +
                    "<episode-num system=\"xmltv_ns\">0.1.</episode-num>"
            )
            app.container.epg.importAll(listOf(playlistId))
        }
        show(Screen.Search("Line of Duty"))
        compose.waitForText("On TV")
        compose.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("CHANNEL ONE HD", substring = true))
        compose.onAllNodes(card("Line of Duty") and hasText("CHANNEL ONE HD", substring = true))[0]
            .performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForText("Change guide source…")
        compose.waitForText("A new case.")
        compose.waitForText("Find series")
        compose.onNode(hasText("Find series") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock { navigator.current.screen is Screen.SeriesDetails }
        assertEquals(Screen.SeriesDetails(playlistId, 77, season = 1, episode = 2), navigator.current.screen)
    }
}
