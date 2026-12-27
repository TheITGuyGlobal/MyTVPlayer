package com.biskyt.mytvplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The log of a stream's reconnects, with a clock that the test sets (see ReconnectLog). */
class ReconnectLogTest {
    @Test
    fun `the reconnect log keeps the last three, and one that fails again before its measure gets none`() {
        var now = 0L
        val log = ReconnectLog(elapsed = { now }, wallClock = { now })
        repeat(4) {
            now += 10_000
            log.failed(quietBeforeMs = 12_000)
            now += 2_000
            assertTrue(log.reconnected())
        }
        assertEquals(listOf(24_000L, 36_000L, 48_000L), log.entries.map { it.atMs })
        assertEquals(listOf(14_000L, 14_000L, 14_000L), log.entries.map { it.quietMs })
        assertEquals(listOf(0L, 0L, null), log.entries.map { it.sentMs })
        log.measured(34_000)
        assertEquals(34_000L, log.entries.last().sentMs)
        assertFalse(log.reconnected()) // nothing failed since
    }
}
