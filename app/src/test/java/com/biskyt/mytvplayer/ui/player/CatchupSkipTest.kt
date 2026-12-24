package com.biskyt.mytvplayer.ui.player

import com.biskyt.mytvplayer.ui.player.CatchupPlayerViewModel.Companion.STREAM_END_MARGIN_MS
import com.biskyt.mytvplayer.ui.player.CatchupPlayerViewModel.Companion.offsetInStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A skip in catch-up moves inside the stream that plays when the stream has that moment (the owner, 2026-12-24: each
 * skip opened a new stream, which took seconds). Any other skip opens the stream again at the new moment.
 */
class CatchupSkipTest {
    private val halfHour = 30 * 60_000L

    @Test
    fun `a moment that the stream has is skipped to inside it`() {
        assertEquals(0L, offsetInStream(0, halfHour, halfHour, seekable = true))
        assertEquals(45_000L, offsetInStream(45_000, halfHour, halfHour, seekable = true))
        assertEquals(halfHour - STREAM_END_MARGIN_MS, offsetInStream(halfHour - STREAM_END_MARGIN_MS, halfHour, halfHour, seekable = true))
    }

    @Test
    fun `a moment before the stream's start, or near or after its end, opens a new stream`() {
        assertNull(offsetInStream(-1, halfHour, halfHour, seekable = true))
        // The stream is as long as it was when it opened: one opened again has more after that moment.
        assertNull(offsetInStream(halfHour - STREAM_END_MARGIN_MS + 1, halfHour, halfHour, seekable = true))
        assertNull(offsetInStream(halfHour + 60_000, halfHour, halfHour, seekable = true))
    }

    @Test
    fun `a stream that is shorter or longer than the time it covers has parts missing, and is opened again`() {
        // The owner's provider: a stream asked for 31 minutes was 30 minutes and 22 seconds long.
        assertEquals(45_000L, offsetInStream(45_000, halfHour + 22_000, halfHour + 60_000, seekable = true))
        assertNull(offsetInStream(45_000, halfHour - 5 * 60_000, halfHour, seekable = true))
        assertNull(offsetInStream(45_000, halfHour + 5 * 60_000, halfHour, seekable = true))
    }

    @Test
    fun `a stream that cannot be skipped in, or whose length is not known, is opened again`() {
        assertNull(offsetInStream(45_000, halfHour, halfHour, seekable = false))
        // The player's "not known" is a large negative number.
        assertNull(offsetInStream(45_000, Long.MIN_VALUE + 1, halfHour, seekable = true))
        assertNull(offsetInStream(0, 0, 0, seekable = true))
    }
}
