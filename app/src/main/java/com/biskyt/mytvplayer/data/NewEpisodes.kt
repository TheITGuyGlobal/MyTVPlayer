package com.biskyt.mytvplayer.data

import androidx.room.withTransaction
import com.biskyt.mytvplayer.core.vod.EpisodePlace
import com.biskyt.mytvplayer.core.vod.NewEpisodes
import com.biskyt.mytvplayer.core.vod.place
import com.biskyt.mytvplayer.core.xtream.EpisodeInfo
import com.biskyt.mytvplayer.core.xtream.XtreamException
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.DueSeries
import com.biskyt.mytvplayer.data.db.FollowedSeriesEntity
import com.biskyt.mytvplayer.data.db.NewEpisodeCard
import com.biskyt.mytvplayer.data.db.NewEpisodeEntity
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

private const val FINISHED = WatchProgressEntity.FINISHED_FRACTION

/**
 * Finds the new episodes of the series in the watch list (the owner, 2026-12-31), at the end of each update of the
 * series. The list of series says when the provider last changed each one ([com.biskyt.mytvplayer.data.db.SeriesEntity.lastModified]),
 * so only a changed series costs a request: its episodes, one series at a time. In most updates there is none. The first
 * look at a series costs one too, to know its episodes. What counts as new is in core's [NewEpisodes].
 *
 * An M3U playlist gives no times, but its episodes are in the database: it costs no request.
 */
class NewEpisodesCheck(
    private val db: AppDatabase,
    private val vod: VodRepository,
    private val settings: SettingsRepository,
    private val serverSlots: ServerSlots = ServerSlots(),
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val dao = db.newEpisodes()

    /**
     * Looks at [p]'s series that changed, and puts the finished ones back on "Continue watching". Nothing runs while both
     * settings are off. A request that fails changes nothing, and shows no error: the next update tries it again.
     */
    suspend fun run(p: PlaylistEntity) {
        val s = settings.current()
        if (!s.newEpisodes && !s.newEpisodesCarryOn) return
        dao.prune(p.id, FINISHED)
        val requests = Requests(p)
        val since = settings.newEpisodesSince()
        val changed = HashMap<Long, List<EpisodeInfo>>()
        dao.due(p.id).forEach { series ->
            // An answer with no episodes says nothing: the next one would make them all new.
            val episodes = requests.episodes(series.seriesId, fresh = true)?.ifEmpty { null } ?: return@forEach
            if (store(p.id, series, episodes, since)) changed[series.seriesId] = episodes
        }
        if (!s.newEpisodesCarryOn) return
        val back = HashMap<Long, List<EpisodeInfo>>()
        dao.toContinue(p.id, FINISHED).forEach { id -> (changed[id] ?: requests.episodes(id, fresh = false))?.let { back[id] = it } }
        vod.bringBack(p.id, back, clock())
    }

    /** The requests of one update of [p], one at a time: at most [MOST_REQUESTS], and none after [MOST_FAILURES] failed. */
    private inner class Requests(private val p: PlaylistEntity) {
        private var left = MOST_REQUESTS
        private var failures = 0

        /** The episodes of series [id]; null when they were not read. The next update then asks for them. */
        suspend fun episodes(id: Long, fresh: Boolean): List<EpisodeInfo>? {
            // (From the database.)
            if (p.isM3u) return vod.seriesDetails(p, id).episodes
            if (left == 0 || failures == MOST_FAILURES) return null
            left--
            return try {
                serverSlots.withSlot(p.server, again = false) { vod.seriesDetails(p, id, fresh) }.episodes
            } catch (e: IOException) {
                // (The server answered, but has nothing of this series: not a server that fails. The reason is that of the
                // first error: see withUserXtreamErrors.)
                if ((e.cause as? XtreamException)?.reason != XtreamException.Reason.NO_EPISODES) failures++
                null
            }
        }
    }

    /** Stores what a look at [series] found. Returns whether it has a new episode. */
    private suspend fun store(pid: Long, series: DueSeries, episodes: List<EpisodeInfo>, since: Long): Boolean = db.withTransaction {
        // (Deleted meanwhile: nothing of it is kept.)
        if (db.playlists().get(pid) == null) return@withTransaction false
        val now = clock()
        // Neither what came before this version, nor what came before the user added the series (the owner, 2026-12-31).
        val from = maxOf(since, series.followedAt)
        val known = series.known?.let { NewEpisodes.Known(it.added, EpisodePlace(it.season, it.number)) }
        val look = NewEpisodes.look(episodes, known, TimeUnit.MILLISECONDS.toSeconds(from), TimeUnit.MILLISECONDS.toSeconds(now))
        // The ones found before: an episode uploaded again has another id, and one that is gone goes.
        val stored = dao.of(pid, series.seriesId)
        val before = stored.mapNotNull { row ->
            val same = episodes.filter { it.season == row.season && it.number == row.number }
            (same.find { it.id == row.episodeId } ?: same.firstOrNull())?.let { row.copy(episodeId = it.id) }
        }
        val rows = before + look.new.map { e ->
            NewEpisodeEntity(pid, series.seriesId, e.season, e.number, e.id, e.addedMs(now))
        }
        if (rows != stored) {
            dao.delete(pid, series.seriesId)
            dao.insert(rows)
        }
        val follow = look.known.run { FollowedSeriesEntity(pid, series.seriesId, series.modified, added, place.season, place.number) }
        if (follow != series.known) dao.follow(follow)
        look.new.isNotEmpty()
    }

    private companion object {
        const val MOST_REQUESTS = 30
        const val MOST_FAILURES = 3
    }
}

/** When the provider added this episode, in milliseconds; [now] when it does not say, or says a time still to come. */
internal fun EpisodeInfo.addedMs(now: Long): Long = if (added > 0) minOf(TimeUnit.SECONDS.toMillis(added), now) else now

/** The oldest time to show, with cards that go after [days] (0: never): worked out again as time passes. */
private fun oldest(days: Int): Flow<Long> = flow {
    if (days == 0) return@flow emit(0)
    while (true) {
        emit(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days.toLong()))
        delay(TimeUnit.HOURS.toMillis(1))
    }
}

/**
 * The cards of the New episodes row, as the settings have it: none while the row is off. [launcher]: for the TV's home
 * screen, which never gets a restricted series.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun AppDatabase.newEpisodeCards(pid: Long, settings: Flow<Settings>, launcher: Boolean = false): Flow<List<NewEpisodeCard>> =
    settings.map { s -> if (s.newEpisodes) s.newEpisodesMost to s.newEpisodesDays else null }.distinctUntilChanged()
        .flatMapLatest { row ->
            if (row == null) return@flatMapLatest flowOf(emptyList())
            val (most, days) = row
            oldest(days).flatMapLatest { since ->
                if (launcher) {
                    newEpisodes().observeLauncher(
                        pid,
                        since,
                        most,
                        FINISHED
                    )
                } else {
                    newEpisodes().observe(pid, since, most, FINISHED)
                }
            }
        }
        .distinctUntilChanged()
