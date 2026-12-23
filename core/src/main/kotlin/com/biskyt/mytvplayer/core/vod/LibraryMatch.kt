package com.biskyt.mytvplayer.core.vod

import com.biskyt.mytvplayer.core.epg.CategoryLanguageDetector
import com.biskyt.mytvplayer.core.epg.ChannelNames

/**
 * Finds one playlist's items in another playlist by their names (the owner, 2026-12-13), to copy favourites and watch
 * progress between playlists whose ids differ. A provider's lists name the same title in many languages ("EN: Heat",
 * "FR: Heat"), so a title matches only in the same language group, given by its category.
 */
object LibraryMatch {
    /** A film or series: its [title] as saved (clean, see VodTitles.clean), its [year], and its category's [group]. */
    data class Title(val id: Long, val title: String, val year: Int?, val group: String?)

    /** A channel: its [name] as the provider gives it, its guide id, and its category's [group]. */
    data class Channel(val id: Long, val name: String, val guideId: String?, val group: String?)

    /**
     * For each of [from] that matches one of [to], the two ids. [preferred]: the groups the user chose, for a title with
     * no group of its own (watch progress saves none).
     */
    fun titles(from: List<Title>, to: List<Title>, preferred: Set<String> = emptySet()): Map<Long, Long> {
        val byKey = to.groupBy { VodTitles.key(it.title) }
        return from.mapNotNull { f -> title(f, byKey[VodTitles.key(f.title)].orEmpty(), preferred)?.let { f.id to it.id } }.toMap()
    }

    /**
     * The match of [f] among [same] (the titles with its key): in its language, the same year, else the only one there.
     * A year that only one side has does not count against it ("Friends (1994)" and "Friends"). Without one in its
     * language (a group that the other playlist does not have), the only one of that year in any language. Without a
     * group, one in the [preferred] groups, if they have it in one year only.
     */
    private fun title(f: Title, same: List<Title>, preferred: Set<String>): Title? {
        val years = same.filter { f.year == null || it.year == null || it.year == f.year }
        if (f.group == null) {
            val chosen = years.filter { it.group in preferred }
            chosen.distinctBy { it.year }.singleOrNull()?.let { return it }
        }
        val inGroup = years.filter { it.group == f.group }
        if (inGroup.isNotEmpty()) return inGroup.firstOrNull { it.year == f.year } ?: inGroup.singleOrNull()
        return years.filter { it.year == f.year }.singleOrNull()
    }

    /** For each of [from] that matches one of [to], the two ids. */
    fun channels(from: List<Channel>, to: List<Channel>): Map<Long, Long> {
        val keyed = to.map { it to channelKey(it) }
        val byKey = keyed.groupBy({ it.second }, { it.first })
        val byGuide = keyed.filter { !it.first.guideId.isNullOrBlank() }.groupBy({ it.first.guideId!!.lowercase() }, { it })
        return from.mapNotNull { f ->
            val key = channelKey(f)
            val hit = byKey[key]?.let(::best)
                // The guide id only when its channels have the same name (a guide id can name a whole family of feeds).
                ?: f.guideId?.lowercase()?.let { byGuide[it] }?.filter { it.second.second == key.second }?.map { it.first }?.let(::best)
            hit?.let { f.id to it.id }
        }.toMap()
    }

    /** A channel's country ("UK: BBC One" → gb, else its category's) and its name without prefix or quality tags. */
    private fun channelKey(c: Channel): Pair<String?, String> =
        (ChannelNames.country(c.name) ?: c.group?.let(::countryOf)) to ChannelNames.normalize(c.name)

    /** The country of a category's language group: both of Canada's groups are one country. */
    private fun countryOf(group: String) = ChannelNames.codeCountry(if (group == CategoryLanguageDetector.QUEBEC) "CA" else group)

    /** Of channels with the same name, the one with the best picture ("[1080p]" before "[720p]"), else the first. */
    private fun best(channels: List<Channel>): Channel? = channels.minByOrNull(::qualityRank)

    /** Lower is better: the place of the first of [quality] in the channel's name, or after all of them. */
    private fun qualityRank(c: Channel): Int {
        val name = c.name.uppercase()
        return quality.indexOfFirst { it in name }.takeIf { it >= 0 } ?: quality.size
    }

    private val quality = listOf("4K", "UHD", "1080", "FHD", "720", "HD", "H265", "480", "SD")
}
