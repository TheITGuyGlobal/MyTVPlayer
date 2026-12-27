package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.core.m3u.M3uEntry
import org.junit.Assert.assertEquals
import org.junit.Test

/** The ids and names of an M3U playlist's categories (see M3uCategories). */
class M3uCategoriesTest {
    private fun entry(group: String?, country: String? = null) =
        M3uEntry("x", "http://x", null, null, group, null, null, null, country = country)

    @Test
    fun `category ids carry their group, names stay the playlist's own`() {
        val news = M3uCategories.idOf(entry("Live: News", country = "SE"))
        assertEquals("SE", M3uCategories.groupOf(news))
        assertEquals("Live: News", M3uCategories.category(news).name)
        assertEquals("UK | News", M3uCategories.idOf(entry("UK | News", country = "SE"))) // the name says already
        assertEquals(null, M3uCategories.groupOf("UK | News"))
    }
}
