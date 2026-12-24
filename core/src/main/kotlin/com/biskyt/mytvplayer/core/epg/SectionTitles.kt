package com.biskyt.mytvplayer.core.epg

/**
 * Section titles among a list's channels. Providers put a title before a group of channels, as a channel whose name
 * has "#" signs around it ("##### ENTERTAINMENT #####": 1,222 of the 29,038 channels of the owner's provider,
 * 2026-12-23, and in four of its five lists). It is not a channel to watch: the app draws it as a divider.
 */
object SectionTitles {
    /**
     * The text of the section title that [name] is ("ENTERTAINMENT" for "##### ENTERTAINMENT #####"; empty for only
     * "#" signs), or null for a channel's name. It runs for each row drawn: a channel's name makes no new text.
     */
    fun of(name: String): String? {
        var start = 0
        while (start < name.length && name[start].isWhitespace()) start++
        var end = name.length
        while (end > start && name[end - 1].isWhitespace()) end--
        if (end - start < MARKS + MARKS || !marked(name, start) || !marked(name, end - MARKS)) return null
        return name.substring(start, end).trim { it == MARK || it.isWhitespace() }
    }

    private fun marked(name: String, at: Int) = name[at] == MARK && name[at + 1] == MARK

    private const val MARK = '#'

    /** How many "#" signs a title has at each end, at least: as the search leaves titles out (NOT_A_TITLE in Daos.kt). */
    private const val MARKS = 2
}
