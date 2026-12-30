package com.biskyt.mytvplayer.core.sync

import kotlin.io.encoding.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A playlist of the user, as a TV last changed it at [at]: only in the file of a TV with "Sync playlists too" on.
 * [id] names the playlist on every TV, and stays when its name, server or login change. [data] holds its details, with
 * the login (see [PlaylistDetails.encode]). Null: the playlist was deleted.
 */
@Serializable
data class SyncedPlaylist(val id: String, val at: Long, val data: String? = null) {
    val deleted: Boolean get() = data == null

    /** Null when deleted, and for data that this version cannot read. */
    val details: PlaylistDetails? get() = data?.let(PlaylistDetails::decode)

    // Not the login in a log or a crash report.
    override fun toString() = "SyncedPlaylist(id=$id, at=$at, deleted=$deleted)"

    companion object {
        /** The newest change to each playlist in [files]. */
        fun newest(files: List<ProgressFile>): List<SyncedPlaylist> =
            files.flatMap { it.playlists }.groupBy { it.id }.map { (_, changes) -> changes.maxBy { it.at } }
    }
}

/** What the user typed for a playlist. The fields match the app's saved playlist. */
@Serializable
data class PlaylistDetails(
    val name: String,
    val kind: String,
    val server: String,
    val username: String = "",
    val password: String = "",
    val moviesUrl: String? = null,
    val seriesUrl: String? = null,
    val proxyType: String? = null,
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
    val proxyUsername: String? = null,
    val proxyPassword: String? = null,
    val catchupShiftMin: Int? = null,
) {
    /**
     * The id that this playlist starts with (see [SyncedPlaylist.id]): the same on each TV that has it already. Its key in
     * the sync's file, and the user name: two accounts at one provider, with the same name, are not one playlist.
     */
    val firstId: String get() {
        val url = server.toHttpUrlOrNull()
        val user = username.ifEmpty { url?.queryParameter("username") ?: url?.queryParameter("user").orEmpty() }
        return ProgressFile.playlistKey(kind, server, "$name\n$user")
    }

    /** JSON in base64: not plain to see in the file, but not encrypted (the owner's choice, 2026-12-27). */
    fun encode(): String = Base64.encode(json.encodeToString(serializer(), this).encodeToByteArray())

    override fun toString() = "PlaylistDetails($kind)"

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Null for text that is not a playlist's details. (Both errors are an IllegalArgumentException.) */
        fun decode(data: String): PlaylistDetails? = try {
            json.decodeFromString(serializer(), Base64.decode(data).decodeToString())
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
