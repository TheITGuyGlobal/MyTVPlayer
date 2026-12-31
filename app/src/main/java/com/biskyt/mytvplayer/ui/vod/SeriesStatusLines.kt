package com.biskyt.mytvplayer.ui.vod

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.core.tmdb.SeriesStatus
import com.biskyt.mytvplayer.core.tmdb.TmdbTitle
import com.biskyt.mytvplayer.core.xtream.EpisodeInfo
import com.biskyt.mytvplayer.core.xtream.SeriesDetails
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import com.biskyt.mytvplayer.ui.common.formatDate
import com.biskyt.mytvplayer.ui.home.episodeCode

// What TMDB says of a series as a whole, for its library page and its TMDB page.

/** "Continuing · 2 seasons · 18 episodes": [t]'s status and counts on TMDB; null when TMDB gives none of them. */
@Composable
fun seriesStatusLine(t: TmdbTitle?): String? {
    if (t == null) return null
    return listOfNotNull(
        t.status?.let { stringResource(statusName(it)) },
        t.seasonCount?.let { pluralStringResource(R.plurals.vod_seasons, it, it) },
        t.episodeCount?.let { pluralStringResource(R.plurals.vod_episode_count, it, it) },
    ).joinToString(" · ").ifEmpty { null }
}

/**
 * The whole show's figures on its library page (see [ShowCounts]): TMDB's status, and the playlist's seasons and
 * episodes beside TMDB's totals. Specials (season 0) are not counted, as TMDB does not count them. Without TMDB, the
 * playlist's own counts, and none for a show of one season: its season's figures say it.
 */
@Composable
fun ShowCounts(t: TmdbTitle?, d: SeriesDetails?, modifier: Modifier = Modifier, stacked: Boolean = false) {
    val seasons = d?.seasons?.count { it.number > 0 }
    val episodes = d?.episodes?.count { it.season > 0 }
    val alone = t?.seasonCount == null && (seasons ?: 0) <= 1
    ShowCounts(
        t?.status,
        counted(seasons, t?.seasonCount).takeIf { !alone },
        counted(episodes, t?.episodeCount).takeIf { !alone },
        modifier,
        stacked
    )
}

/**
 * [season]'s figures over its episodes (see [SeasonCounts]): the year that it was first shown, the playlist's
 * episodes beside TMDB's count for the season.
 */
@Composable
fun SeasonCounts(t: TmdbTitle?, d: SeriesDetails, season: Int?, modifier: Modifier = Modifier) {
    val own = d.episodes.filter { season == null || it.season == season }
    val onTmdb = t?.seasons?.firstOrNull { it.number == season }
    val year = own.mapNotNull { it.airDate?.year }.minOrNull() ?: onTmdb?.airDate?.year
    SeasonCounts(year, counted(own.size, onTmdb?.episodeCount), modifier)
}

/** How many of [episodes] are not watched to the end. */
fun unwatched(episodes: List<EpisodeInfo>, progress: Map<Long, WatchProgressEntity>) = episodes.count { progress[it.id]?.finished != true }

/** "Next episode: 4 Dec 2026 · S2E9"; null when TMDB knows of no next episode, or not its date. */
@Composable
fun nextEpisodeLine(t: TmdbTitle?): String? {
    val next = t?.nextEpisode ?: return null
    val date = next.airDate ?: return null
    val code = episodeCode(next.season, next.number)
    return stringResource(R.string.vod_next_episode, "${formatDate(date)} · $code")
}

internal fun statusName(s: SeriesStatus) = when (s) {
    SeriesStatus.CONTINUING -> R.string.vod_status_continuing
    SeriesStatus.ENDED -> R.string.vod_status_ended
    SeriesStatus.CANCELLED -> R.string.vod_status_cancelled
    SeriesStatus.IN_PRODUCTION -> R.string.vod_status_in_production
    SeriesStatus.PLANNED -> R.string.vod_status_planned
    SeriesStatus.PILOT -> R.string.vod_status_pilot
}
