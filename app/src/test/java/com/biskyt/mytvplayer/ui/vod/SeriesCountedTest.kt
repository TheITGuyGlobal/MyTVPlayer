package com.biskyt.mytvplayer.ui.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a count of seasons or episodes says: the app's own count, beside the total when it has fewer (see [counted]). */
class SeriesCountedTest {
    @Test
    fun `a count is beside the total only when it is lower`() {
        assertEquals(Counted(4, 6), counted(4, 6))
        assertEquals(Counted(6, null), counted(6, 6))
        // More than the total (another way to number the episodes), or no total: the app's own count.
        assertEquals(Counted(8, null), counted(8, 6))
        assertEquals(Counted(8, null), counted(8, null))
        // Not read yet, or nothing counted: the total alone.
        assertEquals(Counted(6, null), counted(null, 6))
        assertEquals(Counted(6, null), counted(0, 6))
        assertNull(counted(null, null))
        assertNull(counted(0, null))
    }
}
