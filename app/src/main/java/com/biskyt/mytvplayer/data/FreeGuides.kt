package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.AppText
import com.biskyt.mytvplayer.core.countryName
import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import java.text.Collator
import java.util.Locale

/** A free XMLTV guide for one country. */
data class FreeGuide(val code: String, val country: String, val url: String) {
    val sourceName: String get() = "$country (iptv-epg.org)"
}

/**
 * Free country guides from iptv-epg.org, all named `epg-<country code>.xml.gz` (but see [renamed]). The list is fixed here rather than
 * read from their site, so it works without scraping a page that may change; new countries need an app update.
 */
object FreeGuides {
    private const val BASE = "https://iptv-epg.org/files/epg-"
    private const val SUFFIX = ".xml.gz"

    /**
     * Guides whose file the site renamed: their code, and the code in the file's name now. A guide keeps the address it
     * was added with, as the sync between TVs and the backups know it by that: only its download uses the new name.
     */
    private val renamed = mapOf("gb" to "uk")

    private val codes = (
        "al am ar at au ba be bg bo br bs by ca ch cl co cr cw cz de dk do ec es fi fr gb ge gh gr gt hk hn hr id il in is " +
            "it jm jp kr lt lu lv me mt mx my ng ni nl no nz pa pe pl pt py rs ru se sg sv th tr tt tw ua ug us uy ve za zw"
        ).split(' ')

    /** What a list was made for: the TV's locale (whose country goes first) and the language of the country names. */
    private data class Key(val locale: Locale, val names: Locale)

    private var cached: Pair<Key, List<FreeGuide>>? = null

    /**
     * Every country, the TV's own ([locale]'s) first, then by name in [names]' language (kept: the country names take a
     * while to look up).
     */
    fun all(locale: Locale = Locale.getDefault(), names: Locale = AppText.locale): List<FreeGuide> {
        val key = Key(locale, names)
        return cached?.takeIf { it.first == key }?.second ?: build(key).also { cached = key to it }
    }

    private fun build(key: Key): List<FreeGuide> {
        val own = key.locale.country.lowercase()
        return codes.map {
            FreeGuide(it, countryName(it, key.names), address(it))
        }
            .sortedWith(compareBy<FreeGuide> { it.code != own }.thenBy(Collator.getInstance(key.names)) { it.country })
    }

    /** Where the guide at [url] is downloaded from: the file's name now, for a free guide that was renamed. */
    fun addressNow(url: String): String {
        val now = renamed.entries.find { url == address(it.key) }?.value ?: return url
        return address(now)
    }

    private fun address(code: String) = "$BASE$code$SUFFIX"

    /** The country code of a free guide's [url] ("gb" for `…/epg-gb.xml.gz` and `…/epg-uk.xml.gz`), or null for another guide. */
    fun countryOf(url: String): String? {
        if (!url.startsWith(BASE) || !url.endsWith(SUFFIX)) return null
        val code = url.removePrefix(BASE).removeSuffix(SUFFIX)
        return (renamed.entries.find { it.value == code }?.key ?: code).takeIf { it in codes }
    }

    /** Every guide of [free] not among [sources] yet, the TV's own country first. */
    fun notAdded(sources: List<EpgSourceEntity>, free: List<FreeGuide> = all()): List<FreeGuide> {
        val added = sources.mapNotNullTo(HashSet()) { countryOf(it.url) }
        return free.filter { it.code !in added }
    }
}
