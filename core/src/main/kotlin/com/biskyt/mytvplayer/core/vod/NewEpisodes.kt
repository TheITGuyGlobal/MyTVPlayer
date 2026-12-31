package com.biskyt.mytvplayer.core.vod

import com.biskyt.mytvplayer.core.xtream.EpisodeInfo

/** Where an episode is in its series: a later season comes after, then a higher number. */
data class EpisodePlace(val season: Int, val number: Int) : Comparable<EpisodePlace> {
    override fun compareTo(other: EpisodePlace) = compareValuesBy(this, other, EpisodePlace::season, EpisodePlace::number)

    companion object {
        /** Before every episode. */
        val START = EpisodePlace(-1, -1)
    }
}

val EpisodeInfo.place get() = EpisodePlace(season, number)

/** When the provider added it, in seconds. A time later than [now] counts as now. */
fun EpisodeInfo.addedBy(now: Long): Long = minOf(added, now)

/**
 * Finds the episodes that a provider added to a series (the owner, 2026-12-31). An episode is new when it was added
 * after the newest episode known, **and** its place is after the last one known. The time alone is not enough: a
 * provider that uploads an old episode, or the whole series, again gives each a new time.
 *
 * A series with no times at all (an M3U playlist's) has only the places.
 */
object NewEpisodes {
    /** The newest episode known of a series: when it was added (0: no times), and the last place. */
    data class Known(val added: Long, val place: EpisodePlace)

    /** What a look at a series found: its [new] episodes in order, and what is [known] of it from now on. */
    class Look(val known: Known, val new: List<EpisodeInfo>)

    /**
     * Looks at a series' [episodes]. [known] is null at the first look: the episodes added before [since] are then the
     * ones known, or all of them when they have no times. Times are in seconds. (A wrong time in
     * the future would hide every later episode: see [addedBy].)
     */
    fun look(episodes: List<EpisodeInfo>, known: Known?, since: Long, now: Long): Look {
        val timed = episodes.any { it.added > 0 }
        val before = known ?: Known(0, EpisodePlace.START).with(if (timed) episodes.filter { it.addedBy(now) < since } else episodes, now)
        val new = episodes.filter { it.place > before.place && (!timed || it.addedBy(now) > before.added) }
        return Look(before.with(episodes, now), new.distinctBy { it.place }.sortedBy { it.place })
    }

    private fun Known.with(episodes: List<EpisodeInfo>, now: Long) = Known(
        maxOf(added, episodes.maxOfOrNull { it.addedBy(now) } ?: 0),
        maxOf(place, episodes.maxOfOrNull { it.place } ?: EpisodePlace.START)
    )
}
