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
    fun `a name with symbols around it is a section title`() {
        // The owner's provider, 2026-12-24.
        assertEquals("FIGHT-UFC", SectionTitles.of("✦●✦ FIGHT-UFC ✦●✦"))
        assertEquals("RUS| ДЕТИ", SectionTitles.of("✦●✦ |RUS| ДЕТИ  ✦●✦ "))
        assertEquals("MUSIC HD", SectionTitles.of("✦●✦ | MUSIC HD | ✦●✦"))
        assertEquals("AR-SP| DAZN", SectionTitles.of("✦●✦ AR-SP| DAZN ✦●✦ "))
        // A full stop after the last symbol, and a shorter end.
        assertEquals("GENERALE", SectionTitles.of("✦●✦GENERALE✦●✦."))
        assertEquals("ESPN-SPORT", SectionTitles.of("✦●✦ ESPN-SPORT✦●✦ ."))
        assertEquals("ערוצים 24/7", SectionTitles.of("✦●✦ערוצים 24/7●✦"))
        assertEquals("MOVIES", SectionTitles.of("★★ MOVIES ★★"))
        assertEquals("", SectionTitles.of("✦●✦✦●✦"))
    }

    @Test
    fun `a channel's name is not a title`() {
        listOf("COMEDY CENTRAL HD", "News #1", "## News", "News ##", "#1 HITS #", "###", "#", "", "   ", "C# ##")
            .forEach { assertNull(it, SectionTitles.of(it)) }
        // A mark of a channel that records, small raised letters, one symbol at each end, symbols at one end only.
        listOf("US - COMEDY CENTRAL HD ◉ ", "4K| RELAX 1 ᵁᴴᴰ 3840P", "★ GOLD ★", "★★ GOLD", "GOLD ★★", "✦●✦", "ES| M+ #VAMOS HD")
            .forEach { assertNull(it, SectionTitles.of(it)) }
        // Too short for two marks at each end, and a name written in circled letters or with arrows.
        listOf("★★", "★★.", "★★★", "★", "ⓈⓀⓎ ⓈⓅⓄⓇⓉⓈ", "①② NEWS ③④", "→→ NEWS ←←").forEach { assertNull(it, SectionTitles.of(it)) }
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
        // A name with no mark, and one with a symbol at each end (the rule reads its end too).
        for (name in listOf("US: ESPN 2 [1080p]", "◉ BBC ONE HD ◉")) {
            repeat(5) { allocated(name) }
            val bytes = allocated(name)
            assertTrue("the channel's name $name allocates $bytes bytes", bytes < 16)
        }
    }

    private companion object {
        const val NAMES = 10_000
    }
}
