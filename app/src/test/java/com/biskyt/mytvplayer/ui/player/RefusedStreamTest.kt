package com.biskyt.mytvplayer.ui.player

import android.os.Looper
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.player.PlaybackEngine
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.fakeTs
import com.biskyt.mytvplayer.testutil.sinkRenderers
import com.biskyt.mytvplayer.ui.Screen
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A provider that refuses a stream: it has no recording (404), or it allows one stream at a time and still counts the
 * last one (401). The owner's trial accounts, 2026-12-27.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class RefusedStreamTest {
    // The app's main dispatcher for tests, as the other tests of view models have it.
    @get:Rule val compose = createUiComposeRule()
    private val provider = FakeProvider().apply { catchupFile = fakeTs(FILE_S) }
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var playlistId = 0L
    private val start = (System.currentTimeMillis() - 30 * 60_000L).let { it - it % 60_000 }
    private val players = mutableListOf<PlaybackViewModel>()

    @Before
    fun setUp() = runBlocking {
        PlaybackEngine.renderersForTests = sinkRenderers
        playlistId = app.container.addHomeTv(provider)
    }

    @After
    fun tearDown() {
        players.forEach { it.engine?.release() }
        PlaybackEngine.renderersForTests = null
        provider.close()
    }

    private fun catchup() = CatchupPlayerViewModel(app.container, app, Screen.CatchupPlayer(playlistId, 101, start)).also { players += it }

    private fun live() = PlayerViewModel(app.container, app, Screen.Player(playlistId, 101, ChannelFilter.All)).also { players += it }

    /** Runs the app on, [stepMs] of its time for each look, until [done]. */
    private fun until(what: String, stepMs: Long = 100, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!done()) {
            if (System.currentTimeMillis() > end) fail("$what: error ${players.last().error}, asked ${streams()}")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(stepMs))
            Thread.sleep(5)
        }
    }

    private fun streams() = provider.requests.map { it.substringBefore('?') }.filter {
        it.startsWith("/timeshift/") ||
            it.startsWith("/live/")
    }

    @Test
    fun `a recording that does not exist is said at once, and not asked for again`() {
        provider.refuses = { path -> 404.takeIf { path.startsWith("/timeshift/") } }
        val vm = catchup()
        until("no error") { vm.error != null }
        assertEquals("This programme has no recording.", vm.error!!.message)
        assertTrue(vm.error!!.reason, vm.error!!.reason!!.contains("error 404"))
        // Longer than the usual tries take.
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)) }
        assertEquals(streams().toString(), 1, streams().size)
    }

    @Test
    fun `a stream that played and then is missing is asked for again, as after any drop-out`() {
        val vm = catchup()
        until("does not play") { vm.hasPlayed }
        provider.refuses = { 404 }
        val before = streams().size
        val dropOut = PlaybackException("dropped", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        compose.runOnUiThread { vm.engine!!.onStalled(dropOut) }
        until("not asked again") { streams().size >= before + 2 }
        assertNull(vm.error)
    }

    @Test
    fun `an empty recording is no recording`() {
        provider.catchupFile = ByteArray(0)
        val vm = catchup()
        until("no error") { vm.error != null }
        assertEquals("This programme has no recording.", vm.error!!.message)
    }

    @Test
    fun `catch-up waits while the provider refuses another stream, and then plays by itself`() {
        provider.refuses = { path -> 401.takeIf { path.startsWith("/timeshift/") } }
        val vm = catchup()
        // More tries than another failure gets.
        until("not asked again") { streams().size >= 6 }
        assertTrue(vm.waitingForProvider)
        assertNull(vm.error)
        provider.refuses = { null }
        until("does not play") { vm.engine?.player?.playbackState == Player.STATE_READY }
        assertFalse(vm.waitingForProvider)
    }

    @Test
    fun `a provider that goes on refusing gets an error in the end`() {
        provider.refuses = { path -> 401.takeIf { path.startsWith("/timeshift/") } }
        val vm = catchup()
        until("no error", stepMs = 500) { vm.error != null }
        assertFalse(vm.waitingForProvider)
        assertTrue(vm.error!!.reason, vm.error!!.reason!!.contains("only one stream at a time"))
        assertTrue(streams().toString(), streams().size > 10)
    }

    @Test
    fun `live TV waits too soon after catch-up, and at other times says at once that it is refused`() {
        provider.refuses = { path -> 401.takeIf { path.startsWith("/live/") } }
        val refused = live()
        until("no error") { refused.error != null }
        assertFalse(refused.waitingForProvider)

        app.container.catchup.noteAsked(playlistId)
        val waits = live()
        until("does not wait") { waits.waitingForProvider }
        assertNull(waits.error)
    }

    private companion object {
        const val FILE_S = 60
    }
}
