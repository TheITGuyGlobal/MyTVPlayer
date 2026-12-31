package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.core.epg.ChannelNames
import com.biskyt.mytvplayer.core.vod.LibraryMatch
import com.biskyt.mytvplayer.core.vod.VodTitles
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.CopyChannel
import com.biskyt.mytvplayer.data.db.CopyTitle
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.VOD_EPISODE
import com.biskyt.mytvplayer.data.db.VOD_MOVIE
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import java.io.IOException

/**
 * Favourites and watch progress between playlists (the owner, 2026-12-13): [copy] copies them from another playlist,
 * and [rematch] finds them again in the same playlist after its provider changed its lists. Items are found by their
 * names (see LibraryMatch), as the ids differ. It goes through the repositories, so the sync between TVs takes the
 * changes as the user's own.
 */
class PlaylistCopy(
    private val db: AppDatabase,
    private val playlists: PlaylistRepository,
    private val channels: ChannelRepository,
    private val vod: VodRepository
) {
    /** What was copied or moved, and the names that were not found (favourites, and titles with progress). */
    data class Result(val channels: Int, val films: Int, val series: Int, val progress: Int, val notFound: List<String>)

    /** A playlist's lists, read once for each run. */
    private class Lists(val channels: List<CopyChannel>, val films: List<CopyTitle>, val series: List<CopyTitle>) {
        fun titles(type: String) = if (type == CAT_MOVIE) films else series
    }

    private suspend fun lists(pid: Long) = Lists(db.channels().copyNames(pid), db.vod().copyMovies(pid), db.vod().copySeries(pid))

    /** Copies [from]'s favourites (after the ones [to] has) and its progress (unless [to] has newer). [from] stays as it is. */
    suspend fun copy(from: Long, to: Long): Result {
        val target = requireNotNull(playlists.get(to)) { "No playlist $to" }
        val source = lists(from)
        val here = lists(to)
        val notFound = ArrayList<String>()
        val copied = TYPES.map { copyFavourites(from, to, it, source, here, notFound) }
        val progress = copyProgress(db.vod().progressOf(from), source, target, here, notFound)
        return Result(copied[0], copied[1], copied[2], progress, notFound.distinct())
    }

    /** [pid]'s favourites of [type] (channels, films or series), in their order, restricted ones too. */
    private suspend fun favourites(pid: Long, type: String): List<Long> = if (type == CAT_LIVE) {
        db.favourites().all(pid).sortedBy { it.position }.map { it.streamId }
    } else {
        db.vod().favourites(pid, type).sortedBy { it.position }.map { it.itemId }
    }

    @Suppress("LongParameterList") // The run's lists, read once and shared by each type.
    private suspend fun copyFavourites(from: Long, to: Long, type: String, source: Lists, here: Lists, notFound: MutableList<String>): Int {
        val ids = favourites(from, type)
        if (ids.isEmpty()) return 0
        val names: Map<Long, String>
        val matches: Map<Long, Long>
        if (type == CAT_LIVE) {
            val byId = source.channels.associateBy { it.streamId }
            names = ids.mapNotNull { byId[it] }.associate { it.streamId to it.name }
            matches = LibraryMatch.channels(ids.mapNotNull { byId[it]?.let(::channel) }, here.channels.map(::channel))
        } else {
            val byId = source.titles(type).associateBy { it.id }
            names = ids.mapNotNull { byId[it] }.associate { it.id to it.title }
            matches = LibraryMatch.titles(ids.mapNotNull { byId[it]?.let(::title) }, here.titles(type).map(::title))
        }
        val already = favourites(to, type).toHashSet()
        var copied = 0
        for (id in ids) {
            val name = names[id] ?: continue
            val match = matches[id]
            when {
                match == null -> notFound += name
                already.add(match) -> {
                    setFavourite(to, type, match, true)
                    copied++
                }
            }
        }
        return copied
    }

    private suspend fun copyProgress(
        rows: List<WatchProgressEntity>,
        source: Lists,
        target: PlaylistEntity,
        here: Lists,
        notFound: MutableList<String>
    ): Int {
        val films = rows.filter { it.kind == VOD_MOVIE }
        val sourceFilms = source.films.associateBy { it.id }
        val filmMatches = LibraryMatch.titles(
            films.map {
                sourceFilms[it.itemId]?.let(::title) ?: fallback(it, it.itemId)
            },
            here.films.map(::title)
        )
        var copied = films.count { row ->
            filmMatches[row.itemId]?.let { save(row, target.id, it, vod.movie(target.id, it)?.posterUrl) } ==
                true
        }
        val sourceSeries = source.series.associateBy { it.id }
        val episodes = rows.filter { it.kind == VOD_EPISODE && it.seriesId != null }.groupBy { it.seriesId!! }
        val showMatches = LibraryMatch.titles(
            episodes.map { (id, list) -> sourceSeries[id]?.let(::title) ?: fallback(list.first(), id) },
            here.series.map(::title)
        )
        for ((seriesId, list) in episodes) copied += moveEpisodes(target, list, showMatches[seriesId], notFound).size
        return copied
    }

    /**
     * Matches [pid]'s favourites and progress again after its provider changed its lists. An item whose id still names
     * the title or channel that it saved stays. Another is found again by its saved name (see FavouriteEntity.savedName,
     * WatchProgressEntity.title), and takes its old place. A favourite not found stays if its id names nothing, and
     * goes if its id now names something else. A moved progress entry's old entry goes, so that its id cannot show
     * progress on another title.
     */
    suspend fun rematch(pid: Long): Result {
        val playlist = requireNotNull(playlists.get(pid)) { "No playlist $pid" }
        // Episode lists kept from before the change can be another series' now.
        vod.forgetDetails(pid)
        db.newEpisodes().forget(pid)
        val here = lists(pid)
        val notFound = ArrayList<String>()
        val moved = TYPES.map { rematchFavourites(pid, it, here, notFound) }
        val progress = rematchProgress(playlist, here, notFound)
        // Each favourite's saved name is its item's now, so that a second re-match finds nothing to do.
        db.favourites().fillSavedNames(pid, all = true)
        db.vod().fillSavedNames(pid, all = true)
        return Result(moved[0], moved[1], moved[2], progress, notFound.distinct())
    }

    private class Saved(val id: Long, val place: Long, val at: Long, val name: String?, val year: Int?, val group: String?)

    private suspend fun rematchFavourites(pid: Long, type: String, here: Lists, notFound: MutableList<String>): Int {
        // From the favourites themselves: the lists of favourites leave out one whose item is gone.
        val saved = if (type == CAT_LIVE) {
            db.favourites().all(pid).map { Saved(it.streamId, it.position, it.addedAt, it.savedName, null, it.savedLang) }
        } else {
            db.vod().favourites(pid, type).map { Saved(it.itemId, it.position, it.addedAt, it.savedName, it.savedYear, it.savedLang) }
        }
        val names = if (type == CAT_LIVE) {
            here.channels.associate { it.streamId to ChannelNames.normalize(it.name) }
        } else {
            here.titles(type).associate { it.id to VodTitles.key(it.title) }
        }
        val stale = saved.filter { f -> f.name != null && names[f.id] != key(type, f.name) }
        if (stale.isEmpty()) return 0
        val matches = if (type == CAT_LIVE) {
            LibraryMatch.channels(stale.map { LibraryMatch.Channel(it.id, it.name!!, null, it.group) }, here.channels.map(::channel))
        } else {
            LibraryMatch.titles(stale.map { LibraryMatch.Title(it.id, it.name!!, it.year, it.group) }, here.titles(type).map(::title))
        }
        val kept = saved.mapTo(HashSet()) { it.id }
        var moved = 0
        for (f in stale) {
            val match = matches[f.id]
            if (match == null) {
                notFound += f.name!!
                // Its id names something else now: no longer a favourite. Naming nothing, it does no harm.
                if (f.id in names) setFavourite(pid, type, f.id, false)
                continue
            }
            setFavourite(pid, type, f.id, false)
            if (kept.add(match)) {
                setFavourite(pid, type, match, true, f.at)
                // In the old one's place, so that the user's order stays.
                val place = mapOf(match to f.place)
                if (type == CAT_LIVE) channels.setFavouritePositions(pid, place) else vod.setFavouritePositions(pid, type, place)
            }
            moved++
        }
        return moved
    }

    /** How [name] compares with the names of the lists: a channel's without its prefix and tags, a title's key. */
    private fun key(type: String, name: String) = if (type == CAT_LIVE) ChannelNames.normalize(name) else VodTitles.key(name)

    private suspend fun rematchProgress(playlist: PlaylistEntity, here: Lists, notFound: MutableList<String>): Int {
        val rows = db.vod().progressOf(playlist.id)
        val films = here.films.associate { it.id to VodTitles.key(it.title) }
        val staleFilms = rows.filter { r -> r.kind == VOD_MOVIE && films[r.itemId] != VodTitles.key(r.title) }
        val filmMatches = LibraryMatch.titles(
            staleFilms.map {
                fallback(it, it.itemId)
            },
            here.films.map(::title),
            chosen(playlist.id, CAT_MOVIE)
        )
        var moved = 0
        for (row in staleFilms) {
            val id = filmMatches[row.itemId]
            if (id == null) {
                notFound += row.title
            } else if (save(row, playlist.id, id, vod.movie(playlist.id, id)?.posterUrl)) {
                vod.forgetProgress(row)
                moved++
            }
        }
        // Each entry by its own title: after a change, entries of one series id can be of two series.
        val series = here.series.associate { it.id to VodTitles.key(it.title) }
        val staleEpisodes = rows.filter { r -> r.kind == VOD_EPISODE && r.seriesId != null && series[r.seriesId] != VodTitles.key(r.title) }
            .groupBy { it.seriesId!! to VodTitles.key(it.title) }.values.toList()
        val showMatches = LibraryMatch.titles(
            staleEpisodes.mapIndexed { i, list -> fallback(list.first(), i.toLong()) },
            here.series.map(::title),
            chosen(playlist.id, CAT_SERIES)
        )
        staleEpisodes.forEachIndexed { i, list ->
            val saved = moveEpisodes(playlist, list, showMatches[i.toLong()], notFound)
            // Only the entries that moved: one not found keeps its progress for a later re-match. One whose episode kept
            // its id is the same entry, saved with its new series.
            saved.filter { (old, new) -> old.itemId != new }.forEach { (old, _) -> vod.forgetEpisode(playlist.id, old.itemId) }
            moved += saved.size
        }
        return moved
    }

    /**
     * Saves each of [list] (one series' progress) as the same season and episode of [show] in [target]'s episode list.
     * Returns each entry saved (as it was) with its new episode id. A series not found, or with no episode found, goes
     * in [notFound].
     */
    private suspend fun moveEpisodes(
        target: PlaylistEntity,
        list: List<WatchProgressEntity>,
        show: Long?,
        notFound: MutableList<String>
    ): List<Pair<WatchProgressEntity, Long>> {
        val byNumber = show?.let {
            try {
                vod.seriesDetails(target, it).episodes.associateBy { e -> e.season to e.number }
            } catch (_: IOException) {
                null
            }
        }
        // The series' own picture, read once for its episodes.
        val cover = show?.takeIf { byNumber != null }?.let { vod.series(target.id, it)?.coverUrl }
        val saved = list.mapNotNull { row ->
            val episode = byNumber?.get(row.season to row.episode) ?: return@mapNotNull null
            val moved = moved(row, target.id, episode.id, cover, show)
            // The same entry (an episode that kept its id in the same playlist) is saved with its new series as it is.
            val same = moved.playlistId == row.playlistId && moved.itemId == row.itemId
            (row to episode.id).takeIf { if (same) vod.saveProgress(moved).let { true } else save(moved, listed = cover != null) }
        }
        // Not found: no episode of it is in the list (one already up to date there is found).
        if (list.none { byNumber?.containsKey(it.season to it.episode) == true }) notFound += list.first().title
        return saved
    }

    /** The language groups of [pid]'s ticked categories of [type]: where a title without one is looked for first. */
    private suspend fun chosen(pid: Long, type: String): Set<String> =
        db.categories().all(pid, type).filter { it.included }.mapNotNullTo(HashSet()) { it.lang }

    /**
     * [row] as item [id] of playlist [pid] (an episode: of series [seriesId] there), with the [picture] that the
     * playlist's lists have for that film or series, if they have one. The saved picture is the other playlist's, or
     * the one of the id before: its address can have a key that is too old, and then it does not load (the owner,
     * 2026-12-24: after a copy, Continue watching had no posters).
     */
    private fun moved(row: WatchProgressEntity, pid: Long, id: Long, picture: String?, seriesId: Long? = row.seriesId) =
        row.copy(playlistId = pid, itemId = id, seriesId = seriesId, imageUrl = picture ?: row.imageUrl)

    /** Saves a film's [row] as film [id] of playlist [pid], with the [picture] that the playlist's lists have for it. */
    private suspend fun save(row: WatchProgressEntity, pid: Long, id: Long, picture: String?) =
        save(moved(row, pid, id, picture), listed = picture != null)

    /**
     * Saves [row] unless its playlist has the same item's progress from later. With [listed] ([row]'s picture is the
     * one that the playlist's lists have), the same progress that is there with another picture gets [row]'s: one
     * copied before 1.66.7 has the other playlist's picture, and a second copy puts it right.
     */
    private suspend fun save(row: WatchProgressEntity, listed: Boolean): Boolean {
        val there = vod.progress(row.playlistId, row.kind, row.itemId)
        if (there != null && there.updatedAt >= row.updatedAt) {
            if (listed && there.updatedAt == row.updatedAt && there.imageUrl != row.imageUrl) {
                vod.saveProgress(there.copy(imageUrl = row.imageUrl))
            }
            return false
        }
        vod.saveProgress(row)
        return true
    }

    private suspend fun setFavourite(pid: Long, type: String, id: Long, favourite: Boolean, at: Long = System.currentTimeMillis()) =
        if (type == CAT_LIVE) channels.setFavourite(pid, id, favourite, at) else vod.setFavourite(pid, type, id, favourite, at)

    private fun channel(c: CopyChannel) = LibraryMatch.Channel(c.streamId, c.name, c.providerEpgId, c.lang)

    private fun title(t: CopyTitle) = LibraryMatch.Title(t.id, t.title, t.year, t.lang)

    /** A title by the name its progress saved, as [id] (no language: found in the user's groups, or if unshared). */
    private fun fallback(row: WatchProgressEntity, id: Long) = VodTitles.clean(row.title, row.kind == VOD_EPISODE).let {
        LibraryMatch.Title(id, it.title, it.year, null)
    }

    private companion object {
        val TYPES = listOf(CAT_LIVE, CAT_MOVIE, CAT_SERIES)
    }
}
