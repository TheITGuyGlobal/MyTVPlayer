package com.biskyt.mytvplayer.player

import com.biskyt.mytvplayer.ui.player.GIVE_UP_MS
import com.biskyt.mytvplayer.ui.player.RetryBudget
import com.biskyt.mytvplayer.ui.player.keepsTrying
import com.biskyt.mytvplayer.ui.player.retryDelayMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How often and for how long the player tries a failing stream again (see RetryBudget.kt). */
class RetryBudgetTest {
    @Test
    fun `a failing stream gets a few retries in a row, then fresh ones once it has played`() {
        val budget = RetryBudget(3)
        repeat(3) { assertTrue(budget.take()) }
        assertFalse(budget.take()) // starts and fails again and again: the user is told
        budget.reset() // played steadily for a while
        assertTrue(budget.take())
        assertEquals(1, budget.used)
    }

    @Test
    fun `tries in a row wait longer each time, then every 15 seconds`() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 15_000L), (0..5).map(::retryDelayMs))
    }

    @Test
    fun `live TV that played goes on trying a failure that passes, for 5 minutes with no picture`() {
        assertTrue(keepsTrying(live = true, played = true, passing = true, failingForMs = 0))
        assertTrue(keepsTrying(live = true, played = true, passing = true, failingForMs = GIVE_UP_MS - 1))
        // Then the error shows, with Try again.
        assertFalse(keepsTrying(live = true, played = true, passing = true, failingForMs = GIVE_UP_MS))
        // A refusal, a channel that never played, or a film: the usual few tries.
        assertFalse(keepsTrying(live = true, played = true, passing = false, failingForMs = 0))
        assertFalse(keepsTrying(live = true, played = false, passing = true, failingForMs = 0))
        assertFalse(keepsTrying(live = false, played = true, passing = true, failingForMs = 0))
    }
}
