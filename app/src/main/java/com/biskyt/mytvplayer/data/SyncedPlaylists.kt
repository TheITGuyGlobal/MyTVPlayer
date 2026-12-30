package com.biskyt.mytvplayer.data

import androidx.room.withTransaction
import com.biskyt.mytvplayer.core.sync.PlaylistDetails
import com.biskyt.mytvplayer.core.sync.SyncedPlaylist
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.SyncChoiceEntity
import java.util.UUID

/**
 * What a sync did to this TV's playlists. [refresh]: new here, or with another server, login or proxy. [kept]: this TV
 * keeps one that another TV deleted, and must say so in its file.
 */
data class PlaylistsTaken(
    val refresh: List<Long> = emptyList(),
    val changed: Boolean = false,
    val removed: Boolean = false,
    val kept: Boolean = false
) {
    operator fun plus(o: PlaylistsTaken) =
        PlaylistsTaken(refresh - o.refresh.toSet() + o.refresh, changed || o.changed, removed || o.removed, kept || o.kept)
}

/** This TV's side of the playlists that the sync keeps the same, when the user turned that on (see ProgressSync). */
interface PlaylistTarget {
    /** The user turned the setting on: what other TVs deleted before now does not count here. */
    suspend fun turnedOn()

    /** All of this TV's playlists, and those deleted here, for its file. */
    suspend fun local(): List<SyncedPlaylist>

    /** Takes the changes in [others], from the other TVs' files, that are newer than this TV's. */
    suspend fun take(others: List<SyncedPlaylist>): PlaylistsTaken

    /** The sync that made the changes in [taken] is over: what they need can download. */
    fun done(taken: PlaylistsTaken)

    companion object {
        val NONE = object : PlaylistTarget {
            override suspend fun turnedOn() = Unit

            override suspend fun local() = emptyList<SyncedPlaylist>()

            override suspend fun take(others: List<SyncedPlaylist>) = PlaylistsTaken()

            override fun done(taken: PlaylistsTaken) = Unit
        }
    }
}

/**
 * Keeps each playlist's id for the sync, and when the user last changed it. They are rows of the sync's choices, which
 * no screen reads:
 * - [ChoiceKinds.PLAYLIST], of the playlist: the item is its id on every TV.
 * - [ChoiceKinds.PLAYLIST_GONE], of playlist 0: the item is a deleted playlist's id.
 *
 * A playlist gets its row the first time that it is needed. Its id is then made from its server, name and user name
 * (see [PlaylistDetails.firstId]), so that TVs that have the same playlist already agree on it.
 */
class PlaylistLog(
    private val db: AppDatabase,
    private val listener: ProgressListener = ProgressListener.NONE,
    /** Whether this TV syncs its playlists. */
    private val syncs: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.choices()

    /** The row of [p], made now if it has none: as the oldest change, so that what another TV has changed wins. */
    suspend fun row(p: PlaylistEntity): SyncChoiceEntity =
        dao.ofPlaylist(p.id, ChoiceKinds.PLAYLIST).firstOrNull() ?: put(p.id, freeId(p.details().firstId), ChoiceKinds.SEEDED_AT)

    /** The rows of the playlists that are there. */
    suspend fun rows(): List<SyncChoiceEntity> {
        val ids = db.playlists().all().mapTo(HashSet()) { it.id }
        return dao.ofKind(ChoiceKinds.PLAYLIST).filter { it.playlistId in ids }
    }

    suspend fun put(playlistId: Long, id: String, at: Long): SyncChoiceEntity {
        dao.ofPlaylist(playlistId, ChoiceKinds.PLAYLIST).filter { it.itemId != id }
            .forEach { dao.deleteItem(playlistId, ChoiceKinds.PLAYLIST, it.itemId) }
        dao.deleteItem(0, ChoiceKinds.PLAYLIST_GONE, id)
        return SyncChoiceEntity(playlistId, ChoiceKinds.PLAYLIST, id, ChoiceKinds.ON, at).also { dao.upsert(listOf(it)) }
    }

    suspend fun gone(id: String, at: Long) = dao.upsert(listOf(SyncChoiceEntity(0, ChoiceKinds.PLAYLIST_GONE, id, null, at)))

    suspend fun goneAt(id: String) = dao.get(0, ChoiceKinds.PLAYLIST_GONE, listOf(id)).firstOrNull()?.at

    /** Now, but after [last]: another TV's clock can be ahead, and this change is the newer one. */
    private fun after(last: Long?) = maxOf(clock(), (last ?: 0) + 1)

    /** The user added playlist [id]. */
    suspend fun added(id: Long) {
        db.withTransaction {
            val p = db.playlists().get(id) ?: return@withTransaction
            val gone = goneAt(p.details().firstId)
            put(id, row(p).itemId, after(gone))
        }
        listener.changed(stopped = true)
    }

    /** The user changed [old] to [new]. Its id stays, though its name or server can be others now. */
    suspend fun edited(old: PlaylistEntity, new: PlaylistEntity) {
        if (old.details() == new.details()) return
        db.withTransaction { row(old).let { put(new.id, it.itemId, after(it.at)) } }
        listener.changed(stopped = true)
    }

    /**
     * The user deletes playlist [id]: before it goes. Only a TV that syncs its playlists tells the others. The caller
     * tells [deleted] once it is gone.
     */
    suspend fun deleting(id: Long) {
        if (!syncs()) return
        db.withTransaction { db.playlists().get(id)?.let { p -> row(p).let { gone(it.itemId, after(it.at)) } } }
    }

    fun deleted() {
        if (syncs()) listener.changed(stopped = true)
    }

    /** [id], unless another playlist here has it (it was renamed since, and this one took its old name). */
    private suspend fun freeId(id: String) = if (rows().none { it.itemId == id }) id else "$id-${UUID.randomUUID()}"
}

/** Takes the other TVs' playlists through the repository, so that each change has its usual effects. */
class SyncedPlaylists(
    private val db: AppDatabase,
    private val log: PlaylistLog,
    private val playlists: PlaylistRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onDone: (PlaylistsTaken) -> Unit = {},
) : PlaylistTarget {
    private val dao = db.choices()

    override fun done(taken: PlaylistsTaken) = onDone(taken)

    override suspend fun turnedOn() = dao.upsert(listOf(SyncChoiceEntity(0, ChoiceKinds.PLAYLISTS_SINCE, "", ChoiceKinds.ON, clock())))

    /** When this TV began to sync its playlists. No row: a backup was restored since, so it begins now. */
    private suspend fun since(): Long = dao.ofKind(ChoiceKinds.PLAYLISTS_SINCE).firstOrNull()?.at ?: clock().also { turnedOn() }

    override suspend fun local(): List<SyncedPlaylist> =
        db.playlists().all().map { p -> log.row(p).let { SyncedPlaylist(it.itemId, it.at, p.details().encode()) } } +
            dao.ofKind(ChoiceKinds.PLAYLIST_GONE).map { SyncedPlaylist(it.itemId, it.at) }

    override suspend fun take(others: List<SyncedPlaylist>): PlaylistsTaken {
        val since = since()
        var taken = PlaylistsTaken()
        others.forEach { taken += if (it.deleted) takeDelete(it, since) else takePlaylist(it) }
        return taken
    }

    /**
     * A playlist that this TV had when it began to sync them (the user turned the setting on, or a backup brought it
     * back) is not deleted by what another TV did before that: it stays, and goes back to the other TVs.
     */
    private suspend fun takeDelete(d: SyncedPlaylist, since: Long): PlaylistsTaken {
        val row = log.rows().firstOrNull { it.itemId == d.id }
        val here = row?.playlistId ?: withNoRow().firstOrNull { it.details().firstId == d.id }?.id
        return when {
            here == null -> {
                // Noted, so that an older file that still has the playlist does not bring it back.
                if (d.at > (log.goneAt(d.id) ?: Long.MIN_VALUE)) log.gone(d.id, d.at)
                PlaylistsTaken()
            }
            row != null && d.at <= row.at -> PlaylistsTaken()
            row == null || d.at <= since -> {
                log.put(here, d.id, d.at + 1)
                PlaylistsTaken(kept = true)
            }
            else -> {
                playlists.removeSynced(here)
                log.gone(d.id, d.at)
                PlaylistsTaken(changed = true, removed = true)
            }
        }
    }

    private suspend fun withNoRow(): List<PlaylistEntity> {
        val known = log.rows().mapTo(HashSet()) { it.playlistId }
        return db.playlists().all().filter { it.id !in known }
    }

    private suspend fun takePlaylist(s: SyncedPlaylist): PlaylistsTaken {
        val details = s.details ?: return PlaylistsTaken() // from a newer version, perhaps
        // One write for the playlist and its row, so that a change that the user makes meanwhile comes before or after.
        val (taken, added) = db.withTransaction {
            val row = rowFor(s, details)
            val here = row?.let { db.playlists().get(it.playlistId) }
            when {
                s.at <= (log.goneAt(s.id) ?: Long.MIN_VALUE) || row != null && s.at <= row.at -> PlaylistsTaken() to null
                here == null -> {
                    val id = db.playlists().insert(PlaylistEntity(name = "", server = "", username = "", password = "").with(details))
                    log.put(id, s.id, s.at)
                    PlaylistsTaken(refresh = listOf(id), changed = true) to id
                }
                else -> {
                    val moved = playlists.updateSynced(here.with(details))
                    log.put(here.id, s.id, s.at)
                    PlaylistsTaken(refresh = if (moved) listOf(here.id) else emptyList(), changed = here.details() != details) to null
                }
            }
        }
        if (added != null) playlists.addedSynced(added)
        return taken
    }

    /** This TV's row for [s]. The same playlist, which both TVs had before, takes the other TV's id. */
    private suspend fun rowFor(s: SyncedPlaylist, details: PlaylistDetails): SyncChoiceEntity? =
        log.rows().firstOrNull { it.itemId == s.id }
            ?: withNoRow().firstOrNull { p -> p.details().firstId.let { it == s.id || it == details.firstId } }
                ?.let { log.put(it.id, s.id, ChoiceKinds.SEEDED_AT) }
}

/** [new], which the user made from this, on [now]: what they did not change is as it is now (a sync can have changed it). */
internal fun PlaylistDetails.changed(new: PlaylistDetails, now: PlaylistDetails): PlaylistDetails {
    if (this == now) return new
    fun <T> pick(field: (PlaylistDetails) -> T) = if (field(new) == field(this)) field(now) else field(new)
    val proxyFrom = if (new.proxy() == proxy()) now else new
    return PlaylistDetails(
        name = pick { it.name },
        kind = new.kind,
        server = pick { it.server },
        username = pick { it.username },
        password = pick { it.password },
        moviesUrl = pick { it.moviesUrl },
        seriesUrl = pick { it.seriesUrl },
        proxyType = proxyFrom.proxyType,
        proxyHost = proxyFrom.proxyHost,
        proxyPort = proxyFrom.proxyPort,
        proxyUsername = proxyFrom.proxyUsername,
        proxyPassword = proxyFrom.proxyPassword,
        catchupShiftMin = pick { it.catchupShiftMin }
    )
}

/** The proxy counts as one: half of one TV's and half of another's would not work. */
private fun PlaylistDetails.proxy() = listOf(proxyType, proxyHost, proxyPort, proxyUsername, proxyPassword)

/** What the user typed for this playlist. */
internal fun PlaylistEntity.details() = PlaylistDetails(
    name, kind, server, username, password, moviesUrl, seriesUrl, proxyType, proxyHost, proxyPort, proxyUsername, proxyPassword,
    catchupShiftMin
)

/** This playlist with [d]. What this TV noted about it stays. */
internal fun PlaylistEntity.with(d: PlaylistDetails) = copy(
    name = d.name,
    kind = d.kind,
    server = d.server,
    username = d.username,
    password = d.password,
    moviesUrl = d.moviesUrl,
    seriesUrl = d.seriesUrl,
    proxyType = d.proxyType,
    proxyHost = d.proxyHost,
    proxyPort = d.proxyPort,
    proxyUsername = d.proxyUsername,
    proxyPassword = d.proxyPassword,
    catchupShiftMin = d.catchupShiftMin
)
