package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.focusedText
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
 * "Delete playlist" takes the playlist out at once, and its lists and guide go in the background (the owner,
 * 2026-12-24: the page said "Please wait" for a long time). What is left when the app closes goes at its next start.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class DeletePlaylistUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val db get() = app.container.db
    private var playlistId = 0L

    @Before
    fun setUp() = runBlocking {
        playlistId = app.container.addHomeTv(provider, guide = true)
    }

    @After
    fun tearDown() = provider.close()

    private fun channels() = db.openHelper.readableDatabase.query("SELECT count(*) FROM channel WHERE playlistId = $playlistId").use {
        it.moveToFirst()
        it.getInt(0)
    }

    private fun left() = runBlocking { db.playlists().deletedWithRows() + db.epg().sourcesOfDeleted() }

    @Test
    fun `the Delete button leaves the page at once, and the playlist's lists and guide go afterwards`() {
        assertTrue(channels() > 0)
        val navigator = navigators.new(Screen.PlaylistEdit(playlistId))
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Delete playlist")
        compose.onAllNodes(hasText("Delete playlist")).onLast().performSemanticsAction(SemanticsActions.OnClick)
        // No playlist is left: the first page.
        compose.waitAdvancingClock { navigator.current.screen == Screen.Welcome }
        assertTrue(runBlocking { app.container.playlists.allIds() }.isEmpty())
        assertEquals("no playlist is in use", 0L, runBlocking { app.container.settings.current().activePlaylistId })
        compose.waitAdvancingClock { left().isEmpty() }
        assertEquals(0, channels())
        assertTrue(runBlocking { db.epg().allSourceIds() }.isEmpty())
    }

    @Test
    fun `with another playlist left, a delete goes back to the list of playlists, with no page of the deleted one under it`() {
        runBlocking { app.container.playlists.add("Second TV", provider.url, "me", "secret") }
        val navigator = navigators.new(Screen.Live())
        listOf(Screen.Settings, Screen.Playlists, Screen.PlaylistEdit(playlistId)).forEach(navigator::push)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Delete playlist")
        compose.onAllNodes(hasText("Delete playlist")).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock { navigator.current.screen == Screen.Playlists }
        assertEquals(listOf(Screen.Home, Screen.Settings, Screen.Playlists), navigator.stack.map { it.screen })
        compose.waitAdvancingClock { compose.focusedText().contains("Second TV") }
        assertEquals(1, runBlocking { app.container.playlists.allIds() }.size)
    }

    @Test
    fun `with the playlists synced, a delete asks first, as it reaches the other TVs`() {
        val account = app.container.progressSync.account
        runBlocking {
            account.setPlaylistsToo(true)
            account.signIn("refresh", null)
        }
        compose.waitAdvancingClock { app.container.progressSync.syncsPlaylists }
        val navigator = navigators.new(Screen.PlaylistEdit(playlistId))
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Delete playlist")
        compose.onAllNodes(hasText("Delete playlist")).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("This also deletes the playlist on your other TVs that sync playlists.")
        compose.onAllNodes(hasText("Keep it")).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("Test connection")
        assertEquals(listOf(playlistId), runBlocking { app.container.playlists.allIds() })
        runBlocking { account.signOut() }
    }

    @Test
    fun `what a deleted playlist left when the app closed goes when the app starts`() {
        // As when the app closed straight after the delete: only the playlist itself is gone.
        runBlocking { app.container.playlists.remove(playlistId) }
        assertTrue(channels() > 0)
        assertEquals(listOf(playlistId), runBlocking { db.playlists().deletedWithRows() })
        compose.setContent { AppRoot() }
        compose.waitAdvancingClock { left().isEmpty() }
        assertEquals(0, channels())
    }
}
