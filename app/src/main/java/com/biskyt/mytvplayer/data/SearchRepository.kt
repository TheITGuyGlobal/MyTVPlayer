package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.ProgrammeHit
import com.biskyt.mytvplayer.data.db.VodHit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** The kinds of results, each with its own list. */
enum class SearchKind { CHANNELS, SERIES, MOVIES, PROGRAMMES }

/** How many results of each kind a search shows at most: [SearchLimits.STEP] at first, and as many again for "More results". */
data class SearchLimits(private val limits: Map<SearchKind, Int> = emptyMap()) {
    fun of(kind: SearchKind): Int = limits[kind] ?: STEP

    /** With [STEP] more results of [kind]. */
    fun more(kind: SearchKind) = SearchLimits(limits + (kind to of(kind) + STEP))

    companion object {
        const val STEP = 30
    }
}

data class SearchResults(
    val channels: List<ChannelEntity> = emptyList(),
    val programmes: List<ProgrammeHit> = emptyList(),
    val movies: List<VodHit> = emptyList(),
    val series: List<VodHit> = emptyList(),
    /** The name of each found channel's category, by its id (the owner, 2026-11-26: a result says where it is from). */
    val channelCategories: Map<String, String> = emptyMap(),
    /** The kinds with more results than their list has (see [SearchLimits]). */
    val more: Set<SearchKind> = emptySet()
) {
    val isEmpty: Boolean get() = channels.isEmpty() && programmes.isEmpty() && movies.isEmpty() && series.isEmpty()

    /** How many results of [kind] show. */
    fun count(kind: SearchKind): Int = when (kind) {
        SearchKind.CHANNELS -> channels.size
        SearchKind.SERIES -> series.size
        SearchKind.MOVIES -> movies.size
        SearchKind.PROGRAMMES -> programmes.size
    }

    /** These with [found] as the results of [kind]: as many as [limits] says, and whether there are more. */
    @Suppress("UNCHECKED_CAST") // each kind has its own type of result
    internal fun with(kind: SearchKind, found: List<Any>, limits: SearchLimits): SearchResults {
        val list = found.take(limits.of(kind))
        val more = if (found.size > list.size) more + kind else more - kind
        return when (kind) {
            SearchKind.CHANNELS -> copy(channels = list as List<ChannelEntity>, more = more)
            SearchKind.SERIES -> copy(series = list as List<VodHit>, more = more)
            SearchKind.MOVIES -> copy(movies = list as List<VodHit>, more = more)
            SearchKind.PROGRAMMES -> copy(programmes = list as List<ProgrammeHit>, more = more)
        }
    }
}

/** Typed text for a LIKE match, taken literally ("%" and "_" aren't wildcards); the queries say ESCAPE '\'. */
fun likeArg(query: String): String = query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

/**
 * Typed text for a search: each word must be in the name, in this order, with anything between them (the owner,
 * 2026-12-23: "rob romesh" finds "Rob and Romesh Vs"). Each word is taken literally (see [likeArg]).
 */
fun searchArg(query: String): String = query.trim().split(spaces).joinToString("%", transform = ::likeArg)

private val spaces = Regex("""\s+""")

/** One search across channels, upcoming TV programmes, movies and series of a playlist. */
class SearchRepository(private val db: AppDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    /**
     * Null when [query] is too short to search (a single letter would match nearly everything). Channels of [kinds]
     * only: radio stations too, unless they are hidden. Each kind shows as many as [limits] says, the closest first.
     */
    suspend fun search(
        playlistId: Long,
        query: String,
        kinds: ChannelKinds = ChannelKinds.ALL,
        limits: SearchLimits = SearchLimits()
    ): SearchResults? = coroutineScope {
        val asked = Asked(playlistId, query, kinds, limits)
        if (!asked.byNumber && asked.letters < MIN_LENGTH) return@coroutineScope null
        // The lists are independent; the database reads them side by side.
        val channels = async { channels(asked) }
        // Their categories' names as soon as they are found, beside the slower reads.
        val categories = async { categories(playlistId, channels.await().take(limits.of(SearchKind.CHANNELS))) }
        // Digits alone are a channel number: nothing else is searched.
        val others = !asked.byNumber
        val movies = async { if (others) db.vod().searchMovies(playlistId, asked.q, asked.read(SearchKind.MOVIES)) else emptyList() }
        val series = async { if (others) db.vod().searchSeries(playlistId, asked.q, asked.read(SearchKind.SERIES)) else emptyList() }
        val programmes = async { if (others) programmes(asked) else emptyList() }
        SearchResults(channelCategories = categories.await())
            .with(SearchKind.CHANNELS, channels.await(), limits)
            .with(SearchKind.MOVIES, movies.await(), limits)
            .with(SearchKind.SERIES, series.await(), limits)
            .with(SearchKind.PROGRAMMES, programmes.await(), limits)
    }

    /**
     * [shown] with the results of [kind] read again for [limits], which "More results" raised for it. The other kinds
     * stay as they are: they are not read again.
     */
    suspend fun more(shown: SearchResults, kind: SearchKind, asked: Asked): SearchResults {
        val playlistId = asked.playlistId
        val limits = asked.limits
        return when (kind) {
            SearchKind.CHANNELS -> channels(asked).let { found ->
                shown.with(kind, found, limits).let { it.copy(channelCategories = categories(playlistId, it.channels)) }
            }
            SearchKind.MOVIES -> shown.with(kind, db.vod().searchMovies(playlistId, asked.q, asked.read(kind)), limits)
            SearchKind.SERIES -> shown.with(kind, db.vod().searchSeries(playlistId, asked.q, asked.read(kind)), limits)
            SearchKind.PROGRAMMES -> shown.with(kind, programmes(asked), limits)
        }
    }

    /** One search: the text as typed, and as the queries take it ([q]), and how many rows to read of each kind. */
    class Asked(val playlistId: Long, query: String, val kinds: ChannelKinds, val limits: SearchLimits) {
        internal val q = searchArg(query)

        /**
         * The length of the longest word typed: what the least lengths count. Not the pattern's ([q] has a "%" between
         * the words): two single letters ("a b") would pass as three, and search the whole guide for nearly every
         * title (MyPlexPlayer's review, 2026-12-24).
         */
        internal val letters = query.trim().split(spaces).maxOf { it.length }

        /** Digits alone, too few to search names with: a channel number. */
        internal val byNumber = q.isNotEmpty() && q.all(Char::isDigit) && letters < MIN_LENGTH

        /** One more than shown is read: it says that there are more. */
        internal fun read(kind: SearchKind) = limits.of(kind) + 1
    }

    private suspend fun channels(a: Asked): List<ChannelEntity> {
        val limit = a.read(SearchKind.CHANNELS)
        return if (a.byNumber) {
            db.channels().searchNumber(a.playlistId, a.q, limit, a.kinds.values)
        } else {
            db.channels().search(a.playlistId, a.q, limit, a.kinds.values)
        }
    }

    // The guide is the slowest to scan, so it waits for a more specific query.
    private suspend fun programmes(a: Asked): List<ProgrammeHit> = if (a.letters < PROGRAMME_MIN_LENGTH) {
        emptyList()
    } else {
        db.epg().searchProgrammes(a.playlistId, a.q, clock(), a.read(SearchKind.PROGRAMMES))
    }

    /** The names of [channels]' categories, by id. */
    private suspend fun categories(playlistId: Long, channels: List<ChannelEntity>): Map<String, String> {
        if (channels.isEmpty()) return emptyMap()
        val ids = channels.mapTo(HashSet()) { it.categoryId }
        val found = db.categories().byIds(playlistId, CAT_LIVE, ids).associate { it.categoryId to it.label }
        // One with no category is named as Channel info names it.
        return ids.associateWith { found[it] ?: categoryLabel("", null) }
    }

    private companion object {
        const val MIN_LENGTH = 2
        const val PROGRAMME_MIN_LENGTH = 3
    }
}
