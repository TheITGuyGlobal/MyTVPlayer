package com.biskyt.mytvplayer

import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.biskyt.mytvplayer.data.ChannelKinds
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.stopMainThreadEffects
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

/**
 * The app on a real Android: what the JVM-based tests can't show, such as Android's own regex engine (ICU), which
 * crashed M3U set-up in 0.9.5 while every JVM test passed. One test, as each needs a fresh install.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    // The composition on the main thread only, as in the app (see ComposeRules.kt). With the plain rule, a recomposition
    // ran on another thread now and then: "The current thread must have a looper!", or a broken slot table
    // (ArrayIndexOutOfBounds in CompositionImpl.dispose) as the activity closed.
    @get:Rule(order = 1)
    val compose = createUiComposeRule<MainActivity>()

    /** Stops the composition's queue once the activity has closed (the compose rule's own end), not before. */
    @get:Rule(order = 0)
    val stopEffects = object : ExternalResource() {
        override fun after() = stopMainThreadEffects()
    }

    /** Serves the playlist from the device itself, so the test needs no outside network. */
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setBody(PLAYLIST)
        }
        start()
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun a_fresh_install_sets_up_an_M3U_playlist() {
        waitFor(hasText("Add my TV provider"))
        click(hasText("Add my TV provider"))
        click(hasText("M3U playlist URL"))
        click(hasText("https://example.com/playlist.m3u"))
        waitFor(hasSetTextAction())
        compose.onNode(hasSetTextAction()).performTextInput(server.url("/playlist.m3u").toString())
        click(hasText("Continue"))
        // Downloaded and its groups read: its categories are offered.
        waitFor(hasText("Smoke Test News", substring = true))
        click(hasText("Continue"))
        // Then its channels are read, catch-up and all (the regex that crashed 0.9.5 runs here).
        val one = waitForChannel("Channel One {HD}")
        assertEquals(2, one.archiveDays)
        backInSettingsKeepsFocus()
    }

    /**
     * Back with the remote from a screen that a Settings row opened: that row has focus again (the owner, 2026-11-08,
     * on a real TV; the JVM tests passed).
     */
    private fun backInSettingsKeepsFocus() {
        val playback = hasText("Playback") and hasClickAction()
        click(hasContentDescription("Settings"))
        waitFor(playback)
        compose.onNode(playback).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFor(isFocused() and hasText("Playback", substring = true))
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor(hasText("Skip back", substring = true)) { "OK on Playback did not open it. ${screen()}" }
        press(KeyEvent.KEYCODE_BACK)
        // The Playback screen gone, Settings shown again.
        compose.waitUntil(WAIT_MS) { compose.onAllNodes(hasText("Skip back", substring = true)).fetchSemanticsNodes().isEmpty() }
        waitFor(playback)
        waitFor(isFocused() and hasText("Playback", substring = true) and hasClickAction(), FOCUS_MS) {
            "Back in Settings, focus is on: ${compose.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config }}"
        }
    }

    /**
     * Presses [key] on the remote, once the app's window has the device's focus. Android gives a key to the window that
     * has the focus, and refuses a test's key to another app's window: "Injecting to another application requires
     * INJECT_EVENTS permission" (Android TV 7.1 in CI, 2026-12-23, one run in about 90). An item's own focus does not
     * tell: Compose gives it with or without the window's. A failure names the window that has the focus.
     */
    private fun press(key: Int) = try {
        compose.waitUntil(WAIT_MS) { compose.activity.hasWindowFocus() }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(key)
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("The app's window did not get the focus. ${focusedWindow()}", e)
    } catch (e: SecurityException) {
        throw AssertionError("Another app's window took the key. ${focusedWindow()}", e)
    }

    /** The window that has the device's focus, from Android's own list (a short note if that cannot be read). */
    private fun focusedWindow(): String = runCatching {
        // All of "dumpsys window": the focus lines are in its "windows" part up to Android 9, and in "displays" after.
        val dump = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys window")
        ParcelFileDescriptor.AutoCloseInputStream(dump).bufferedReader()
            .useLines { lines -> lines.filter { "mCurrentFocus" in it || "mFocusedApp" in it }.joinToString { it.trim() } }
            .ifEmpty { "Android's list names no window with the focus." }
    }.getOrElse { "The windows could not be read: $it" }

    /** The channel once the playlist's channels are stored (they download in the background, after set-up). */
    private fun waitForChannel(name: String): ChannelEntity {
        val c = InstrumentationRegistry.getInstrumentation().targetContext.container
        var found: ChannelEntity? = null
        compose.waitUntil(WAIT_MS) {
            found = runBlocking {
                c.playlists.allIds().firstNotNullOfOrNull { c.db.channels().search(it, name, 1, ChannelKinds.ALL.values).firstOrNull() }
            }
            found != null
        }
        return found!!
    }

    /**
     * What a failed wait saw: the screen's tree, with its words and the item that has focus. If the screen cannot be read
     * (the app crashed), a short note, so the wait's own failure is still reported.
     */
    private fun screen() = runCatching {
        // Short first, as the test report cuts long messages: the item with focus, and the words on screen.
        val focused = compose.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.Text) }
        val words = compose.onAllNodes(hasAnyText()).fetchSemanticsNodes().flatMap {
            it.config.getOrNull(SemanticsProperties.Text).orEmpty()
        }
        val typed = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().map {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text
        }
        val all = words.joinToString(" | ")
        // Both ends: a form's message is after its long help text.
        val short = if (all.length > SHORT) all.take(SHORT / 2) + " … " + all.takeLast(SHORT / 2) else all
        "Focus on: $focused. Typed: $typed. Words: $short. Tree: " + compose.onAllNodes(isRoot()).printToString()
    }.getOrElse { "The screen could not be read: $it" }

    private fun hasAnyText() = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

    private fun waitFor(
        matcher: SemanticsMatcher,
        timeoutMs: Long = WAIT_MS,
        failure: () -> String = {
            "Not shown: $matcher. ${screen()}"
        }
    ) = try {
        compose.waitUntil(timeoutMs) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError(failure(), e)
    }

    private fun click(matcher: SemanticsMatcher) {
        waitFor(matcher and hasClickAction())
        compose.onNode(matcher and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    private companion object {
        /** How much of the screen's words a failure says first. */
        const val SHORT = 1_000

        /** Generous: an emulator on a shared CI runner can be slow. */
        const val WAIT_MS = 30_000L

        /** Focus is given back within a few frames: three seconds is plenty, even on a slow emulator. */
        const val FOCUS_MS = 3_000L

        /** The attributes the app reads, catch-up included, so each of its regexes runs on Android's engine. */
        val PLAYLIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="One.uk" tvg-name="One" tvg-logo="http://logo.example/one.png" tvg-country="GB" tvg-language="English" group-title="Smoke Test News" catchup="append" catchup-days="2" catchup-source="?utc={utc}&lutc={lutc}&d={duration:60}" http-user-agent="SmokeTest/1.0",Channel One {HD}
            http://stream.example/one.m3u8
            #EXTINF:-1 tvg-id="Two.uk" group-title="Smoke Test Films",Channel Two
            #EXTVLCOPT:http-referrer=http://ref.example/
            http://stream.example/two.ts
        """.trimIndent()
    }
}
