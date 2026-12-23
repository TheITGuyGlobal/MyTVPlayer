package com.biskyt.mytvplayer.core.net

/**
 * A poster's address for the size that it shows at. Providers give TMDB's poster addresses at 600 by 900 (most films
 * and series of the owner's provider, 2026-12-23: 188 KB for one poster, and 70 KB at 342 wide). TMDB has each
 * picture at a few widths, named in the address.
 */
object PictureSize {
    /** The size that is a poster by its name: other sizes can be a wide picture, which needs its height to fill a poster's box. */
    private val tmdbPoster = Regex("""^(https?://image\.tmdb\.org/t/p/)w600_and_h900_bestv2(/.+)$""")
    private const val GIVEN = 600

    /** The widths that TMDB has every picture at. */
    private val widths = listOf(92, 154, 185, 342, 500)

    /**
     * [url] at the smallest of TMDB's widths that is at least [widthPx], when [url] is a TMDB poster at 600 by 900 and
     * that width is smaller. Any other address stays as it is.
     */
    fun fitted(url: String, widthPx: Int): String {
        val parts = tmdbPoster.find(url)?.groupValues ?: return url
        val wanted = widths.firstOrNull { it >= widthPx } ?: return url
        return if (wanted < GIVEN) parts[1] + "w" + wanted + parts[2] else url
    }
}
