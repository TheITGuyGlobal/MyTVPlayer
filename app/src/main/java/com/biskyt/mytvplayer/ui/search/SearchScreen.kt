package com.biskyt.mytvplayer.ui.search

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.ChannelKinds
import com.biskyt.mytvplayer.data.SearchKind
import com.biskyt.mytvplayer.data.SearchLimits
import com.biskyt.mytvplayer.data.SearchRepository
import com.biskyt.mytvplayer.data.SearchResults
import com.biskyt.mytvplayer.data.categoryLabel
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.ChannelProgramme
import com.biskyt.mytvplayer.data.db.ProgrammeHit
import com.biskyt.mytvplayer.data.db.VodCard
import com.biskyt.mytvplayer.data.db.VodHit
import com.biskyt.mytvplayer.data.programmeTitle
import com.biskyt.mytvplayer.ui.LocalNavigator
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.appViewModel
import com.biskyt.mytvplayer.ui.common.AppIcons
import com.biskyt.mytvplayer.ui.common.ChannelCard
import com.biskyt.mytvplayer.ui.common.ChannelLogo
import com.biskyt.mytvplayer.ui.common.GLOW_GAP
import com.biskyt.mytvplayer.ui.common.Muted
import com.biskyt.mytvplayer.ui.common.OnNowLabel
import com.biskyt.mytvplayer.ui.common.OneLine
import com.biskyt.mytvplayer.ui.common.PillButton
import com.biskyt.mytvplayer.ui.common.PosterCard
import com.biskyt.mytvplayer.ui.common.SectionTitle
import com.biskyt.mytvplayer.ui.common.TabScaffold
import com.biskyt.mytvplayer.ui.common.TvCard
import com.biskyt.mytvplayer.ui.common.TvTextField
import com.biskyt.mytvplayer.ui.common.collectIds
import com.biskyt.mytvplayer.ui.common.formatDayTime
import com.biskyt.mytvplayer.ui.common.guideNowNext
import com.biskyt.mytvplayer.ui.common.isLive
import com.biskyt.mytvplayer.ui.common.rememberMinuteClock
import com.biskyt.mytvplayer.ui.common.restoreFocusIf
import com.biskyt.mytvplayer.ui.common.titledRow
import com.biskyt.mytvplayer.ui.common.vodDetails
import com.biskyt.mytvplayer.ui.live.ChannelOptionsPanel
import com.biskyt.mytvplayer.ui.live.findAction
import com.biskyt.mytvplayer.ui.phone.PhoneSearch
import com.biskyt.mytvplayer.ui.theme.LocalFormFactor
import com.biskyt.mytvplayer.ui.theme.Palette
import com.biskyt.mytvplayer.ui.vod.PickedTitle
import com.biskyt.mytvplayer.ui.vod.VodOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class SearchViewModel(private val c: AppContainer, initialQuery: String = "") : ViewModel() {
    val query = MutableStateFlow(initialQuery)

    /** What was searched, in which playlist, and what was found (null: too short to search; see [failed]). */
    data class Found(
        val playlistId: Long = 0,
        val query: String = "",
        val results: SearchResults? = null,
        val failed: Boolean = false,
        val limits: SearchLimits = SearchLimits()
    )

    /** The search (playlist and text) that "More results" raised the limits for, with them: another search starts again. */
    private val raised = MutableStateFlow(Triple(0L, "", SearchLimits()))

    /** The kind that "More results" was last chosen for, and how many it showed then: the first new one takes the focus. */
    var moreFrom: Pair<SearchKind, Int>? = null

    /** Shows more results of [kind], for the search shown. */
    fun showMore(kind: SearchKind) {
        val now = found.value
        moreFrom = kind to (now.results?.count(kind) ?: return)
        raised.value = Triple(now.playlistId, now.query, now.limits.more(kind))
    }

    /** Results for the query once typing pauses; the previous results stay up meanwhile. */
    val found: StateFlow<Found> =
        combine(c.settings.activePlaylistId, query.debounce(300).map { it.trim() }.distinctUntilChanged(), raised) { pid, q, more ->
            Triple(pid, q, more.third.takeIf { more.first == pid && more.second == q } ?: SearchLimits())
        }
            .distinctUntilChanged()
            .mapLatest { (pid, q, limits) ->
                // A failed search (e.g. the database busy rebuilding) is shown, never allowed to end searching.
                try {
                    Found(pid, q, search(pid, q, limits), limits = limits)
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    Log.w("Search", "Search failed", e)
                    Found(pid, q, failed = true)
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Found())

    /**
     * The results for [q]. When only the limit of one kind differs from the results shown ("More results"), only that
     * kind is read again. Any other search for the same text reads them all again.
     */
    private suspend fun search(pid: Long, q: String, limits: SearchLimits): SearchResults? {
        val kinds = ChannelKinds.shown(c.settings.current().radio)
        val shown = found.value.takeIf { it.playlistId == pid && it.query == q && !it.failed }
        val raisedFor = SearchKind.entries.filter { shown != null && limits.of(it) != shown.limits.of(it) }
        val results = shown?.results
        return if (results != null && raisedFor.size == 1) {
            c.search.more(results, raisedFor.single(), SearchRepository.Asked(pid, q, kinds, limits))
        } else {
            c.search.search(pid, q, kinds, limits)
        }
    }

    private val playlistId = c.settings.activePlaylistId.stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    /** What's on the channels found; read again for another playlist (switched to while Search waited behind). */
    val nowNext = guideNowNext(viewModelScope, c) { playlistId.value }

    init {
        viewModelScope.launch { playlistId.drop(1).collect { nowNext.refreshAll() } }
    }

    /** The active playlist's favourites: marked on the results, and for the options panel (null until read). */
    val favourites = c.favourites

    fun setChannelFavourite(pid: Long, streamId: Long, favourite: Boolean) =
        viewModelScope.launch { c.channels.setFavourite(pid, streamId, favourite) }

    /** Hides [ch] from the channel lists and from later searches (the results shown now keep it). */
    fun hide(ch: ChannelEntity) = viewModelScope.launch { c.channels.setHidden(ch.playlistId, ch.streamId, true) }

    fun setVodFavourite(pid: Long, type: String, id: Long, favourite: Boolean) =
        viewModelScope.launch { c.vod.setFavourite(pid, type, id, favourite) }

    /** The result last opened (see [resultKey]): back from it, the focus returns to it. */
    var opened: String? = null

    /** Set on returning to the results, until the result last opened has the focus again. */
    var restoreFocusPending by mutableStateOf(false)

    /** Where the phone's list of results was scrolled to, for back from a result. */
    val phoneList = LazyListState()

    /** The channel of [picked], and the programme picked as the guide has it (what kind it is, and its description). */
    internal suspend fun read(pid: Long, picked: Picked.Channel): Pair<ChannelEntity?, ChannelProgramme?> =
        c.channels.get(pid, picked.streamId) to picked.programme?.let {
            c.epg.withDetails(pid, ChannelProgramme(it.streamId, it.startMs, it.stopMs, it.title, it.subtitle, null))
        }
}

/** A search result whose options panel is open. */
internal sealed interface Picked {
    /** A channel, or the [programme] found on it. */
    data class Channel(val streamId: Long, val programme: ProgrammeHit? = null) : Picked
    data class Vod(val type: String, val card: VodCard) : Picked
}

/** One search box for channels, series, movies and TV programmes (shown in that order). */
@Composable
fun SearchScreen(initialQuery: String = "") {
    val vm = appViewModel { SearchViewModel(it, initialQuery) }
    vm.nowNext.PauseWhenHidden()
    if (!LocalFormFactor.current.isTv) return PhoneSearch(vm)
    val nav = LocalNavigator.current
    val query by vm.query.collectAsState()
    val found = vm.found.collectAsState().value
    val pid = found.playlistId
    val searched = found.query
    val results = found.results
    val now by rememberMinuteClock()
    val favouriteChannels = vm.favourites.channels.collectIds()
    val favouriteSeries = vm.favourites.series.collectIds()
    val favouriteMovies = vm.favourites.movies.collectIds()
    // The keyboard is up on arrival, ready to type.
    val editing = rememberSaveable { mutableStateOf(true) }
    var picked by remember { mutableStateOf<Picked?>(null) }
    LaunchedEffect(Unit) { vm.restoreFocusPending = vm.opened != null }
    // After "More results", the first of the new results takes the focus, as a result does on the way back to it.
    LaunchedEffect(results) {
        val (kind, shown) = vm.moreFrom ?: return@LaunchedEffect
        vm.moreFrom = null
        vm.opened = results?.keyAt(kind, shown) ?: return@LaunchedEffect
        vm.restoreFocusPending = true
    }

    /** "More results" at the end of the [kind] that has more. */
    fun more(kind: SearchKind): (@Composable () -> Unit)? =
        if (results != null && kind in results.more) ({ MoreResults { vm.showMore(kind) } }) else null

    /** Back from a result, the focus goes to it again. */
    @Composable
    fun returnFocus(key: String) = Modifier.restoreFocusIf(vm.restoreFocusPending && vm.opened == key) { vm.restoreFocusPending = false }

    /** Opens [screen] from the result [key], and remembers it for when the user comes back. */
    fun open(key: String, screen: Screen) {
        vm.opened = key
        nav.push(screen)
    }

    /** Opens [result]'s options. Back from a screen that one opens, its card has the focus, as the one used last. */
    fun pick(result: Picked) {
        vm.opened = null
        picked = result
    }
    TabScaffold(null) {
        LazyColumn(
            // Room above the search box for its glow, which the list would cut off.
            contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = GLOW_GAP, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                TvTextField(
                    value = query,
                    onValueChange = { vm.query.value = it },
                    placeholder = stringResource(R.string.search_placeholder),
                    modifier = Modifier.fillMaxWidth(),
                    leading = { Icon(AppIcons.Search, null, tint = Palette.textDim, modifier = Modifier.size(20.dp)) },
                    editing = editing
                )
            }
            when {
                searched.isEmpty() -> Unit
                found.failed -> item { Muted(stringResource(R.string.search_failed)) }
                results == null -> item { Muted(stringResource(R.string.search_keep_typing)) }
                results.isEmpty -> item { Muted(stringResource(R.string.search_nothing_found, searched)) }
                else -> {
                    // Channels, series, films, then TV programmes. Holding OK (or the remote's Menu button) on a result
                    // opens its options.
                    titledRow(
                        R.string.common_channels,
                        results.channels,
                        { it.streamId },
                        SECTION_GAP,
                        after = more(SearchKind.CHANNELS)
                    ) {
                        val key = resultKey("c", it.streamId)
                        ChannelCard(
                            it,
                            vm.nowNext,
                            now,
                            { pick(Picked.Channel(it.streamId)) },
                            returnFocus(key),
                            favourite = it.streamId in favouriteChannels,
                            category = results.channelCategories[it.categoryId].orEmpty()
                        ) {
                            open(key, Screen.Player(pid, it.streamId, ChannelFilter.All))
                        }
                    }
                    // The same title is often in several categories (languages, qualities): each says which it is in.
                    @Composable
                    fun VodResult(type: String, hit: VodHit, favourites: Set<Long>) {
                        val key = resultKey(type, hit.id)
                        PosterCard(
                            hit.card,
                            returnFocus(key),
                            favourite = hit.id in favourites,
                            detail = hit.category?.let { categoryLabel(it, hit.categoryLang) },
                            onLongClick = { pick(Picked.Vod(type, hit.card)) }
                        ) {
                            open(key, vodDetails(pid, type, hit.id))
                        }
                    }
                    titledRow(
                        R.string.common_tab_series,
                        results.series,
                        { it.id },
                        SECTION_GAP,
                        after = more(SearchKind.SERIES)
                    ) {
                        VodResult(CAT_SERIES, it, favouriteSeries)
                    }
                    titledRow(
                        R.string.common_tab_movies,
                        results.movies,
                        { it.id },
                        SECTION_GAP,
                        after = more(SearchKind.MOVIES)
                    ) {
                        VodResult(CAT_MOVIE, it, favouriteMovies)
                    }
                    // TV programmes last: often a long list, it would push films and series out of sight.
                    if (results.programmes.isNotEmpty()) {
                        item { SectionTitle(stringResource(R.string.search_on_tv), Modifier.padding(top = SECTION_GAP)) }
                        items(results.programmes, key = ::programmeKey) { p ->
                            val key = programmeKey(p)
                            ProgrammeRow(p, now, returnFocus(key), { pick(Picked.Channel(p.streamId, p)) }) {
                                open(key, Screen.Player(pid, p.streamId, ChannelFilter.All))
                            }
                        }
                        more(SearchKind.PROGRAMMES)?.let { item(key = "more-programmes") { it() } }
                    }
                }
            }
        }
    }
    picked?.let { ResultOptions(it, pid, vm) { picked = null } }
}

/**
 * What can be done with a result: the options that it has everywhere (the owner, 2026-12-30). For a channel, those of
 * Live TV and Home, for a programme, the TV guide's, and for a film or series, those of Home and its grid.
 */
@Composable
internal fun ResultOptions(item: Picked, pid: Long, vm: SearchViewModel, onDismiss: () -> Unit) {
    when (item) {
        is Picked.Channel -> {
            val favourites by vm.favourites.channels.collectAsState()
            // Null until read; its channel is null if a playlist update took it away meanwhile.
            val read by produceState<Pair<ChannelEntity?, ChannelProgramme?>?>(null, item) { value = vm.read(pid, item) }
            val nav = LocalNavigator.current
            val (channel, programme) = read ?: return
            if (channel == null) LaunchedEffect(item) { onDismiss() }
            // Once both are read: a label saying "Add" for a favourite would undo it.
            val ch = channel ?: return
            val f = favourites ?: return
            ChannelOptionsPanel(
                ch,
                favourite = ch.streamId in f,
                onDismiss = onDismiss,
                play = { nav.push(Screen.Player(pid, ch.streamId, ChannelFilter.All)) },
                setFavourite = { vm.setChannelFavourite(pid, ch.streamId, it) },
                hide = {
                    vm.hide(ch)
                    onDismiss()
                },
                restartFilter = { ChannelFilter.All },
                programme = programme,
                afterWatch = listOfNotNull(findAction(pid, programme, onDismiss)),
            )
        }
        is Picked.Vod -> {
            val favourites by vm.favourites.of(item.type).collectAsState()
            VodOptions(
                pid,
                PickedTitle(item.type, item.card.id, item.card.title),
                favourites?.let { item.card.id in it },
                setFavourite = { vm.setVodFavourite(pid, item.type, item.card.id, it) },
                onDismiss
            )
        }
    }
}

@Composable
private fun ProgrammeRow(p: ProgrammeHit, now: Long, modifier: Modifier, onLongClick: () -> Unit, onClick: () -> Unit) {
    TvCard(
        onClick = onClick,
        onLongClick = onLongClick,
        color = Palette.surfaceLow,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(p.logoUrl, p.channelName, 56.dp, 34.dp)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                OneLine(programmeTitle(p.title), MaterialTheme.typography.titleSmall)
                OneLine(
                    listOfNotNull(p.channelName, p.subtitle).joinToString(" · "),
                    MaterialTheme.typography.bodyMedium,
                    color = Palette.textMuted
                )
            }
            if (isLive(p.startMs, p.stopMs, now)) OnNowLabel() else Muted(formatDayTime(p.startMs, now))
        }
    }
}

private val SECTION_GAP = 18.dp

/** Names a result for [SearchViewModel.opened]: its kind (a channel, a series or a film) and its id. */
private fun resultKey(kind: String, id: Long) = "$kind$id"

/** The key of the result of [kind] at [index] (see [resultKey], [programmeKey]), or null if there is none. */
private fun SearchResults.keyAt(kind: SearchKind, index: Int): String? = when (kind) {
    SearchKind.CHANNELS -> channels.getOrNull(index)?.let { resultKey("c", it.streamId) }
    SearchKind.SERIES -> series.getOrNull(index)?.let { resultKey(CAT_SERIES, it.id) }
    SearchKind.MOVIES -> movies.getOrNull(index)?.let { resultKey(CAT_MOVIE, it.id) }
    SearchKind.PROGRAMMES -> programmes.getOrNull(index)?.let(::programmeKey)
}

/** Shows the next results of a kind (the owner, 2026-12-23), after the last one shown. */
@Composable
internal fun MoreResults(modifier: Modifier = Modifier, onClick: () -> Unit) =
    PillButton(stringResource(R.string.search_more), onClick, modifier.padding(top = 20.dp))

/** A programme's key, in the list and for [SearchViewModel.opened]. */
private fun programmeKey(p: ProgrammeHit) = "p${p.streamId}:${p.startMs}"
