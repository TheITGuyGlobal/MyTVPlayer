package com.biskyt.mytvplayer.core.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Names as the owner's providers write them (2026-12-23). */
class SectionTitlesTest {
    @Test
    fun `a name with number signs around it is a section title`() {
        assertEquals("ENTERTAINMENT", SectionTitles.of("##### ENTERTAINMENT #####"))
        assertEquals("US - APPLE TV+", SectionTitles.of("##### US - APPLE TV+ ##### "))
        assertEquals("UK GENERAL HEVC/HD", SectionTitles.of("### UK GENERAL HEVC/HD ###"))
        assertEquals("4K ᵁᴴᴰ ³⁸⁴⁰ᴾ", SectionTitles.of("  ##### 4K ᵁᴴᴰ ³⁸⁴⁰ᴾ #####"))
        assertEquals("NEWS", SectionTitles.of("##NEWS##"))
        // Only the signs: a divider with no text.
        assertEquals("", SectionTitles.of("##########"))
    }

    @Test
    fun `a channel's name is not a title`() {
        listOf("COMEDY CENTRAL HD", "News #1", "## News", "News ##", "#1 HITS #", "###", "#", "", "   ", "C# ##")
            .forEach { assertNull(it, SectionTitles.of(it)) }
    }

    /** It runs for each row drawn (see ShortChannelNamesTest for the way this is measured). */
    @Test
    fun `a channel's name costs nothing`() {
        val thread = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        assertTrue("this JVM doesn't count allocations", thread.isThreadAllocatedMemoryEnabled)
        fun allocated(name: String): Long {
            val start = thread.currentThreadAllocatedBytes
            repeat(NAMES) { SectionTitles.of(name) }
            return (thread.currentThreadAllocatedBytes - start) / NAMES
        }
        repeat(5) { allocated("US: ESPN 2 [1080p]") }
        val bytes = allocated("US: ESPN 2 [1080p]")
        assertTrue("a channel's name allocates $bytes bytes", bytes < 16)
    }

    private companion object {
        const val NAMES = 10_000
    }
}
