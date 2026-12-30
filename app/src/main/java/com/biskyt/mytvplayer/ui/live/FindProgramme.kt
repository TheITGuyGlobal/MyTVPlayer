package com.biskyt.mytvplayer.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.container
import com.biskyt.mytvplayer.core.epg.ProgrammeKind
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.ChannelProgramme
import com.biskyt.mytvplayer.ui.LocalNavigator
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.common.ItemAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The option of a guide programme [p] (the TV guide's and Search's) that opens its series or film in playlist
 * [playlistId], or searches for its title. Null until it is known what to look for, and when there is nothing. It
 * closes the options ([close]) first.
 */
@Composable
internal fun findAction(playlistId: Long, p: ChannelProgramme?, close: () -> Unit): ItemAction? {
    val c = LocalContext.current.container
    val nav = LocalNavigator.current
    // Looked up once for the panel (not again as the options come back).
    val kind by produceState<Int?>(null, playlistId, p) { value = p?.let { c.findKind(playlistId, it) } }
    val find = kind
    if (p == null || find == null) return null
    val label = when (find) {
        ProgrammeKind.SERIES -> stringResource(R.string.live_option_find_series)
        ProgrammeKind.MOVIE -> stringResource(R.string.live_option_find_movie)
        else -> stringResource(R.string.live_option_search_for, p.title)
    }
    return ItemAction.Run(label, stringResource(R.string.live_option_find_help)) {
        close()
        // Only if the user is still here when the lookup finishes.
        val from = nav.current
        c.appScope.launch(Dispatchers.Main) {
            val screen = c.findProgramme(playlistId, p, find)
            if (nav.current === from) nav.push(screen)
        }
    }
}

/**
 * What "find" can offer for a guide programme (a ProgrammeKind): a series, a film, or (unknown, or a playlist
 * without movies or series) a search for its title. Null for news, sport and the like, and with no title to look for.
 */
private suspend fun AppContainer.findKind(playlistId: Long, p: ChannelProgramme): Int? = when {
    p.kind == ProgrammeKind.OTHER || p.title.isBlank() -> null
    playlists.get(playlistId)?.hasVod != true -> ProgrammeKind.UNKNOWN
    else -> p.kind
}

/** The programme's series (at its episode) or film, or a search for its title when the playlist does not have it. */
private suspend fun AppContainer.findProgramme(playlistId: Long, p: ChannelProgramme, kind: Int): Screen = when (kind) {
    ProgrammeKind.SERIES -> vod.findTitle(playlistId, p.title, CAT_SERIES)?.let {
        Screen.SeriesDetails(playlistId, it, p.season, p.episode)
    }
    ProgrammeKind.MOVIE -> vod.findTitle(playlistId, p.title, CAT_MOVIE)?.let { Screen.MovieDetails(playlistId, it) }
    else -> null
} ?: Screen.Search(p.title)
