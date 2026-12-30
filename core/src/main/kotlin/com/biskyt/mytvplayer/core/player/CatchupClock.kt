package com.biskyt.mytvplayer.core.player

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Whether a catch-up stream really shows the time asked for. A provider can say that its clock is UTC, while its
 * recordings are named in another time zone: 11:00 then plays what was on at 10:00 (the owner's provider, 2026-12-30).
 * Many recordings keep live TV's stream clock (the PCR of its MPEG-TS packets), so the two clocks give the true time.
 */
object CatchupClock {
    /**
     * What to add to the provider's clock, in ms: live TV's stream clock was [liveMs] at the time [liveAt], and a
     * catch-up file that is meant to start at [fileStart] starts with the clock [fileMs]. 0: the file is right.
     *
     * Null when the clocks say nothing. A wrong time zone is off by whole half hours; any other difference means that the
     * recording does not keep live TV's clock.
     */
    fun shiftMs(liveMs: Long, liveAt: Long, fileMs: Long, fileStart: Long): Long? {
        val reallyStarts = liveAt - (liveMs - fileMs)
        // The stream's clock starts again from 0 after about 26 hours, so only the difference within that counts.
        val off = Math.floorMod(fileStart - reallyStarts + TsTimes.WRAP_MS / 2, TsTimes.WRAP_MS) - TsTimes.WRAP_MS / 2
        val shift = (off.toDouble() / STEP_MS).roundToLong() * STEP_MS
        return shift.takeIf { abs(off - it) <= SLACK_MS }
    }

    /** Time zones are whole half hours apart (a few are at 45 minutes: the user sets those). */
    private const val STEP_MS = 30 * 60_000L

    /** An address names only the minute, and live TV comes some seconds late: 25 s was measured. */
    private const val SLACK_MS = 60_000L
}
