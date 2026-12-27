package com.biskyt.mytvplayer.ui.phone

import com.biskyt.mytvplayer.testutil.FakeTmdb
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.common.Tab
import com.biskyt.mytvplayer.ui.hasPhoneLayout
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which screens have a phone layout (see [hasPhoneLayout]): every one (the owner, 2026-11-26). */
class PhoneLayoutScreensTest {
    @Test
    fun `every screen has a phone layout`() {
        val pid = 1L
        val screens = listOf(
            Screen.Search("du"),
            Screen.Live(guide = true),
            Screen.Catchup(pid, 101),
            Screen.Person(pid, FakeTmdb.PERSON, "Timothée Chalamet", null, null, "Dune", Tab.MOVIES),
            Screen.MoreLike(pid, 31917, series = true, "Line of Duty", Tab.SERIES),
            Screen.TmdbTitle(pid, FakeTmdb.HAPPY_VALLEY, series = true, "Happy Valley", null, Tab.SERIES),
        )
        screens.forEach { assertTrue(it.toString(), it.hasPhoneLayout) }
    }
}
