package com.biskyt.mytvplayer.core.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Section names from a real provider, filed under their language or country group. */
class CategoryLanguageDetectorTest {
    @Test
    fun `sections in no one language are Global, Scandinavian ones Nordic`() {
        assertEquals("GLOBAL", CategoryLanguageDetector.detect("GLOBAL: [24/7 O-D] DISNEY+   [1080p]"))
        assertEquals("GLOBAL", CategoryLanguageDetector.detect("MULTI: NETFLIX SERIES [4K-Q]"))
        assertEquals("NORDIC", CategoryLanguageDetector.detect("SCAN: NORDIC FILMS [4K-Q]"))
    }

    @Test
    fun `more country codes and languages are known`() {
        val cases = mapOf(
            "CAN: LOCALS [1080p]" to "CA", "QC: FILMS [1080p]" to "QC", "NZ: SKY SPORT  [1080p]" to "NZ",
            "CZ: NOVA [1080p]" to "CZ", "AT: JOYN [1080p]" to "AT", "CH: DAZN [PPV EVENTS] [1080p]" to "CH",
            "HU: SOROZAT [1080p]" to "HU", "PH: DRAMA [1080p]" to "PH", "ID: VIDIO [1080p]" to "ID",
            "CY: ΑΘΛΗΤΙΣΜΟΣ/SPORTS [1080p]" to "CY", "HK: HONGKONG SPORTS [1080p]" to "HK", "ISR: HEBREW [1080p]" to "IL",
            "IS: HEBREW SDAROT [24/7 O-D] [1080p]" to "IL", "BH: BOSNIA [1080p]" to "EXYU", "MK: MACEDONIA [1080p]" to "EXYU",
            "AFRICAN: GENERAL [1080p]" to "AF", "LA: LATINO SERIES [1080p]" to "LAT",
            "IR: PERSIAN MOVIES [1080p]" to "IR", "AS: [24/7 O-D] TAMIL [1080p]" to "IN", "AS: [24/7 O-D] BOLLYWOOD [1080p]" to "IN",
        )
        cases.forEach { (name, group) -> assertEquals(name, group, CategoryLanguageDetector.detect(name)) }
    }

    @Test
    fun `after a region's code, the rest of the name gives the language`() {
        val cases = mapOf(
            "GLOBAL: [EN] DRAMA [1080p]" to "UK", "GLOBAL: [FR] SERIES VF [1080p]" to "FR",
            "GLOBAL: [EXYU] DOMACI FILMOVI [1080p]" to "EXYU", "GLOBAL: [ALB] FILMET [1080p]" to "AL",
            "GLOBAL: [CH] CHINA [1080p]" to "CN", "GLOBAL: [HU] HUNGARIAN MOVIES [1080p]" to "HU",
            "GLOBAL: [KO] KOREAN SERIES [1080p]" to "KR", "GLOBAL: [SW] SWEDISH MOVIES [1080p]" to "SE",
            "GLOBAL: EU SPAIN DOCUMENTARY [1080p]" to "ES",
            "EU: UK GENERAL [1080p]" to "UK", "EU: SE: TV4 PLAY [1080p]" to "SE", "EU: TURK SINEMA [1080p]" to "TR",
            "EU: FRANCE GENERALE [1080p]" to "FR", "AM: USA SPORTS [1080p]" to "US", "AM: LATINO [1080p]" to "LAT",
            "AM: CANADA FRANÇAIS [1080p]" to "QC", "AS: INDIA TAMIL [1080p]" to "IN",
            // Nothing more: the region's own group, if it has one.
            "GLOBAL: [MULTI-LANG] DRAMA [1080p]" to "GLOBAL", "GLOBAL: [KU] KURDISH SERIES (SORANI) [1080p]" to "Kurdish",
            "GLOBAL: [MULTI-LANG] TURKISH SERIES [1080p]" to "GLOBAL",
        )
        cases.forEach { (name, group) -> assertEquals(name, group, CategoryLanguageDetector.detect(name)) }
        // Since 1.64.2, Kurdish is a word the rules know, as "[KU] KURDISH" above.
        assertEquals("Kurdish", CategoryLanguageDetector.detect("EU: KURDISH [1080p]"))
        // A provider's own codes in brackets after GLOBAL (the owner, 2026-12-13); elsewhere CH is Switzerland, as before.
        val own = mapOf(
            "GLOBAL: [GE] SERIES [1080p]" to "DE",
            "GLOBAL: [SW] DRAMA [1080p]" to "SE",
            "GLOBAL: [KU] KURDISH SERIES (BADINI) [1080p]" to "Kurdish",
            "GLOBAL: [SC] MOVIES [1080p]" to "NORDIC",
            "GLOBAL: [LT] LATINO MOVIES [1080p]" to "LAT",
            "GLOBAL: [CH] SERIES [1080p]" to "CN",
            "GLOBAL: [KO] DRAMA [1080p]" to "KR",
            "GLOBAL: [IR] MOVIES [1080p]" to "IR",
            "GLOBAL: [MY] ASTRO MOVIES [1080p]" to "MY",
        )
        own.forEach { (name, group) -> assertEquals(name, group, CategoryLanguageDetector.detect(name)) }
        assertEquals("CH", CategoryLanguageDetector.detect("CH: DAZN [1080p]"))
        // Since 1.67.2 (the owner's provider, 2026-12-24): the same codes in brackets at the start of a name.
        val atStart = mapOf(
            "[GE] SERIES" to "DE",
            "[GE] NETFLIX" to "DE",
            "[SW] SERIES" to "SE",
            "[SW] NETFLIX" to "SE",
            "[SW] SWEED" to "SE",
            "[MY] ASTRO MOVIES" to "MY",
            // What the name says still counts first, and so does a code that the rules know.
            "[GE] GEORGIA TV" to "GE",
            "[EN] SERIES" to "UK",
            "[DE] NEUE FILME" to "DE",
            "[SC] NORDIC SERIES" to "NORDIC",
            "[CH] CHINA SERIES" to "CN",
            // As a code at the end: before a film industry's word, and a Global code at the end gives way to it.
            "[GE] BOLLYWOOD" to "DE",
            "[GE] FILME [MULTI]" to "DE",
            "[GE] SERIES [EN]" to "UK",
            // Only the codes with one meaning at the start: these keep what they had.
            "[CH] SERIES" to "CH",
            "[LT] FILMAI" to null,
            "[SC] SERIES" to null,
            "[KO] DRAMA" to null,
        )
        atStart.forEach { (name, group) -> assertEquals(name, group, CategoryLanguageDetector.detect(name)) }
        // Not without the brackets: "GE" alone is not a code of the rules.
        assertEquals(null, CategoryLanguageDetector.detect("GE: NEWS"))
        // A country or language that the name says wins over the bracket's code.
        assertEquals("GE", CategoryLanguageDetector.detect("GLOBAL: [GE] GEORGIA TV [1080p]"))
        // After GLOBAL, MULTI or INT, an English word is not a code ("IN", "NO", "AT").
        listOf("GLOBAL: IN CINEMAS NOW [1080p]", "MULTI: NO SUBTITLES [1080p]", "GLOBAL: AT THE MOVIES [1080p]")
            .forEach { assertEquals(it, "GLOBAL", CategoryLanguageDetector.detect(it)) }
        // The old rules (for M3U ids) do not change.
        assertEquals("GLOBAL: [EN] DRAMA", null, CategoryLanguageDetector.detectAsBefore("GLOBAL: [EN] DRAMA"))
    }

    @Test
    fun `sections named in their own language or script, or with a few more codes, are known`() {
        // Names from two more providers' lists (the owner, 2026-12-21).
        val cases = mapOf(
            "أفلام أجنبية قديمه" to "AR", "مسلسلات مصريه" to "AR", "مترجمة ai مسلسلات قصيرة" to "AR",
            "ΞΕΝΕΣ ΣΕΙΡΕΣ" to "GR", "סדרות ישראליות" to "IL",
            "SVENSKA 2020 & GAMMAL" to "SE", "SVENSK SERIE" to "SE", "DANSKE FILM" to "DK", "DANSK SERIE" to "DK",
            "NORSK FILM" to "NO", "POLSKA SERIA" to "PL", "ESPAÑA NETFLIX" to "ES", "HINDI WEB SERIES" to "IN",
            "INDIAN DAILY SOAP" to "IN", "|SO| SOMALI MOVIES" to "SO", "BG - БЪЛГАРИЯ ФИЛМ" to "BG", "EX - MOVIES" to "EXYU",
            "|SCA| MULTISUB SERIES" to "NORDIC", "KU - SORANI" to "Kurdish", "NORGE FILM" to "NO", "QUÉBEC SERIES" to "QC",
            "LATINO SERIE" to "LAT", "ROMANIAN VOYO SERIES" to "RO", "AFRICA SERIES" to "AF", "RUSSIAN MOVIES" to "RU",
        )
        cases.forEach { (name, group) -> assertEquals(name, group, CategoryLanguageDetector.detect(name)) }
        // Genres, services and quality stay unknown, also with their small letters ("ᴿᴬᵂ").
        listOf("NETFLIX MOVIES", "SOCCER FOOTBALL", "8K| SPORT ON AIR ⁸ᴷ", "4K| ᵁᴴᴰ ³⁸⁴⁰ᴾ", "CS| CHRISTMAS ᴿᴬᵂ", "|SPT| SPORT UFC")
            .forEach { assertNull(it, CategoryLanguageDetector.detect(it)) }
        // Persian and Kurdish also use Arabic letters: a code in front decides, or leaves the group unknown.
        assertEquals("IR", CategoryLanguageDetector.detect("GLOBAL: [IR] فیلم ایرانی"))
        assertEquals("Kurdish", CategoryLanguageDetector.detect("GLOBAL: [KU] فیلمی کوردی"))
        assertNull(CategoryLanguageDetector.detect("IR: سریال ایرانی"))
        // M3U ids keep the old rules.
        assertNull(CategoryLanguageDetector.detectAsBefore("مسلسلات مصريه"))
        assertNull(CategoryLanguageDetector.detectAsBefore("POLSKA SERIA"))
    }

    @Test
    fun `a code in brackets at the end gives the language when there is none in front`() {
        mapOf(
            "MOVIES 2021 [EN]" to "UK",
            "FILME 1990|2020 [DE]" to "DE",
            "FILM 2019|2024 [SWE]" to "SE",
            "STRANI FILMOVI [EXYU]" to "EXYU",
            "NETFLIX [MULTI]" to CategoryLanguageDetector.GLOBAL,
            "SCA MULTISUB [4K-SCA]" to CategoryLanguageDetector.NORDIC,
            "SZINKRONIZALT FILMEK [HU]" to "HU",
            "FILM [BR]" to "BR",
            // A genre in front is not a code.
            "ACTION | THRILLER [EN]" to "UK",
            "SCI-FI | KATASTROFICZNE [PL]" to "PL",
            "DIZI/SERIE [TR]" to "TR",
            "ACTION | MOVIES [MULTI]" to CategoryLanguageDetector.GLOBAL,
            // A language named in the name decides.
            "SVENSKA FILMER [EN]" to "SE",
            "HINDI MOVIES [MULTI]" to "IN",
            // Bollywood is a film industry, not a language: the end code comes first.
            "FILME BOLLYWOOD [DE]" to "DE",
            // A code in front decides.
            "UK | MOVIES [DE]" to "UK",
            "EU: UK GENERAL [DE]" to "UK",
        ).forEach { (name, group) -> assertEquals(name, group, CategoryLanguageDetector.detect(name)) }
        // Not a language: a picture's quality, or a code with two meanings.
        listOf("MOVIES [4K]", "SPORT [1080p]", "MOVIES [HD]", "LOI [IR]", "SPORT UFC [SPT]").forEach {
            assertNull(it, CategoryLanguageDetector.detect(it))
        }
        // After a region's code too. A Global code at the end is not a language: Bollywood is India.
        assertEquals("DE", CategoryLanguageDetector.detect("GLOBAL: FILME BOLLYWOOD [DE]"))
        assertEquals("DE", CategoryLanguageDetector.detect("GLOBAL: [GE] BOLLYWOOD"))
        assertEquals("IN", CategoryLanguageDetector.detect("BOLLYWOOD MOVIES [MULTI]"))
        // Without a code, Bollywood is still India.
        assertEquals("IN", CategoryLanguageDetector.detect("BOLLYWOOD MOVIES"))
        assertEquals("IN", CategoryLanguageDetector.detect("GLOBAL: BOLLYWOOD"))
        // M3U ids stay as they were.
        assertNull(CategoryLanguageDetector.detectAsBefore("FILM [BR]"))
    }

    @Test
    fun `a code for the kind of list in front is left out, and the rest gives the language`() {
        mapOf(
            "SRS | EN | DRAMA" to "UK",
            "VOD | FR | ACTION" to "FR",
            "VOD | NETFLIX [DE]" to "DE",
            "srs - TURKISH" to "TR",
            "VOD | XXX" to CategoryLanguageDetector.ADULT,
        ).forEach { (name, group) -> assertEquals(name, group, CategoryLanguageDetector.detect(name)) }
        // More names of the same provider.
        mapOf(
            "SRS | DEUTSCH" to "DE",
            "VOD | NETHERLAND" to "NL",
            "SRS | EXYU" to "EXYU",
            "SRS | RAMADAN KHALIJI 24" to "AR",
            "AS | KURDISTAN" to "Kurdish",
            "EU | HUNGARIA" to "HU",
            "EU | UKRAIN" to "UA",
            "EU | SWISS | NEWS" to "CH",
            "VOD | DE - BOLLYWOOD" to "DE",
        ).forEach { (name, group) -> assertEquals(name, group, CategoryLanguageDetector.detect(name)) }
        assertNull(CategoryLanguageDetector.detect("VOD | ACTION"))
        assertEquals("EN | DRAMA", CategoryLanguageDetector.withoutKind("SRS | EN | DRAMA"))
        assertEquals("ACTION", CategoryLanguageDetector.withoutKind("VOD|ACTION"))
        // Not a code: a word, or the whole name.
        assertEquals("VODAFONE TV", CategoryLanguageDetector.withoutKind("VODAFONE TV"))
        assertEquals("VOD |", CategoryLanguageDetector.withoutKind("VOD |"))
        // M3U ids stay as they were.
        assertNull(CategoryLanguageDetector.detectAsBefore("SRS | EN | DRAMA"))
    }

    @Test
    fun `French Canadian sections are apart from English Canadian ones`() {
        // The owner's providers (2026-12-23).
        listOf(
            "QC - NETFLIX", "|QC| FILMS", "NOËL [QC]", "QUÉBEC SERIES", "SRS | CA - QUEBECOIS", "AM | CA | QUÉBEC", "CA| FRENCH",
            "FR | QUÉBEC", "CA-FR: CINÉMA", "FR-CA: CINÉMA", "FRENCH CANADIAN MOVIES",
            "SÉRIES QUÉBÉCOISES", "FR | SÉRIE QUÉBÉCOISE", "CA | SÉRIES QUÉBÉCOISES"
        ).forEach { assertEquals(it, CategoryLanguageDetector.QUEBEC, CategoryLanguageDetector.detect(it)) }
        listOf("CA| ENGLISH", "CA| QMJHL PPV", "CA| FRENCH OPEN", "AM | CA | GENERAL", "CANADA SPORTS")
            .forEach { assertEquals(it, "CA", CategoryLanguageDetector.detect(it)) }
        listOf("FR| CINEMA", "FRENCH MOVIES", "FR| CAN 2025", "FR | ÇA TOURNE").forEach {
            assertEquals(it, "FR", CategoryLanguageDetector.detect(it))
        }
        // M3U ids stay as they were.
        assertNull(CategoryLanguageDetector.detectAsBefore("QC - NETFLIX"))
    }

    @Test
    fun `no-break spaces in a name count as spaces, and a code with two meanings has one after its continent`() {
        // The owner's provider, 2026-12-23.
        assertEquals("ES", CategoryLanguageDetector.detect("EU\u00A0|\u00A0ES\u00A0|\u00A0RADIO"))
        assertEquals("PT", CategoryLanguageDetector.detect("EU\u00A0|\u00A0PT\u00A0|\u00A0ESPORTES"))
        assertEquals("CA", CategoryLanguageDetector.detect("AM | CA\u00A0|\u00A0NHL PPV"))
        assertEquals("IS", CategoryLanguageDetector.detect("EU | IS | VIAPLAY PPV"))
        assertEquals("IS", CategoryLanguageDetector.detect("EU | IS | ICELAND"))
        // Not without the continent.
        assertNull(CategoryLanguageDetector.detect("IS | SPORT"))
    }

    @Test
    fun `codes with two meanings, and genres, stay unknown`() {
        // IR is Ireland and Iran, IS Israel and Iceland, LV Latin and Latvia, KO Kosovo and Korean; HR, MU and SPT are
        // horse racing, music and sport.
        listOf(
            "IR: LOI [PPV EVENTS] [1080p]",
            "IS: YES BOXES [1080p]",
            "LV: VIX [1080p]",
            "HR: HORSE RACING [1080p]",
            "MU: MUSIC CONCERTS [1080p]",
            "SPT: SPORT UFC [1080p]",
            "KO: KBS [1080p]",
        ).forEach { assertNull(it, CategoryLanguageDetector.detect(it)) }
    }

    @Test
    fun `M3U category ids keep being made the old way`() {
        // A name only the new rules know stays unknown to the old ones, so its M3U id (and its choices) don't change.
        assertNull(CategoryLanguageDetector.detectAsBefore("GLOBAL: MOVIES"))
        assertNull(CategoryLanguageDetector.detectAsBefore("Tamil Movies"))
        assertEquals("UK", CategoryLanguageDetector.detectAsBefore("UK | NEWS"))
    }

    @Test
    fun `adult sections are Adult, whatever their language`() {
        listOf(
            "18: FOR ADULTS [1080p]", "GLOBAL: FOR ADULTS [1080p]", "UK | XXX", "Adult Movies", "Adults 18+", "|EN| PORN",
            "LAT | +18 ADULTOS", "FR: ADULTES", "DE: ERWACHSENE",
        )
            .forEach { assertEquals(it, "ADULT", CategoryLanguageDetector.detect(it)) }
        // Not words that only contain them, nor an 18 that isn't a section code.
        listOf(
            "UK: ADULTSWIM",
            "UK | 18 TO PARTY",
            "FR: XXXL SPORT",
            "US | ADULT SWIM",
            "NETFLIX ADULT-SWIM",
            "Adult Animation",
            "Young Adult Books",
            "UK | MOVIES 2018+",
        ).forEach {
            assertNotEquals(it, "ADULT", CategoryLanguageDetector.detect(it))
        }
        // M3U ids keep the old rules.
        assertNull(CategoryLanguageDetector.detectAsBefore("18: FOR ADULTS"))
    }
}
