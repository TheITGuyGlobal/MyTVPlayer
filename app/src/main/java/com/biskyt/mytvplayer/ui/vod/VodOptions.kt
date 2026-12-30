package com.biskyt.mytvplayer.ui.vod

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.container
import com.biskyt.mytvplayer.core.tmdb.TmdbTitle
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.ui.common.ItemAction
import com.biskyt.mytvplayer.ui.common.ItemActionsPanel
import com.biskyt.mytvplayer.ui.common.OptionPlace
import com.biskyt.mytvplayer.ui.common.favouriteAction
import com.biskyt.mytvplayer.ui.common.vodDetails
import kotlinx.coroutines.launch

/** A film or series of the playlist whose options are open: what [VodOptions] needs of it. */
data class PickedTitle(val type: String, val id: Long, val title: String)

/** [VodOptions] for a page that does not know which titles are favourites: More like this, and a person's page. */
@Composable
fun PickedTitleOptions(playlistId: Long, t: PickedTitle, onDismiss: () -> Unit) {
    val (favourite, setFavourite) = rememberFavourite(playlistId, t.type, t.id)
    VodOptions(playlistId, t, favourite, setFavourite, onDismiss)
}

/** Whether film or series [id] is a favourite (null until read), and what adds or removes it. */
@Composable
fun rememberFavourite(playlistId: Long, type: String, id: Long): Pair<Boolean?, (Boolean) -> Unit> {
    val c = LocalContext.current.container
    val favourite by remember(playlistId, type, id) { c.vod.observeFavourite(playlistId, type, id) }.collectAsState(initial = null)
    return favourite to { add -> c.appScope.launch { c.vod.setFavourite(playlistId, type, id, add) } }
}

/**
 * The options of a film's or series' card, the same everywhere (the owner, 2026-12-30: Home, the Movies and Series
 * grids, Search, More like this, a person's page and the TV's home screen): open its page, then [titleMoreActions].
 * [favourite] is null until it is known. [move] is only for a card in a row of favourites.
 */
@Composable
@Suppress("LongParameterList") // the card, and what its place does with it
fun VodOptions(
    playlistId: Long,
    card: PickedTitle,
    favourite: Boolean?,
    setFavourite: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    move: ItemAction? = null
) {
    val (type, id, title) = card
    val film = type == CAT_MOVIE
    val tmdb = rememberTmdb(LocalContext.current.container, playlistId, type, id)
    var panel by remember { mutableStateOf<TitlePanel?>(null) }
    val open = ItemAction.Open(
        stringResource(if (film) R.string.search_open_movie else R.string.search_open_series),
        vodDetails(playlistId, type, id)
    )
    val more = titleMoreActions(playlistId, type, id, title, tmdb, favourite, setFavourite, { panel = it }, move)
    // Back from one of TMDB's panels goes back to the options, on the option that opened it.
    val used = remember { mutableStateOf<OptionPlace?>(null) }
    if (panel == null) ItemActionsPanel(title, listOf(open) + more, onDismiss, used = used)
    TitlePanels(panel, playlistId, title, tmdb, film) { panel = null }
}

/**
 * What the page's More… offers for a film or series, away from its page: its favourite once [favourite] is known ("Add"
 * for a favourite would undo it), [move], a film's Download, then TMDB's options ([open] opens their panels).
 */
@Composable
@Suppress("LongParameterList") // the title, and what each option does
fun titleMoreActions(
    playlistId: Long,
    type: String,
    id: Long,
    title: String,
    tmdb: TmdbTitle?,
    favourite: Boolean?,
    setFavourite: (Boolean) -> Unit,
    open: (TitlePanel) -> Unit,
    move: ItemAction? = null
): List<ItemAction> {
    val film = type == CAT_MOVIE
    val own = listOfNotNull(
        favourite?.let { favouriteAction(it, setFavourite) },
        move,
        if (film) downloadAction(playlistId) { downloadMovie(playlistId, id, tmdb) } else null
    )
    return own + titleExtraActions(playlistId, tmdb, film, title, described = null, open)
}
