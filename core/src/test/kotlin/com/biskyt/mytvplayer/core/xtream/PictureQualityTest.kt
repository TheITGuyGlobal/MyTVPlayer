package com.biskyt.mytvplayer.core.xtream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Sizes as the owner's provider gives them for the episodes of one series (2026-12-24). */
class PictureQualityTest {
    @Test
    fun `a picture's size has its usual name`() {
        assertEquals("1080p", PictureQuality.label(1920, 1080))
        assertEquals("720p", PictureQuality.label(1280, 720))
        assertEquals("720p", PictureQuality.label(1280, 726))
        assertEquals("480p", PictureQuality.label(848, 480))
        assertEquals("480p", PictureQuality.label(852, 480))
        assertEquals("360p", PictureQuality.label(640, 360))
        assertEquals("4K", PictureQuality.label(3840, 2160))
        assertEquals("576p", PictureQuality.label(720, 576))
    }

    @Test
    fun `a wide picture counts by its width, and a size between two names takes the lower one`() {
        assertEquals("1080p", PictureQuality.label(1920, 800))
        assertEquals("4K", PictureQuality.label(3840, 1600))
        assertEquals("360p", PictureQuality.label(720, 404))
        assertEquals("360p", PictureQuality.label(636, 360))
        assertEquals("120p", PictureQuality.label(160, 120))
    }

    @Test
    fun `no size gives no name`() {
        assertNull(PictureQuality.label(null, null))
        assertNull(PictureQuality.label(0, 0))
        assertEquals("1080p", PictureQuality.label(null, 1080))
        assertEquals("1080p", PictureQuality.label(1920, null))
    }
}
