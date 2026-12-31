package com.biskyt.mytvplayer.core.vod

import com.biskyt.mytvplayer.core.xtream.EpisodeInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class NewEpisodesTest {
    private val none = emptyList<Pair<Int, Int>>()

    private fun ep(season: Int, number: Int, added: Long = 0) =
        EpisodeInfo(season * 100L + number, season, number, "T", "mkv", null, null, null, added = added)

    private val series = listOf(ep(1, 1, 100), ep(1, 2, 200), ep(2, 1, 300))
    private val known = NewEpisodes.Known(300, EpisodePlace(2, 1))

    private fun new(episodes: List<EpisodeInfo>, known: NewEpisodes.Known? = this.known, since: Long = 1_000, now: Long = 2_000) =
        NewEpisodes.look(episodes, known, since, now).new.map { it.season to it.number }

    @Test
    fun `an episode added after the last one is new, and is then known`() {
        val look = NewEpisodes.look(series + ep(2, 2, 1_500), known, 1_000, 2_000)
        assertEquals(listOf(2 to 2), look.new.map { it.season to it.number })
        assertEquals(NewEpisodes.Known(1_500, EpisodePlace(2, 2)), look.known)
        assertEquals(none, new(series + ep(2, 2, 1_500), look.known))
    }

    @Test
    fun `nothing added is nothing new`() = assertEquals(none, new(series))

    @Test
    fun `an old episode, the last one or the whole series uploaded again is not new`() {
        assertEquals(none, new(series + ep(1, 1, 1_500)))
        assertEquals(none, new(series.dropLast(1) + ep(2, 1, 1_500)))
        assertEquals(none, new(series.map { it.copy(added = 1_500) }))
        // With a new one among them, only that one.
        assertEquals(listOf(2 to 2), new(series.map { it.copy(added = 1_500) } + ep(2, 2, 1_500)))
    }

    @Test
    fun `an old episode missing until now is not new, nor a later one with an old time`() {
        assertEquals(none, new(series + ep(1, 3, 1_500)))
        assertEquals(none, new(series + ep(2, 2, 250)))
    }

    @Test
    fun `at the first look, only episodes added since the feature came are new`() {
        assertEquals(none, new(series, known = null))
        assertEquals(listOf(2 to 2), new(series + ep(2, 2, 1_500), known = null))
        // A series that came after it: all of it.
        assertEquals(listOf(1 to 1, 1 to 2), new(listOf(ep(1, 2, 1_600), ep(1, 1, 1_500)), known = null))
    }

    @Test
    fun `a time still to come counts as now, so that it does not hide the next episode`() {
        val look = NewEpisodes.look(series + ep(2, 2, 9_000), known, 1_000, 2_000)
        assertEquals(NewEpisodes.Known(2_000, EpisodePlace(2, 2)), look.known)
        assertEquals(listOf(2 to 3), new(series + ep(2, 3, 2_500), look.known, now = 3_000))
    }

    @Test
    fun `with no times, the places say it`() {
        val untimed = listOf(ep(1, 1), ep(1, 2))
        assertEquals(none, new(untimed, known = null))
        assertEquals(listOf(1 to 3), new(untimed + ep(1, 3) + ep(1, 3), NewEpisodes.look(untimed, null, 1_000, 2_000).known))
    }
}
