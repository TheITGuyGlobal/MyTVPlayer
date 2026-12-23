package com.biskyt.mytvplayer.core.net

import org.junit.Assert.assertEquals
import org.junit.Test

class PictureSizeTest {
    private val file = "/bnDQDRV4kRzg3NOkzOUg6q.jpg"
    private val poster = "https://image.tmdb.org/t/p/w600_and_h900_bestv2$file"

    @Test
    fun `a TMDB poster at 600 by 900 is asked for at the smallest width that is large enough`() {
        assertEquals("https://image.tmdb.org/t/p/w342$file", PictureSize.fitted(poster, 300))
        assertEquals("https://image.tmdb.org/t/p/w342$file", PictureSize.fitted(poster, 342))
        assertEquals("https://image.tmdb.org/t/p/w500$file", PictureSize.fitted(poster, 343))
        assertEquals("http://image.tmdb.org/t/p/w92$file", PictureSize.fitted(poster.replace("https", "http"), 1))
        // The address that it gives stays as it is.
        assertEquals("https://image.tmdb.org/t/p/w342$file", PictureSize.fitted("https://image.tmdb.org/t/p/w342$file", 300))
    }

    @Test
    fun `a poster is never asked for at a larger size`() {
        assertEquals(poster, PictureSize.fitted(poster, 501))
        assertEquals(poster, PictureSize.fitted(poster, 2_000))
    }

    @Test
    fun `other addresses stay as they are, also TMDB's other sizes, which can be a wide picture`() {
        listOf(
            "https://example.com/t/p/w600_and_h900_bestv2$file",
            "https://image.tmdb.org/t/p/original$file",
            "https://image.tmdb.org/t/p/w1280$file",
            "https://image.tmdb.org/t/p/w500$file",
            "http://logos.example/one.png?k=abc",
            "",
        ).forEach { assertEquals(it, PictureSize.fitted(it, 100)) }
    }
}
