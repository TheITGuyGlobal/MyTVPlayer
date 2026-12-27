package com.biskyt.mytvplayer.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SyncedPlaylistTest {
    private val details = PlaylistDetails("Döme", "xtream", "http://tv.example:8080", "me", "pä ss", proxyType = "SOCKS5", proxyPort = 1080)

    @Test
    fun `a playlist comes back as it was from the file, whose text does not show the login`() {
        val sent = SyncedPlaylist("id", 5, details.encode())
        assertEquals(details, ProgressFile.decode(ProgressFile(playlists = listOf(sent)).encode()).playlists.single().details)
        assertFalse(sent.data!!.contains("pä"))
        // Nor does a log.
        assertFalse(sent.toString().contains(sent.data!!))
        assertFalse(details.toString().contains("pä ss"))
    }

    @Test
    fun `data that is not a playlist is left out, and a file from before this has none`() {
        listOf("%%%", "bm90IGpzb24=", "e30=").forEach { assertNull(it, SyncedPlaylist("id", 1, it).details) }
        assertEquals(emptyList<SyncedPlaylist>(), ProgressFile.decode(ProgressFile().encode()).playlists)
    }

    @Test
    fun `the newest change to each playlist counts, a delete too`() {
        fun file(at: Long, data: String?) = ProgressFile(playlists = listOf(SyncedPlaylist("id", at, data)))
        assertEquals(listOf(SyncedPlaylist("id", 3)), SyncedPlaylist.newest(listOf(file(1, "a"), file(3, null), file(2, "b"))))
    }
}
