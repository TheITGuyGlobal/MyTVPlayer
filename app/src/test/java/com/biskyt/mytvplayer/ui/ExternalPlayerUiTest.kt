package com.biskyt.mytvplayer.ui

import android.content.Intent
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.net.ProxySettings
import com.biskyt.mytvplayer.core.net.ProxyType
import com.biskyt.mytvplayer.data.db.withProxy
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.ui.player.VodPlayerViewModel
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** "External player" (issue 110): films open in another app, but never past a playlist's proxy. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class ExternalPlayerUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val page by lazy { Screen.MovieDetails(playlistId, 501) }
    private var playlistId = 0L

    @Before
    fun setUp() = runBlocking {
        playlistId = app.container.addHomeTv(provider, vod = true)
        app.container.settings.update { it.copy(externalPlayer = true) }
    }

    @After
    fun tearDown() = provider.close()

    private fun playFilm(): Navigator {
        val navigator = navigators.new(page)
        navigator.push(Screen.VodPlayer(playlistId, 501))
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        return navigator
    }

    @Test
    fun `a film opens in another app, and the film's page shows again`() {
        val navigator = playFilm()
        compose.waitAdvancingClock { navigator.current.screen == page }
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW to "video/*", opened.action to opened.type)
        val film = runBlocking { app.container.run { vod.movieUrl(playlists.get(playlistId)!!, vod.movie(playlistId, 501)!!) } }
        assertEquals(film, opened.dataString)
    }

    @Test
    fun `with no other app for it, the film plays here`() {
        shadowOf(app).checkActivities(true)
        playsHere()
    }

    @Test
    fun `with a playlist proxy, the film plays here`() {
        runBlocking {
            val p = app.container.playlists.get(playlistId)!!
            app.container.db.playlists().upsert(p.withProxy(ProxySettings(ProxyType.HTTP, "proxy.example", 8080)))
        }
        playsHere()
    }

    private fun playsHere() {
        val navigator = playFilm()
        val vm = ViewModelProvider(navigator.current)[VodPlayerViewModel::class.java]
        compose.waitAdvancingClock { vm.engine?.player?.currentMediaItem != null }
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
