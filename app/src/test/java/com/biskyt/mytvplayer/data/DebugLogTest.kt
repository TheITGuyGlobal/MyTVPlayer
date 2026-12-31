package com.biskyt.mytvplayer.data

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.eventually
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.ui.AppRoot
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** On Android 9, where the file is in the app's own folder: Robolectric has no Downloads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class DebugLogTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    @Before
    fun setUp() {
        // The app's shared folder stays from one test to the next.
        File(DebugLog.path(app)).delete()
    }

    @After
    fun tearDown() {
        DebugLog.stop()
        await { logThreads() == 0 }
    }

    private fun saved() = File(DebugLog.path(app)).takeIf { it.exists() }?.readText().orEmpty()

    /** The file that the log writes to while it runs. */
    private fun kept() = File(app.filesDir, "debug-log.txt").apply { createNewFile() }

    private fun logThreads() = Thread.getAllStackTraces().keys.count { it.name.startsWith("debug-") && it.isAlive }

    /** Waits in real time for the log's own threads. */
    private fun await(what: () -> Boolean) = runBlocking { eventually("logged", what) }

    @Test
    fun `while it is off, no line is made, and nothing runs`() {
        DebugLog.add { error("made") }
        DebugLog.step({ error("made") }) { }
        await { logThreads() == 0 }
    }

    @Test
    fun `it saves the steps, a failure without its address, and a freeze`() {
        DebugLog.start(app)
        DebugLog.step({ "Update" }) { }
        runCatching {
            DebugLog.step({
                "LIVE: download"
            }) { throw IOException("http://tv.example/get?password=secret", IllegalStateException("secret")) }
        }
        DebugLog.step({ "Guide 1: download" }) { Result.failure<Unit>(IOException("http://tv.example")) }
        // The paused main looper does not answer until it is run.
        await { "FREEZE, during" in kept().readText() }
        shadowOf(Looper.getMainLooper()).idle()
        DebugLog.stop()
        await { "END" in saved() }

        val text = saved()
        assertTrue(text, Regex("> Update\n.*< Update: \\d+ ms\n").containsMatchIn(text))
        assertTrue(
            text,
            Regex("< LIVE: download: \\d+ ms, FAILED: java.io.IOException < java.lang.IllegalStateException").containsMatchIn(text)
        )
        assertTrue(text, Regex("< Guide 1: download: \\d+ ms, FAILED: java.io.IOException").containsMatchIn(text))
        assertFalse(text, "secret" in text || "example" in text)
        assertTrue(text, Regex("FREEZE, during \\[]\n +at ").containsMatchIn(text))
        await { logThreads() == 0 }
    }

    @Test
    fun `an update that runs while the app is left and opened again ends in the new log`() {
        DebugLog.start(app)
        DebugLog.step({ "Update" }) {
            DebugLog.stop()
            DebugLog.start(app)
        }
        DebugLog.stop()
        await { "< Update" in saved() }
    }

    @Test
    fun `the log of a run that a crash cut short is saved at the next start`() {
        kept().writeText("cut short\n")
        DebugLog.start(app)
        await { "cut short" in saved() }
    }

    @Test
    fun `the setting starts the log and names the screens, and ends it when it is turned off`() {
        compose.setContent { AppRoot() }
        compose.waitForIdle()
        assertNull(DebugLog.session)

        fun set(on: Boolean) = runBlocking { app.container.settings.update { it.copy(debugLogs = on) } }
        set(true)
        compose.waitAdvancingClock { DebugLog.session != null }
        compose.waitForIdle()
        set(false)
        compose.waitAdvancingClock { DebugLog.session == null }
        await { "SCREEN Welcome" in saved() }
    }
}
