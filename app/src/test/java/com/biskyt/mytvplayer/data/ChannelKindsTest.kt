package com.biskyt.mytvplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Where radio stations go, by the user's setting (see ChannelKinds). */
class ChannelKindsTest {
    @Test
    fun `radio stations go in Live TV, in their own section, or nowhere`() {
        assertEquals(ChannelKinds.ALL, ChannelKinds.of(radio = false, RadioMode.INCLUDE))
        assertEquals(ChannelKinds.TV, ChannelKinds.of(radio = false, RadioMode.SECTION))
        assertEquals(ChannelKinds.TV, ChannelKinds.of(radio = false, RadioMode.HIDE))
        assertEquals(ChannelKinds.RADIO, ChannelKinds.of(radio = true, RadioMode.SECTION))
        // Outside the sections (Home, Search, Catch-up): radio too, unless hidden.
        assertEquals(ChannelKinds.ALL, ChannelKinds.shown(RadioMode.SECTION))
        assertEquals(ChannelKinds.TV, ChannelKinds.shown(RadioMode.HIDE))
    }
}
