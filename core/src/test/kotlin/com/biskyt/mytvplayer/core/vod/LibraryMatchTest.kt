package com.biskyt.mytvplayer.core.vod

import com.biskyt.mytvplayer.core.vod.LibraryMatch.Channel
import com.biskyt.mytvplayer.core.vod.LibraryMatch.Title
import org.junit.Assert.assertEquals
import org.junit.Test

/** One playlist's items found in another by name (as after a provider's change of backend, 2026-12-13). */
class LibraryMatchTest {
    @Test
    fun `a title matches in its own language, with the same year`() {
        val to = listOf(
            Title(10, "Coyote vs. Acme", 2026, "FR"),
            Title(11, "Coyote vs. Acme", 2026, "UK"),
            Title(12, "Heat", 1995, "UK"),
        )
        val from = listOf(Title(1, "Coyote vs. Acme", 2026, "UK"), Title(2, "Heat", 1995, "UK"), Title(3, "Heat", 1995, "DE"))
        // Heat in German is not in the other playlist's German group, and it is the only Heat of 1995: it matches.
        assertEquals(mapOf(1L to 11L, 2L to 12L, 3L to 12L), LibraryMatch.titles(from, to))
    }

    @Test
    fun `a year on one side only does not count, but two candidates without a year to choose by are not guessed`() {
        val to = listOf(Title(10, "Friends", null, "UK"), Title(20, "Ghosts", null, "UK"), Title(21, "Ghosts", 2019, "UK"))
        val from = listOf(Title(1, "Friends", 1994, "UK"), Title(2, "Ghosts", null, "UK"))
        // Ghosts with no year: the one without a year is the same title as far as the names say.
        assertEquals(mapOf(1L to 10L, 2L to 20L), LibraryMatch.titles(from, to))
        // Two of the same name and year: the first.
        assertEquals(
            mapOf(3L to 30L),
            LibraryMatch.titles(listOf(Title(3, "NCIS", 2003, "UK")), listOf(Title(30, "NCIS", 2003, "UK"), Title(31, "NCIS", 2003, "UK")))
        )
        // Different years: not the same title.
        assertEquals(
            emptyMap<Long, Long>(),
            LibraryMatch.titles(listOf(Title(4, "Dune", 1984, "UK")), listOf(Title(40, "Dune", 2021, "UK")))
        )
    }

    @Test
    fun `a title with no group of its own is found in the groups the user chose, if they have it in one year only`() {
        val to = listOf(
            Title(10, "Coyote vs. Acme", 2026, "FR"),
            Title(11, "Coyote vs. Acme", 2026, "UK"),
            Title(20, "Ghosts", 2009, "UK"),
            Title(21, "Ghosts", 2021, "UK"),
        )
        val from = listOf(Title(1, "Coyote vs. Acme", null, null), Title(2, "Ghosts", null, null))
        assertEquals(mapOf(1L to 11L), LibraryMatch.titles(from, to, preferred = setOf("UK")))
    }

    @Test
    fun `both of Canada's groups are one country for a channel`() {
        val to = listOf(Channel(10, "TVA", null, "CA"), Channel(11, "TVA", null, "FR"))
        assertEquals(mapOf(1L to 10L), LibraryMatch.channels(listOf(Channel(1, "TVA", null, "QC")), to))
    }

    @Test
    fun `a channel matches by country and name, with the best picture, and its guide id only helps`() {
        val to = listOf(
            Channel(10, "UK: SKY SPORTS TENNIS [720p]", "skysportstennis.uk", "UK"),
            Channel(11, "UK: SKY SPORTS TENNIS [1080p]", null, "UK"),
            Channel(12, "USA: TENNIS CHANNEL [720p]", "tennischannel.us", "US"),
            Channel(13, "UK: DAVE JA-VU [480p]", "davejavu.uk", "UK"),
            Channel(14, "UK: BBC 1 [1080p]", "bbc1.uk", "UK"),
        )
        val from = listOf(
            Channel(1, "UK: SKY SPORTS TENNIS [H265] [1080p]", null, "UK"),
            Channel(2, "USA: TENNIS CHANNEL [1080p]", "tennischannel.us", "US"),
            // Its guide id is another channel's: not the same name, so no match.
            Channel(3, "UK: DAVE [1080p]", "davejavu.uk", "UK"),
            // Another name for BBC One: not guessed.
            Channel(4, "UK: BBC ONE EAST [1080p]", null, "UK"),
            // The same name in another country.
            Channel(5, "USA: SKY SPORTS TENNIS [1080p]", null, "US"),
        )
        assertEquals(mapOf(1L to 11L, 2L to 12L), LibraryMatch.channels(from, to))
    }

    @Test
    fun `a channel's guide id finds it when the names differ only in their prefix`() {
        val to = listOf(Channel(10, "SKY COMEDY HD", "skycomedy.uk", null))
        val from = listOf(Channel(1, "UK: SKY COMEDY [1080p]", "SkyComedy.uk", "UK"))
        assertEquals(mapOf(1L to 10L), LibraryMatch.channels(from, to))
    }
}
