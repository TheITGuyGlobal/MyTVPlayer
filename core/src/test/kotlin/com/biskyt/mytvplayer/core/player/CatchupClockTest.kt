package com.biskyt.mytvplayer.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatchupClockTest {
    private val hour = 3_600_000L

    /** 2026-12-30 11:06:38 UTC. */
    private val now = 1_798_628_798_000L
    private val minute = 1_798_628_160_000L // 10:56

    @Test
    fun `recordings an hour ahead of the provider's clock are found, as measured with the owner's provider`() {
        assertEquals(hour, CatchupClock.shiftMs(14_721_300, now, 10_505_220, minute))
        // With the hour added, the file that comes is the right one.
        assertEquals(0L, CatchupClock.shiftMs(14_721_300, now, 14_167_020, minute + 60_000))
    }

    @Test
    fun `half hours, and recordings behind the provider's clock, are found too`() {
        val live = 20 * hour
        assertEquals(11 * hour / 2, CatchupClock.shiftMs(live, now, live - 11 * hour / 2, now))
        assertEquals(-2 * hour, CatchupClock.shiftMs(live, now, live - hour, now - 3 * hour))
    }

    @Test
    fun `a file from days ago is compared though the clock started again since`() {
        val live = hour
        val file = Math.floorMod(live - 3 * 24 * hour - hour, TsTimes.WRAP_MS)
        assertEquals(hour, CatchupClock.shiftMs(live, now, file, now - 3 * 24 * hour))
    }

    @Test
    fun `clocks that differ by anything but half hours say nothing`() {
        assertNull(CatchupClock.shiftMs(14_721_300, now, 1_400, minute))
    }
}
