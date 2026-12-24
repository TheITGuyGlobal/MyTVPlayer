package com.biskyt.mytvplayer.core.xtream

/**
 * A short name for the size of a file's picture, as a provider's details of an episode give it: "1080p" for 1920 by
 * 1080. A provider can have the same series more than once, in sections of other languages, each with files of
 * another size (the owner's provider, 2026-12-24: one entry's files were 640 by 360, another's 1920 by 1080). The
 * episode list shows it. The name is technical, as a codec's name, and is not translated.
 */
object PictureQuality {
    /** The lines of each named size, the largest first, with the least lines that count as it. */
    private val sizes = listOf(2160 to 2000, 1440 to 1400, 1080 to 1000, 720 to 700, 576 to 560, 480 to 460, 360 to 340, 240 to 230)

    /**
     * The size's name, or null when the provider gives no size. A wide picture counts by its width (1920 by 800 is
     * "1080p"), and a size between two names takes the lower one (720 by 404 is "360p").
     */
    fun label(width: Int?, height: Int?): String? {
        val lines = maxOf(height ?: 0, (width ?: 0) * 9 / 16)
        if (lines <= 0) return null
        val named = sizes.firstOrNull { lines >= it.second }?.first ?: lines
        return if (named == UHD) "4K" else "${named}p"
    }

    private const val UHD = 2160
}
