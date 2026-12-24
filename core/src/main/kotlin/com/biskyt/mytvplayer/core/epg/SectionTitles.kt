package com.biskyt.mytvplayer.core.epg

/**
 * Section titles among a list's channels. Providers put a title before a group of channels, as a channel whose name
 * has marks around it: "#" signs ("##### ENTERTAINMENT #####": 1,222 of the 29,038 channels of the owner's provider,
 * 2026-12-23, and in four of its five lists), or symbols ("✦●✦ UEFA ✦●✦": 810 of the 28,925 channels of another,
 * 2026-12-24). It is not a channel to watch: the app draws it as a divider.
 */
object SectionTitles {
    /**
     * The text of the section title that [name] is ("ENTERTAINMENT" for "##### ENTERTAINMENT #####"; empty for only
     * marks), or null for a channel's name. It runs for each row drawn: a channel's name makes no new text.
     */
    fun of(name: String): String? {
        var start = 0
        while (start < name.length && name[start].isWhitespace()) start++
        var end = name.length
        while (end > start && name[end - 1].isWhitespace()) end--
        val to = titleEnd(name, start, end)
        // (A bar can stand between the marks and the text: "✦●✦ | MUSIC HD | ✦●✦".)
        return if (to < 0) null else name.substring(start, to).trim { it == HASH || it == '|' || symbol(it) || it.isWhitespace() }
    }

    /** Where the title from [start] to [end] ends (after its last mark), or -1 for a channel's name. */
    private fun titleEnd(name: String, start: Int, end: Int): Int = when {
        end - start < MARKS + MARKS -> -1
        name[start] == HASH -> if (hashes(name, start) && hashes(name, end - MARKS)) end else -1
        symbol(name[start]) -> symbolsEnd(name, start, end)
        else -> -1
    }

    private fun hashes(name: String, at: Int) = name[at] == HASH && name[at + 1] == HASH

    /** As [titleEnd], for a name that starts with a symbol. A full stop can follow the last one ("✦●✦GENERALE✦●✦."). */
    private fun symbolsEnd(name: String, start: Int, end: Int): Int {
        var to = end
        while (to > start && (name[to - 1] == '.' || name[to - 1].isWhitespace())) to--
        val marked = to - start >= MARKS + MARKS && symbol(name[start + 1]) && symbol(name[to - 1]) && symbol(name[to - 2])
        return if (marked) to else -1
    }

    /**
     * A symbol that decorates a title: lines, blocks, shapes, stars and other signs (U+2500 to U+27BF). The search
     * leaves the same range out (NOT_A_TITLE in Daos.kt). Not the letters and digits in circles before that range
     * ("ⓈⓀⓎ"), nor the small raised letters of "ᵁᴴᴰ": a channel's name can be made of them.
     */
    private fun symbol(c: Char) = c in FIRST_SYMBOL..LAST_SYMBOL

    private const val HASH = '#'
    const val FIRST_SYMBOL = '\u2500'
    const val LAST_SYMBOL = '\u27BF'

    /** How many marks a title has at each end, at least: as the search leaves titles out (NOT_A_TITLE in Daos.kt). */
    private const val MARKS = 2
}
