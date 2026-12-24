package com.biskyt.mytvplayer.core.epg

import com.biskyt.mytvplayer.core.Languages
import com.biskyt.mytvplayer.core.countryName
import java.util.Locale

/**
 * Guesses which language/country group a provider category belongs to from its name, e.g.
 * `UK | SPORTS`, `FR: CINEMA`, `|EN| NEWS`, `DE - KIDS`, `[AR] MBC`. Xtream has no language field,
 * so this is a best guess the user can override per category. Returns a group code such as `UK`, `FR`, or null.
 */
object CategoryLanguageDetector {
    /**
     * The group codes with a label of their own (the app names them, e.g. UK → "English (UK)"). Codes are what
     * providers put in front of category names.
     */
    val groups: Set<String> = linkedSetOf(
        "UK", "US", "CA", "AU", "IE", "FR", "DE", "ES", "IT", "PT", "BR", "NL", "BE", "PL", "TR", "AR", "IN", "PK", "GR",
        "RO", "AL", "EXYU", "SE", "NO", "DK", "FI", "RU", "LAT", "MX", "AF", "CN", "KR", "JP"
    )

    private val aliases = mapOf(
        "GB" to "UK", "EN" to "UK", "ENG" to "UK", "USA" to "US", "FRA" to "FR", "GER" to "DE", "ESP" to "ES",
        "SP" to "ES", "ITA" to "IT", "POR" to "PT", "NLD" to "NL", "HOL" to "NL", "TUR" to "TR", "ARA" to "AR",
        "ARAB" to "AR", "IND" to "IN", "HINDI" to "IN", "YU" to "EXYU", "SWE" to "SE", "NOR" to "NO", "DEN" to "DK",
        "LATINO" to "LAT", "LATAM" to "LAT", "AFR" to "AF", "AFRICA" to "AF"
    )

    // A short code at the start, wrapped or followed by a separator: "UK |", "|UK|", "[UK]", "UK:", "UK -", "UK/".
    private val leading = Regex("""^\W*([A-Za-z]{2,6})\s*[|:\-\]/)]""")

    /**
     * Since 1.64.3 (the owner's provider, 2026-12-22): a code in brackets at the end, used only when the rest of the name
     * gives no group: "MOVIES 2021 [EN]", "ACTION | THRILLER [EN]", and the last of several ("SCA MULTISUB [4K-SCA]").
     */
    private val trailing = Regex("""\[(?:[^\]]*[\s\-])?([A-Za-z]{2,6})]\s*$""")

    // After a continent's code (see [continents]), a code can also be followed by a space: "EU: UK GENERAL".
    private val leadingInRegion = Regex("""^\W*([A-Za-z]{2,6})(?:\s*[|:\-\]/)]|\s)""")

    /**
     * Since 1.61.0: codes of a region, not of a language. The language is in the rest of the name: "GLOBAL: [EN] DRAMA",
     * "EU: UK GENERAL", "AM: USA SPORTS". GLOBAL, MULTI and INT are also in [moreAliases], for the region's own group.
     */
    private val regions = setOf("GLOBAL", "MULTI", "INT", "EU", "AM", "AS")

    /**
     * Regions whose names go on with a country's code and a space ("EU: UK GENERAL"). After GLOBAL, MULTI or INT, the
     * rest is often English ("GLOBAL: IN CINEMAS"), so a code there needs a separator or brackets ("[EN]").
     */
    private val continents = setOf("EU", "AM", "AS")

    /** Whether [code] is a continent's ("EU", "AM", "AS"): a category's country then comes after it ("AM | USA | NEWS"). */
    fun isContinent(code: String): Boolean = code.uppercase() in continents

    /**
     * Whether [code] is for more than one country: a continent's, or Africa's, Arabic's or Latin America's ("AF | SOUTH
     * AFRICA", "AR | EGYPT", "LAT | MEXICO"). A category's country then comes after it.
     */
    fun isRegion(code: String): Boolean = code.uppercase().let { it in continents || it in wideGroups }

    /**
     * The country that a category's [name] says, as ChannelNames.providerCountry gives it, or null. A group of more
     * than one country is none ("AF" is Africa, not Afghanistan), unless the name has the word of the country whose
     * code that group has.
     */
    fun countryOf(name: String): String? {
        val group = detect(name) ?: return null
        if (group !in wideGroups) return ChannelNames.providerCountry(group)
        return padded(name).let { words -> sameCode.firstOrNull { words.contains(it.first) }?.second }
    }

    private val wideGroups = setOf("AF", "AR", "LAT")

    // The countries whose code is a wide group's: the word "Argentina" gives the group "AR", which is Arabic.
    private val sameCode by lazy { listOf("Argentina" to "ar", "Afghanistan" to "af").map { (word, code) -> padded(word) to code } }

    // Kurdish has no country: its group is its English name, as an M3U entry's tvg-language gives it (see groupFor).
    private val KURDISH = Locale.forLanguageTag("ku").getDisplayLanguage(Locale.ENGLISH)

    // In brackets after GLOBAL, MULTI or INT, a provider's own language codes (the owner, 2026-12-13): "GLOBAL: [GE] SERIES"
    // is German, not Georgian. Used only when the rest of the name names no country or language ("[GE] GEORGIA TV").
    // Since 1.67.2 (the owner's provider, 2026-12-24), some of them also in brackets at the start of a name ([atStart]):
    // "[GE] NETFLIX", "[SW] SERIES" (Swedish).
    private val bracketCodes = mapOf(
        "GE" to "DE",
        "SW" to "SE",
        "KU" to KURDISH,
        "SC" to NORDIC,
        "LT" to "LAT",
        "CH" to "CN",
        "KO" to "KR",
        "IR" to "IR", "MY" to "MY",
    )

    // The bracket codes that count at the start of a name. Not those with another meaning as a section's own code: "LT"
    // (Lithuania), "IR" (Ireland), "KO" (Kosovo), "SC" (Scotland), "CH" (Switzerland).
    private val atStart = setOf("GE", "SW", "KU", "MY")

    private val nonLetters = Regex("[^\\p{L}]+")

    /**
     * " WORD WORD ": upper-case letters only, without accents, "&" as "and", single spaces, padded so whole words can
     * be found with contains(). So "Curaçao" and "Bosnia & Herzegovina" match iptv-org's "Curacao" and "... and ...".
     */
    private fun padded(text: String) =
        " " + ChannelNames.stripAccents(text).replace("&", " and ").uppercase().replace(nonLetters, " ").trim() + " "

    /** The group for an ISO country code: "UK" for Great Britain, as providers write it. */
    fun groupForCountry(iso: String): String = iso.uppercase().let { if (it == "GB") "UK" else it }

    // Whole words anywhere in the name: every country's English name (iptv-org groups channels by country), a few
    // alternative names, and language adjectives. Longest first, so the most specific name wins.
    private val words: List<Pair<String, String>> = (
        Locale.getISOCountries().flatMap { iso ->
            // Both the full name and the everyday one: "Myanmar (Burma)" → "Myanmar", "Hong Kong SAR China" → "Hong Kong".
            val name = countryName(iso, Locale.ENGLISH)
            val short = name.substringBefore(" (").substringBefore(" - ").removeSuffix(" SAR China")
            val code = groupForCountry(iso)
            listOf(name to code, short to code)
        } +
            listOf(
                "Turkey" to "TR", "Turkiye" to "TR", "Czech Republic" to "CZ", "Russia" to "RU",
                // iptv-org's names, where they differ from Java's.
                "Republic of the Congo" to "CG", "Democratic Republic of the Congo" to "CD", "English" to "UK", "French" to "FR",
                "German" to "DE", "Spanish" to "ES", "Italian" to "IT", "Dutch" to "NL", "Polish" to "PL",
                "Turkish" to "TR", "Arabic" to "AR", "Greek" to "GR",
            )
        ).map { (name, code) -> padded(name) to code }.filter { it.first.isNotBlank() }.sortedByDescending { it.first.length }

    /** Whether [code] is a language/country code providers put in front of names ("EN", "UK", "FRA"…). */
    fun isLanguageCode(code: String): Boolean = code.uppercase().let { it in aliases || it in groups }

    // A code for the kind of list in front of a name, which the list's own tab says already: "SRS | EN | DRAMA",
    // "VOD | ACTION" (the owner's provider, 2026-12-23).
    private val kindCode = Regex("""^\s*(?:SRS|VOD)\s*[|:\-]\s*""", RegexOption.IGNORE_CASE)

    /** [categoryName] without a code for its kind of list in front ("SRS |" for series, "VOD |" for films): for display. */
    fun withoutKind(categoryName: String): String = categoryName.replaceFirst(kindCode, "").ifBlank { categoryName }

    /** The category's group: [ADULT] for adult sections, whatever their language, else its language or country. */
    fun detect(name: String): String? {
        // A provider's name can have no-break spaces (the owner's providers, 2026-12-23, in "EU | ES | RADIO"), which
        // the rules take as part of a word. Android's regex takes them as spaces, the JVM's does not.
        val categoryName = withoutKind(name.replace(oddSpaces, " "))
        if (adult.containsMatchIn(categoryName)) return ADULT
        return frenchCanadian(categoryName, detectLanguage(categoryName))
    }

    /**
     * [group], or [QUEBEC] for a Canadian or French section that is French Canadian (the owner, 2026-12-23): it names
     * Quebec ("CA - QUEBECOIS", "AM | CA | QUÉBEC"), or both Canada and French ("CA| FRENCH", "CANADA FRANÇAIS"). In a
     * French section, "CA" and "CAN" do not count ("FR| CAN 2025" is the Africa Cup of Nations), except in "FR-CA".
     */
    private fun frenchCanadian(categoryName: String, group: String?): String? {
        if (group != "CA" && group != "FR") return group
        // An event, not a language: "CA| FRENCH OPEN".
        val name = padded(categoryName).replace(" FRENCH OPEN ", " ")
        fun names(words: List<String>) = words.any { name.contains(it) }
        val both = if (group == "CA") names(frenchWords) else names(canadaWords) || frCa.containsMatchIn(categoryName)
        return if (both || names(quebecWords)) QUEBEC else group
    }

    // Spaces that are not the plain one: no-break, thin and wide ones.
    private val oddSpaces = Regex("""[\u00A0\u2000-\u200A\u202F\u3000]""")

    private val frCa = Regex("""\bFR[-_/]CA\b""", RegexOption.IGNORE_CASE)

    private fun detectLanguage(categoryName: String): String? {
        val lead = leading.find(categoryName)
        val code = lead?.groupValues?.get(1)?.uppercase()
        val end = trailing.find(categoryName)?.groupValues?.get(1)?.uppercase()?.let { oldCode(it) ?: newCode(it) }
        return if (lead != null && code in regions) {
            inRegion(categoryName.substring(lead.range.last + 1), code!!, end)
        } else {
            // A provider's own code in brackets at the start counts as a code at the end does: after what the name
            // says, and before a film industry's word ("[GE] BOLLYWOOD" is German). A Global code at the end gives way.
            val own = bracketCodes[code].takeIf { code in atStart && categoryName.trimStart().startsWith('[') }
            detectIn(categoryName, more = true, code, end?.takeIf { it != GLOBAL } ?: own ?: end)
                ?: scriptGroup(categoryName).takeIf { lead == null }
        }
    }

    /**
     * The group of [rest], the name after the code of [region] ("[EN] DRAMA" → UK). A multi-language section is
     * Global, whatever it names ("[MULTI-LANG] TURKISH SERIES"). Without a language, the region's own group, if any.
     */
    private fun inRegion(rest: String, region: String, end: String?): String? {
        val code = leadingCode(rest, if (region in continents) leadingInRegion else leading)
        if (region !in continents && rest.trimStart().startsWith('[') && code in bracketCodes) {
            return detectIn(rest, more = true, code = null, end = bracketCodes[code])
        }
        return GLOBAL.takeIf { moreAliases[code] == GLOBAL }
            ?: inContinent[region]?.get(code)
            ?: detectIn(rest, more = true, code, end)
            ?: moreAliases[region]
    }

    // A code with two meanings has one after its continent (the owner's provider, 2026-12-23): "EU | IS | VIAPLAY PPV"
    // is Iceland, not Israel.
    private val inContinent = mapOf("EU" to mapOf("IS" to "IS"))

    // A code's group by the rules up to 1.8.14, and by those since.
    private fun oldCode(code: String) = aliases[code] ?: code.takeIf { it in groups }
    private fun newCode(code: String) = moreAliases[code] ?: code.takeIf { it in moreCountries }

    private fun leadingCode(name: String, lead: Regex) = lead.find(name)?.groupValues?.get(1)?.uppercase()

    /**
     * [detect] as it was up to 1.8.14. M3U category ids are made with it (see M3uCategories), so a name it newly
     * detects keeps its id, and with it its choices, favourites and progress.
     */
    fun detectAsBefore(categoryName: String): String? = detectIn(categoryName, more = false)

    /**
     * The rules up to 1.8.14 (codes, then words), then with [more] those since (codes, then words, then the group of the
     * code at the [end] or in brackets after a region, then a film industry's word). Only a language beats the film
     * industry: a Global code at the end ("BOLLYWOOD [MULTI]") does not.
     */
    private fun detectIn(
        categoryName: String,
        more: Boolean,
        code: String? = leadingCode(categoryName, leading),
        end: String? = null
    ): String? {
        val name by lazy(LazyThreadSafetyMode.NONE) { padded(categoryName) }
        return code?.let(::oldCode)
            ?: words.firstOrNull { name.contains(it.first) }?.second
            ?: if (!more) {
                null
            } else {
                code?.let(::newCode)
                    ?: moreWords.firstOrNull { name.contains(it.first) }?.second
                    ?: end?.takeIf { it != GLOBAL }
                    ?: industryWords.firstOrNull { name.contains(it.first) }?.second
                    ?: end
            }
    }

    /** Groups for "Global", "Nordic" and adult sections, named by the app as the others in [groups] are. */
    const val GLOBAL = "GLOBAL"
    const val NORDIC = "NORDIC"

    /** French Canadian sections, apart from English Canada's ("CA"). Not in [groups], which make M3U category ids. */
    const val QUEBEC = "QC"

    /** Adult sections ("18: FOR ADULTS", "XXX MOVIES"): never chosen by default (see CategoryStore). */
    const val ADULT = "ADULT"

    /** Every group the app names itself (others are country codes, named by their country). */
    val namedGroups: Set<String> = groups + GLOBAL + NORDIC + QUEBEC + ADULT

    // Whole words in the app's languages (not "Adult Swim", "ADULT-SWIM", "Adult Animation" or "Young Adult": cartoons
    // and books),
    // "18+" or "+18" (not in "2018+"), or an "18" section code ("18: ...").
    private val adult = Regex(
        """(?i)(?<!young )\b(adults?|adultos|adultes|adulti|adulto|erwachsene|xxx|porn)\b(?![ -]?(swim|animation))""" +
            """|\b18\s*\+|\+\s*18\b|^\W*18\s*[|:\-\]/)]"""
    )

    /**
     * Since 1.8.15: more of the codes providers put in front of names. Only codes with one meaning in IPTV sections:
     * not "IR" (Ireland and Iran), "IS" (Israel and Iceland), "LV" (Latin and Latvia), "HR" (horse racing), "MU"
     * (music) or "SK" (Slovakia and South Korea) or "KO" (Kosovo and Korean). A country code is named by its country (see groupLabel).
     */
    private val moreAliases = mapOf(
        "GLOBAL" to GLOBAL, "MULTI" to GLOBAL, "INT" to GLOBAL, "SCAN" to NORDIC, "CAN" to "CA", "QC" to QUEBEC, "ISR" to "IL",
        "BH" to "EXYU", "BIH" to "EXYU", "MK" to "EXYU", "SRB" to "EXYU", "LA" to "LAT",
        // Since 1.61.0.
        "ALB" to "AL", "TURK" to "TR",
        // Since 1.64.2 (the owner's providers, 2026-12-21): "|SCA| MULTISUB SERIES", "EX - MOVIES", "KU - SORANI".
        "SCA" to NORDIC, "EX" to "EXYU", "KU" to KURDISH,
    )
    private val moreCountries = setOf("NZ", "AT", "CH", "CZ", "CY", "HU", "ID", "PH", "HK", "IL", "BG", "SO")

    // Since 1.8.15: languages named anywhere in the name ("AS: TAMIL", "IR: PERSIAN MOVIES").
    private val moreWords: List<Pair<String, String>> = listOf(
        "Hebrew" to "IL", "Persian" to "IR", "Farsi" to "IR", "Tamil" to "IN", "Telugu" to "IN", "Telegu" to "IN",
        "Malayalam" to "IN", "Punjabi" to "IN", "Kannada" to "IN", "Bengali" to "IN",
        "Nordic" to NORDIC, "Scandinavian" to NORDIC, "African" to "AF",
        // Since 1.61.0.
        "Korea" to "KR", "Korean" to "KR", "Iranian" to "IR", "Bulgarian" to "BG", "Czech" to "CZ", "Philippine" to "PH",
        "Swedish" to "SE", "Danish" to "DK", "Norwegian" to "NO", "Finnish" to "FI",
        // Since 1.64.2 (the owner's providers, 2026-12-21): the languages' own words ("SVENSKA 2020", "POLSKA SERIA",
        // "ESPAÑA NETFLIX"; accents are taken off first), and a few more in English ("HINDI WEB SERIES", "INDIAN DAILY SOAP").
        "Svensk" to "SE", "Svenska" to "SE", "Dansk" to "DK", "Danske" to "DK", "Norsk" to "NO", "Polska" to "PL",
        "Polski" to "PL", "Polskie" to "PL", "Espana" to "ES", "Hindi" to "IN", "Indian" to "IN", "Somali" to "SO",
        "Kurdish" to KURDISH, "Norge" to "NO", "Quebec" to QUEBEC, "Quebecois" to QUEBEC, "Quebecoise" to QUEBEC,
        "Quebecoises" to QUEBEC, "Latino" to "LAT", "Romanian" to "RO",
        "Russian" to "RU",
        "Africa" to "AF",
        // Since 1.65.0 (the owner's provider, 2026-12-23): "SRS | DEUTSCH", "VOD | NETHERLAND", "SRS | EXYU", "SRS |
        // RAMADAN 2022" (series for Ramadan are Arabic), "AS | KURDISTAN", "EU | HUNGARIA", "EU | UKRAIN", "EU | SWISS |
        // NEWS".
        "Deutsch" to "DE", "Netherland" to "NL", "Exyu" to "EXYU", "Ramadan" to "AR", "Kurdistan" to KURDISH,
        "Hungaria" to "HU", "Ukrain" to "UA", "Swiss" to "CH",
    ).map { (name, code) -> padded(name) to code }

    // The words that tell a French Canadian section (see frenchCanadian).
    private val quebecWords = listOf("Quebec", "Quebecois", "Quebecoise", "Quebecoises", "QC").map(::padded)
    private val canadaWords = listOf("Canada", "Canadian", "Canadien", "Canadienne").map(::padded)
    private val frenchWords = listOf("FR", "French", "Francais", "Francaise", "Francaises", "Francophone").map(::padded)

    /**
     * A film industry, not a language: a code in brackets at the end comes first (the owner, 2026-12-22: "FILME
     * BOLLYWOOD [DE]" is German). In [moreWords] up to 1.64.3.
     */
    /** Whether [name] is filed by a film industry's word when it has no language code: up to 1.64.3, always. */
    fun namesIndustry(name: String): Boolean = padded(name).let { n -> industryWords.any { n.contains(it.first) } }

    private val industryWords = listOf("Bollywood" to "IN").map { (name, code) -> padded(name) to code }

    /**
     * Since 1.64.2: a name in Arabic, Greek or Hebrew letters, with no code in front and no word that the rules know
     * ("مسلسلات مصريه"). Without it, such a film or series section counted as the provider's main language, and was
     * chosen by default. Persian and Kurdish names also use Arabic letters, so a name with a code in front gets no group
     * from its letters: also a code that the rules leave unknown ("IR:" is Ireland or Iran), and after a region's code
     * ("GLOBAL: [IR] ..."), the code in brackets decides.
     */
    private fun scriptGroup(name: String): String? = name.firstNotNullOfOrNull { scripts[Character.UnicodeScript.of(it.code)] }

    // All in the Basic Multilingual Plane, so one Char is one letter.
    private val scripts = mapOf(
        Character.UnicodeScript.ARABIC to "AR",
        Character.UnicodeScript.GREEK to "GR",
        Character.UnicodeScript.HEBREW to "IL",
    )

    /**
     * Category groups that share a language, the first being where it's mostly watched (for defaults, and below). Only
     * add to the end of a list, and no new languages: [groupFor] gives M3U category ids, which must stay the same.
     */
    val languageGroups: Map<String, List<String>> = mapOf(
        "en" to listOf("UK", "US", "CA", "AU", "IE"), "fr" to listOf("FR", "BE", QUEBEC), "de" to listOf("DE", "AT", "CH"),
        "es" to listOf("ES", "MX", "LAT"), "it" to listOf("IT"), "pt" to listOf("PT", "BR"), "nl" to listOf("NL", "BE"),
        "pl" to listOf("PL"), "tr" to listOf("TR"), "ar" to listOf("AR"), "el" to listOf("GR"), "ro" to listOf("RO"),
        "sv" to listOf("SE", NORDIC), "nb" to listOf("NO", NORDIC), "no" to listOf("NO", NORDIC), "da" to listOf("DK", NORDIC),
        "fi" to listOf("FI", NORDIC),
        "ru" to listOf("RU"), "hi" to listOf("IN"), "sq" to listOf("AL"), "zh" to listOf("CN"), "ko" to listOf("KR"), "ja" to listOf("JP"),
    )

    private val isoCountries = Locale.getISOCountries().toHashSet()

    /**
     * The group for a playlist entry's `tvg-country` (an ISO code, or one providers use: "UK", "USA", "LAT"…), or else
     * its `tvg-language` (an English name or an ISO 639 code): the country's own group, or the language's main one
     * ("English" → UK); for other languages, the language's English name. Null when neither says anything usable.
     */
    fun groupFor(country: String?, language: String?): String? {
        val c = country?.uppercase()?.let { aliases[it] ?: it }
        if (c != null && (c in groups || c in isoCountries)) return groupForCountry(c)
        val code = language?.let(Languages::code) ?: return null
        return languageGroups[code]?.first()
            ?: runCatching { Languages.locale(code) }.getOrNull()?.getDisplayLanguage(Locale.ENGLISH)?.ifEmpty { null }
    }
}
