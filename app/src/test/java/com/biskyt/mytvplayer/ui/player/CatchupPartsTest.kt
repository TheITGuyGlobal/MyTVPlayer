package com.biskyt.mytvplayer.ui.player

import android.os.Looper
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.player.TsTimes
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
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
 * Catch-up's skips with a stream that plays (see fakeTs and sinkRenderers), from a provider that works as the owner's
 * does: its address redirects to the file's own address. The owner, 2026-12-24: after a large skip, a skip of 30 s went
 * back to the place of the large skip. The provider had refused a request that came soon after another, and after one
 * such failure every stream of the screen started at the start of its minute.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class CatchupPartsTest {
    // The app's main dispatcher for tests, as the other tests of view models have it.
    @get:Rule val compose = createUiComposeRule()
    private val provider = FakeProvider().apply { catchupFile = fakeTs(FILE_S) }
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var playlistId = 0L

    /** The minute that the first stream starts at: half an hour ago (FakeProvider has catch-up then). */
    private val start = (System.currentTimeMillis() - 30 * MINUTE).let { it - it % MINUTE }
    private var vm: CatchupPlayerViewModel? = null

    @Before
    fun setUp() = runBlocking {
        PlaybackEngine.renderersForTests = sinkRenderers
        playlistId = app.container.addHomeTv(provider)
    }

    @After
    fun tearDown() {
        vm?.engine?.release()
        PlaybackEngine.renderersForTests = null
        provider.close()
    }

    /** The catch-up player from [s] seconds after [start]. For it, now is the file's end, so the file is as long as the time it covers. */
    private fun open(s: Int) = CatchupPlayerViewModel(
        app.container,
        app,
        Screen.CatchupPlayer(playlistId, 101, start + s * 1_000L),
        clock = { start + FILE_S * 1_000L }
    ).also { vm = it }

    /** Runs the app and the player on until [done], for 30 s of real time at the most. */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            if (System.currentTimeMillis() > end) fail("$what: ${state()}")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(5)
        }
    }

    private fun state() = vm?.let {
        "state ${it.engine?.player?.playbackState}, at ${(it.position() - start) / 1_000.0} s, error ${it.error}, asked ${provider.catchupAsked}"
    }

    /** The stream plays, from within a second and a half of [s] seconds after [start]. */
    private fun untilAt(s: Int) = until("not playing from $s s") {
        val vm = vm!!
        vm.engine?.player?.playbackState == Player.STATE_READY && vm.position() - start in s * 1_000L - 1_500..s * 1_000L + 1_500
    }

    /** The user skips to [s] seconds after [start]. Returns the requests that the skip made. */
    private fun skipTo(s: Int): List<String> {
        val vm = vm!!
        val before = provider.catchupAsked.size
        val span = start..start + FILE_S * 1_000L
        vm.scrubTo(span, s * 1_000f / (span.last - span.first))
        until("the skip did not start") { vm.scrubMs == null && provider.catchupAsked.size > before }
        untilAt(s)
        return provider.catchupAsked.drop(before)
    }

    private fun fromProvider(asked: List<String>) = asked.filter { it.startsWith("provider") }

    @Test
    fun `a stream asks the provider's address once, and each skip is one request to the file, the first one too`() {
        open(20)
        untilAt(20)
        val asked = provider.catchupAsked.toList()
        // The file's start (through the provider), its end (for the length) and its start again, then the place of the
        // second asked for.
        assertEquals(asked.toString(), 1, fromProvider(asked).size)
        assertEquals(asked.toString(), 5, asked.size)
        assertTrue(asked.toString(), asked.last().startsWith("file from ") && !asked.last().endsWith(" 0"))
        // Each skip is one request to the file, also a skip straight after another one.
        for (to in listOf(80, 110, 140, 45, 75)) {
            val skip = skipTo(to)
            assertEquals("to $to s: $skip", 1, skip.size)
            assertTrue("to $to s: $skip", skip.single().startsWith("file from "))
        }
    }

    @Test
    fun `a provider that refuses a second request for a stream does not stop the stream, nor its skips`() {
        provider.catchupOnce = true
        open(20)
        untilAt(20)
        skipTo(80)
        skipTo(110)
        assertEquals(provider.catchupAsked.toString(), 1, fromProvider(provider.catchupAsked).size)
    }

    @Test
    fun `one failure straight after a skip does not turn the skips off for as long as the screen is open`() {
        open(0)
        untilAt(0)
        // The stream's file fails from inside it: the skip fails, and a new stream opens at the moment asked for.
        provider.catchupFailsInside = provider.catchupAsked.first().removePrefix("provider ").substringBefore(" from")
        skipTo(70)
        // It plays on for a while: what failed has passed.
        until("did not play on") { vm!!.position() - start > 85_000 }
        val asked = skipTo(120)
        assertEquals(asked.toString(), listOf<String>(), fromProvider(asked))
        assertEquals(asked.toString(), 1, asked.size)
    }

    /** What the file's clock is at the start of the first stream's minute. */
    private val clockAtStart = 10 * HOUR

    /** The true time (from [start]) of the recording that a provider's address names, for recordings an hour ahead of UTC. */
    private fun recorded(path: String) =
        LocalDateTime.parse(path.split('/').let { it[it.size - 2] }, DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm"))
            .toInstant(ZoneOffset.UTC).toEpochMilli() - HOUR - start

    /** The channel played live just now, with live TV's clock. */
    private fun playedLive() = runBlocking {
        app.container.catchup.noteLive(channel(), TsTimes.Start(clockAtStart + System.currentTimeMillis() - start))
    }

    private suspend fun channel() = app.container.channels.get(playlistId, 101)!!

    /** The minutes from [start] that the provider was asked for, in UTC. */
    private fun minutesAsked() = fromProvider(provider.catchupAsked).map { (recorded(it.split(' ')[1]) + HOUR) / MINUTE }

    private fun shiftKept() = runBlocking { app.container.settings.catchupShift(playlistId) }

    @Test
    fun `recordings an hour away from the provider's clock play at the time asked for, and the next stream too`() {
        provider.catchupFileOf = { fakeTs(FILE_S, clockAtStart + recorded(it)) }
        playedLive()
        open(20)
        until("not corrected") { minutesAsked().size == 2 }
        untilAt(20)
        assertEquals(listOf(0L, 60L), minutesAsked())
        vm!!.engine!!.release()
        open(80)
        untilAt(80)
        assertEquals(listOf(0L, 60L, 61L), minutesAsked())
        // The playlist's other channels use it only once a second channel agrees.
        assertEquals(0L, shiftKept())
        runBlocking { app.container.catchup.rememberShift(channel().copy(streamId = 102), HOUR) }
        assertEquals(HOUR, shiftKept())
    }

    @Test
    fun `a corrected address with no recording goes back to the one before, and a pause stays`() {
        // Looks like an hour too early, but there is nothing an hour later.
        provider.catchupFileOf = { fakeTs(FILE_S, clockAtStart - HOUR) }
        provider.refuses = { path -> if (path.startsWith("/timeshift/") && recorded(path) == 0L) 404 else null }
        playedLive()
        open(20)
        until("no player") { vm!!.engine?.currentUrl != null }
        vm!!.engine!!.player.pause()
        until("not taken back") { minutesAsked().size == 2 }
        untilAt(20)
        assertEquals(listOf(0L, 0L), minutesAsked())
        assertEquals(null, vm!!.error)
        assertTrue(!vm!!.engine!!.player.playWhenReady)
    }

    @Test
    fun `recordings that do not keep live TV's clock play as the provider's clock says`() {
        // Each one starts with the same clock, which looks like an hour too early.
        provider.catchupFileOf = { fakeTs(FILE_S, clockAtStart - HOUR) }
        playedLive()
        open(20)
        until("not taken back") { minutesAsked().size == 3 }
        untilAt(20)
        assertEquals(listOf(0L, 60L, 0L), minutesAsked())
        assertEquals(0L, shiftKept())
    }

    @Test
    fun `the user's own correction is used, and not checked`() {
        provider.catchupFileOf = { fakeTs(FILE_S, clockAtStart + recorded(it)) }
        runBlocking { app.container.playlists.run { update(get(playlistId)!!.copy(catchupShiftMin = 120)) } }
        playedLive()
        open(20)
        untilAt(20)
        assertEquals(listOf(120L), minutesAsked())
    }

    @Test
    fun `live TV notes its clock for the channel's catch-up`() {
        provider.liveFile = fakeTs(30, clockAtStart + 30 * MINUTE)
        val live = PlayerViewModel(app.container, app, Screen.Player(playlistId, 101, ChannelFilter.All))

        // The file of the minute [start] is half an hour old, and an hour's difference in its clock is found.
        fun shift(ms: Long) = runBlocking { app.container.catchup.shiftFor(channel(), clockAtStart - ms, start) }
        try {
            until("no clock noted") { shift(0) != null }
            assertEquals(listOf(0L, HOUR), listOf(shift(0), shift(HOUR)))
            // Opened again (a reconnect), the stream's clock is read again.
            val engine = live.engine!!
            val first = engine.startClock
            engine.player.stop()
            engine.reopen()
            until("the clock is not read again") { engine.startClock.let { it != null && it !== first } }
        } finally {
            live.engine?.release()
        }
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val MINUTE = 60_000L

        /** The file's length: its last 2 minutes are live for the player, and it skips in the rest. */
        const val FILE_S = 300
    }
}
