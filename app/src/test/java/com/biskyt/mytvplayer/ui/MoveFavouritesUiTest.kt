package com.biskyt.mytvplayer.ui

import android.content.pm.PackageManager
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.VodFilter
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.settle
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.common.FavouriteList
import com.biskyt.mytvplayer.ui.common.FavouriteMover
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

/** Moving a favourite: from its options, with the arrows, OK keeping the new order and Back the old one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class MoveFavouritesUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var playlistId = 0L

    @Before
    fun setUp() = runBlocking {
        playlistId = app.container.addHomeTv(provider, vod = true)
        // Channel One, Arena, Kite Kidz; Dune then Paddington 2.
        listOf(101L, 102L, 103L).forEach { app.container.channels.setFavourite(playlistId, it, true) }
        listOf(501L, 502L).forEach { app.container.vod.setFavourite(playlistId, CAT_MOVIE, it, true) }
    }

    @After
    fun tearDown() = provider.close()

    private var backDispatcher: androidx.activity.OnBackPressedDispatcher? = null

    private fun show(start: Screen): Navigator {
        val navigator = navigators.new(start)
        compose.setContent {
            backDispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } }
        }
        return navigator
    }

    /** The remote's Back, as the activity gets it. */
    private fun back() {
        compose.runOnUiThread { backDispatcher!!.onBackPressed() }
        compose.waitForIdle()
    }

    private fun waitFor(text: String) = compose.waitForText(text, stepMs = 50)

    private fun order(type: String) = runBlocking { app.container.favourites.order(playlistId, type) }

    private fun waitForOrder(type: String, expected: List<Long>) = compose.waitAdvancingClock(stepMs = 50) { order(type) == expected }

    /** Holds OK on the card showing [text] and chooses Move. */
    private fun move(text: String) {
        compose.onAllNodes(hasText(text, substring = true) and hasClickAction())[0].performSemanticsAction(SemanticsActions.OnLongClick)
        waitFor("Move")
        compose.onNode(hasText("Move") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("Back to cancel")
    }

    private fun focused(text: String) =
        compose.onAllNodes(hasClickAction() and isFocused() and hasAnyDescendant(hasText(text, substring = true)))
            .fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodes(hasText(text, substring = true) and isFocused()).fetchSemanticsNodes().isNotEmpty()

    @OptIn(ExperimentalTestApi::class)
    private fun press(key: Key) {
        compose.onAllNodes(isRoot())[0].performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun `on Home, a favourite channel moves along its row and stays there with OK`() {
        show(Screen.Home)
        waitFor("KITE KIDZ")
        move("CHANNEL ONE HD")
        press(Key.DirectionRight)
        waitForOrder(CAT_LIVE, listOf(102L, 101L, 103L))
        press(Key.DirectionRight)
        waitForOrder(CAT_LIVE, listOf(102L, 103L, 101L))
        press(Key.DirectionCenter)
        compose.waitAdvancingClock(stepMs = 50) {
            compose.onAllNodes(hasText("Back to cancel", substring = true)).fetchSemanticsNodes().isEmpty()
        }
        // Focus stays on the channel just placed.
        compose.waitAdvancingClock(stepMs = 50) { focused("CHANNEL ONE HD") }
        // Moving is over: the arrows move focus again, not the channel.
        press(Key.DirectionLeft)
        compose.waitAdvancingClock(stepMs = 50) { true }
        waitForOrder(CAT_LIVE, listOf(102L, 103L, 101L))
    }

    /**
     * The owner, 2026-12-28: on a long row, the tile being moved could go off the screen. And 2026-12-30: it went to the
     * screen's edge, so the next place did not show. It must be where the focus is when it moves along the row.
     */
    @Test
    fun `on Home, a favourite moved along a long row scrolls it as the focus does, both ways`() {
        // As on a TV, whose lists keep the card with focus about a third of the way along.
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        val more = (111L..121L).toList()
        provider.streams += more.map { FakeProvider.Stream(it, it.toInt(), "UK: EXTRA $it", "1", null) }
        runBlocking {
            app.container.playlists.syncChannels(playlistId)
            more.forEach { app.container.channels.setFavourite(playlistId, it, true) }
        }
        show(Screen.Home)
        waitFor("KITE KIDZ")
        val steps = List(13) { Key.DirectionRight } + List(13) { Key.DirectionLeft }
        compose.onAllNodes(hasText("CHANNEL ONE HD", substring = true) and hasClickAction())[0].requestFocus()
        val focusAt = steps.map { key ->
            press(key)
            compose.settle()
            compose.onNode(hasClickAction() and isFocused()).fetchSemanticsNode().positionInRoot.x
        }
        move("CHANNEL ONE HD")
        val screen = compose.onAllNodes(isRoot())[0].fetchSemanticsNode().size.width
        steps.forEachIndexed { i, key ->
            press(key)
            compose.settle()
            val tile = compose.onAllNodes(hasText("CHANNEL ONE HD", substring = true) and hasClickAction())[0].fetchSemanticsNode()
            val x = tile.positionInRoot.x
            assertEquals("step ${i + 1}", focusAt[i], x, 1.5f)
            // The next place shows, up to the last of the 12 that the row has.
            if (i < 10) assertTrue("step ${i + 1}: $x of $screen", x + tile.size.width * 2 <= screen)
            assertTrue("step ${i + 1} has focus", focused("CHANNEL ONE HD"))
        }
        assertEquals(
            listOf(101L, 102L, 103L) + more,
            app.container.movedOrders.of(FavouriteList(playlistId, CAT_LIVE))?.ids ?: order(CAT_LIVE)
        )
    }

    /** Where the card with [text] is across the screen. */
    private fun left(text: String) = compose.onAllNodes(hasText(text, substring = true))[0].fetchSemanticsNode().boundsInRoot.left

    /**
     * Runs [block] while a write holds the database, as a write of an update that takes long. The owner, 2026-12-24:
     * while the playlist updated, a favourite on Home did not move, and OK did not keep it in a new place. The move
     * waited for its own writes, which wait for the update's.
     */
    private fun whileDatabaseIsHeld(block: () -> Unit) {
        val inside = CompletableDeferred<Unit>()
        val letGo = CompletableDeferred<Unit>()
        val update = CoroutineScope(Dispatchers.IO).launch {
            app.container.db.withTransaction {
                app.container.db.playlists().setLastSync(playlistId, System.currentTimeMillis())
                inside.complete(Unit)
                letGo.await()
            }
        }
        try {
            runBlocking { inside.await() }
            block()
        } finally {
            letGo.complete(Unit)
            runBlocking { update.join() }
        }
    }

    @Test
    fun `on Home, a favourite moves at once while an update holds the database, and is stored after it`() {
        show(Screen.Home)
        waitFor("KITE KIDZ")
        whileDatabaseIsHeld {
            move("CHANNEL ONE HD")
            assertTrue(left("CHANNEL ONE HD") < left("ARENA"))
            press(Key.DirectionRight)
            compose.waitAdvancingClock(stepMs = 50) { left("ARENA") < left("CHANNEL ONE HD") && left("CHANNEL ONE HD") < left("KITE KIDZ") }
            press(Key.DirectionRight)
            compose.waitAdvancingClock(stepMs = 50) { left("KITE KIDZ") < left("CHANNEL ONE HD") }
            // OK keeps it there: nothing is stored yet, and it stays where it was put.
            press(Key.DirectionCenter)
            compose.waitAdvancingClock(stepMs = 50) {
                compose.onAllNodes(hasText("Back to cancel", substring = true)).fetchSemanticsNodes().isEmpty()
            }
            assertEquals(listOf(101L, 102L, 103L), order(CAT_LIVE))
            assertTrue(left("KITE KIDZ") < left("CHANNEL ONE HD"))
        }
        // The update's write ended: the new order is stored, and the row stays as it is.
        waitForOrder(CAT_LIVE, listOf(102L, 103L, 101L))
        compose.waitAdvancingClock(stepMs = 50) { true }
        assertTrue(left("ARENA") < left("KITE KIDZ") && left("KITE KIDZ") < left("CHANNEL ONE HD"))
    }

    @Test
    fun `a move kept while the database is held is stored also when Home closes before the write`() {
        val navigator = show(Screen.Home)
        waitFor("KITE KIDZ")
        whileDatabaseIsHeld {
            move("CHANNEL ONE HD")
            press(Key.DirectionRight)
            compose.waitAdvancingClock(stepMs = 50) { left("ARENA") < left("CHANNEL ONE HD") }
            press(Key.DirectionCenter)
            // Another tab: Home and its view model go, with the write still to come.
            compose.runOnUiThread { navigator.reset(Screen.Settings) }
            compose.waitAdvancingClock(stepMs = 50) { navigator.current.screen == Screen.Settings }
        }
        waitForOrder(CAT_LIVE, listOf(102L, 101L, 103L))
    }

    @Test
    fun `a move that is not stored yet counts for a screen that opens after it`() {
        show(Screen.Settings)
        val c = app.container

        // Two screens' movers, as Home has one and Live TV another (or Home again, after another tab).
        fun mover() = FavouriteMover(CoroutineScope(Dispatchers.Main.immediate), c.favourites, c.movedOrders) { playlistId }
        val first = mover()
        val second = mover()
        whileDatabaseIsHeld {
            compose.runOnUiThread { first.start(CAT_LIVE, 101) }
            compose.waitAdvancingClock(stepMs = 50) { first.moving != null }
            compose.runOnUiThread {
                first.step(1)
                first.save()
            }
            // The other screen shows the order as moved, and its own move counts from it.
            assertEquals(listOf(102L, 101L, 103L), second.arrangement(CAT_LIVE)?.ids)
            compose.runOnUiThread { second.start(CAT_LIVE, 103) }
            compose.waitAdvancingClock(stepMs = 50) { second.moving != null }
            compose.runOnUiThread {
                second.step(-1)
                second.save()
            }
            assertEquals(listOf(102L, 103L, 101L), first.arrangement(CAT_LIVE)?.ids)
            assertEquals(listOf(101L, 102L, 103L), order(CAT_LIVE))
        }
        waitForOrder(CAT_LIVE, listOf(102L, 103L, 101L))
    }

    @Test
    fun `a favourite added after a move that waited for the database has its place in the next move`() {
        runBlocking { app.container.channels.setFavourite(playlistId, 103, false) }
        show(Screen.Home)
        waitFor("ARENA")
        whileDatabaseIsHeld {
            move("CHANNEL ONE HD")
            press(Key.DirectionRight)
            compose.waitAdvancingClock(stepMs = 50) { left("ARENA") < left("CHANNEL ONE HD") }
            press(Key.DirectionCenter)
        }
        waitForOrder(CAT_LIVE, listOf(102L, 101L))
        // The order as moved is not kept for the next move: the new favourite is in it.
        runBlocking { app.container.channels.setFavourite(playlistId, 103, true) }
        waitForOrder(CAT_LIVE, listOf(102L, 101L, 103L))
        compose.waitAdvancingClock(stepMs = 50) { left("CHANNEL ONE HD") < left("KITE KIDZ") }
        move("KITE KIDZ")
        press(Key.DirectionLeft)
        waitForOrder(CAT_LIVE, listOf(102L, 103L, 101L))
        compose.waitAdvancingClock(stepMs = 50) { left("KITE KIDZ") < left("CHANNEL ONE HD") }
    }

    @Test
    fun `on Home, Back puts the row back as it was`() {
        show(Screen.Home)
        waitFor("KITE KIDZ")
        move("KITE KIDZ")
        press(Key.DirectionLeft)
        waitForOrder(CAT_LIVE, listOf(101L, 103L, 102L))
        back()
        waitForOrder(CAT_LIVE, listOf(101L, 102L, 103L))
    }

    @Test
    fun `in Live TV's Favourites, a channel moves up and down`() {
        show(Screen.Live(ChannelFilter.Favourites))
        waitFor("KITE KIDZ")
        move("CHANNEL ONE HD")
        press(Key.DirectionDown)
        waitForOrder(CAT_LIVE, listOf(102L, 101L, 103L))
        press(Key.DirectionCenter)
        waitForOrder(CAT_LIVE, listOf(102L, 101L, 103L))
    }

    @Test
    fun `outside Favourites, channels can't be moved`() {
        show(Screen.Live(ChannelFilter.All))
        waitFor("KITE KIDZ")
        compose.onAllNodes(hasText("KITE KIDZ", substring = true) and hasClickAction())[0]
            .performSemanticsAction(SemanticsActions.OnLongClick)
        waitFor("Hide channel")
        assertTrue(compose.onAllNodes(hasText("Move", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `in Movies' Favourites, a poster moves along the grid`() {
        show(Screen.Movies(VodFilter.Favourites))
        waitFor("Paddington 2")
        move("Paddington 2")
        press(Key.DirectionLeft)
        waitForOrder(CAT_MOVIE, listOf(502L, 501L))
        press(Key.DirectionCenter)
        waitForOrder(CAT_MOVIE, listOf(502L, 501L))
    }

    @Test
    fun `in Movies' Favourites, taking one off closes its options and focus moves on`() {
        show(Screen.Movies(VodFilter.Favourites))
        waitFor("Paddington 2")
        compose.onAllNodes(hasText("Paddington 2", substring = true) and hasClickAction())[0]
            .performSemanticsAction(SemanticsActions.OnLongClick)
        waitFor("Remove from watch list")
        compose.onNode(hasText("Remove from watch list")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock(stepMs = 50) { compose.onAllNodes(hasText("Paddington 2")).fetchSemanticsNodes().isEmpty() }
        compose.waitAdvancingClock(stepMs = 50) { focused("Dune") }
    }
}
