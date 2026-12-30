package com.biskyt.mytvplayer.data

import android.util.LruCache
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.core.m3u.M3uCatchup
import com.biskyt.mytvplayer.core.player.CatchupClock
import com.biskyt.mytvplayer.core.player.TsTimes
import com.biskyt.mytvplayer.core.xtream.CatchupFill
import com.biskyt.mytvplayer.core.xtream.CatchupListing
import com.biskyt.mytvplayer.core.xtream.CatchupProgramme
import com.biskyt.mytvplayer.core.xtream.timeshiftStartMs
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import java.io.IOException
import java.text.DateFormat
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

/**
 * Catch-up (replaying what a channel showed in the last few days), for channels with [ChannelEntity.archiveDays].
 * Xtream: the listing comes from the provider only when catch-up is used (the catch-up page, "Start over", the TV
 * guide scrolled into the past) and is kept briefly for the few channels used most recently. M3U: there's no listing
 * to ask for, and the archive's address is made from the playlist's (see M3uCatchup). Either way, the times the
 * provider does not list are filled with the TV guide's programmes ([guide]), and the rest with slots of an hour at
 * most ("Replay from 14:00"): the archive plays them, as other apps show (see CatchupFill; the owner, 2026-11-22).
 */
class CatchupRepository(
    private val playlists: PlaylistRepository,
    /** The TV guide's programmes on the channel between two times (none: only the provider's and slots). */
    private val guide: suspend (PlaylistEntity, ChannelEntity, Long, Long) -> List<CatchupProgramme> = { _, _, _, _ -> emptyList() },
    private val settings: SettingsRepository? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Each channel's stream clock when it last played live, while the app runs. */
    private val live = ConcurrentHashMap<Pair<Long, Long>, TsTimes.Start>()

    /** What was found to be right to add to the provider's clock for each channel, while the app runs. */
    private val found = ConcurrentHashMap<Pair<Long, Long>, Long>()

    /** Channels whose streams' clocks gave a correction that was not right, while the app runs. */
    private val misled: MutableSet<Pair<Long, Long>> = ConcurrentHashMap.newKeySet()

    /** The login that each playlist's channels above belong to: with another one, they say nothing. */
    private val logins = ConcurrentHashMap<Long, String>()

    private fun key(ch: ChannelEntity) = ch.playlistId to ch.streamId

    /** [ch] played live: [start] is its stream's clock. */
    fun noteLive(ch: ChannelEntity, start: TsTimes.Start) {
        live[key(ch)] = start
    }

    /**
     * What to add to the provider's clock, on top of what is added now, for [ch]'s catch-up stream that is meant to
     * start at [startMs] and starts with the stream clock [clockMs] (see [CatchupClock]). Null when not known: [ch] did
     * not play live since the app started, or its recordings do not keep live TV's clock.
     */
    fun shiftFor(ch: ChannelEntity, clockMs: Long, startMs: Long): Long? =
        live[key(ch)]?.takeIf { key(ch) !in misled }?.let { CatchupClock.shiftMs(it.clockMs, it.at, clockMs, startMs) }

    /**
     * A correction was right for [ch]: its later streams use [shiftMs] from their start. The playlist's other channels
     * do too once a second channel agrees. One channel is not enough: its encoder can start again between a recording and
     * live TV, and the difference of the clocks can then look like a time zone.
     */
    suspend fun rememberShift(ch: ChannelEntity, shiftMs: Long) {
        found[key(ch)] = shiftMs
        val agrees = found.any { (k, shift) -> k.first == ch.playlistId && k.second != ch.streamId && shift == shiftMs }
        if (agrees) settings?.rememberCatchupShift(ch.playlistId, shiftMs)
    }

    /** A correction was wrong for [ch]: its streams' clocks are not used again until the app starts again. */
    fun noteMisled(ch: ChannelEntity) {
        misled += key(ch)
    }

    /** What is added to the provider's clock: the user's choice, else what the app found. */
    private suspend fun shift(p: PlaylistEntity, ch: ChannelEntity): Long {
        val login = "${p.server} ${p.username}"
        if (logins.put(p.id, login).let { it != null && it != login }) {
            listOf(live.keys, found.keys, misled).forEach { keys -> keys.removeAll { it.first == p.id } }
        }
        return p.catchupShiftMin?.let { it * MINUTE_MS } ?: found[key(ch)] ?: settings?.catchupShift(p.id) ?: 0
    }

    private class Cached(val listing: CatchupListing, val at: Long)

    private val cache = LruCache<String, Cached>(CACHE_CHANNELS)

    /** Whether each playlist's last catch-up stream could be skipped in (see [skipsInStream]), while the app runs. */
    private val skips = ConcurrentHashMap<Long, Boolean>()

    /**
     * Whether [playlistId]'s catch-up streams can be skipped in: its last one could. Such a stream is a file with a
     * known length. Not known before the playlist's first catch-up stream played: false.
     */
    fun skipsInStream(playlistId: Long): Boolean = skips[playlistId] == true

    /** A catch-up stream of [playlistId] played: whether it can be skipped in. */
    fun noteSkipsInStream(playlistId: Long, skips: Boolean) {
        this.skips[playlistId] = skips
    }

    /** A provider's clock as its account gave it ([offsetMs] null: it does not say), read at [at]. */
    private class ProviderClock(val offsetMs: Long?, val at: Long)

    private val clocks = ConcurrentHashMap<Long, ProviderClock>()

    /** [p]'s clock from its account, asked for once an hour at most; null when the account does not answer. */
    private suspend fun account(p: PlaylistEntity): ProviderClock? = clocks[p.id]?.takeIf { clock() - it.at in 0 until CLOCK_AGE_MS }
        ?: playlists.account(p)?.let { ProviderClock(it.clockOffsetMs, clock()) }?.also { clocks[p.id] = it }

    /** When each playlist's provider was last asked for a catch-up stream, while the app runs. */
    private val asked = ConcurrentHashMap<Long, Long>()

    /** The app asks [playlistId]'s provider for a catch-up stream now. */
    fun noteAsked(playlistId: Long) {
        asked[playlistId] = clock()
    }

    /** Whether that was so short a time ago that a provider with one stream for each account can still refuse another. */
    fun askedLately(playlistId: Long): Boolean = asked[playlistId]?.let { clock() - it in 0 until HOLD_MS } == true

    /** The channel's whole listing (past and coming programmes). Throws XtreamException when the provider fails. */
    suspend fun listing(p: PlaylistEntity, ch: ChannelEntity): CatchupListing = read(p, ch).copy(shiftMs = shift(p, ch))

    private suspend fun read(p: PlaylistEntity, ch: ChannelEntity): CatchupListing {
        val key = "${p.id}:${ch.streamId}"
        if (p.isM3u) {
            // Kept until the hour changes, as the TV guide asks for it row by row as it scrolls.
            val hour = M3uCatchup.currentHour(clock())
            cache[key]?.takeIf { it.at == hour }?.let { return it.listing }
            return filled(p, ch, emptyList()).also { cache.put(key, Cached(it, hour)) }
        }
        cache[key]?.takeIf { clock() - it.at < MAX_AGE_MS }?.let { return it.listing }
        val provider = withUserXtreamErrors { playlists.client(p).catchupListing(ch.streamId) }
        // Its addresses use the provider's own clock. A channel with no listing does not tell it, so the account does:
        // taken as UTC, a provider an hour ahead played from an hour too early (the owner's provider, 2026-12-27).
        val clockOf = if (provider.hasClock) null else account(p)
        return filled(p, ch, provider.programmes).copy(accountOffsetMs = clockOf?.offsetMs).also {
            // Not kept when the account did not answer: the next look asks again.
            if (provider.hasClock || clockOf != null) cache.put(key, Cached(it, clock()))
        }
    }

    /** [provider]'s programmes, with the times it leaves out filled from the guide and with slots. */
    private suspend fun filled(p: PlaylistEntity, ch: ChannelEntity, provider: List<CatchupProgramme>): CatchupListing {
        val now = clock()
        val from = now - ch.archiveDays * DAY_MS
        val known = guide(p, ch, from, now).filter { it.startMs >= from }
        val time = DateFormat.getTimeInstance(DateFormat.SHORT)
        val slots = CatchupFill.fill(provider, known, from..now, ZoneId.systemDefault()) { start ->
            appString(R.string.live_catchup_replay_from, time.format(Date(start)))
        }
        return CatchupListing(slots)
    }

    /**
     * Programmes that can be replayed: started, and within the channel's catch-up days. Also those the provider lists
     * without its archive: other apps replay them, and the channel's archive covers those days.
     */
    fun playable(listing: CatchupListing, ch: ChannelEntity): List<CatchupProgramme> {
        val now = clock()
        val from = now - ch.archiveDays * DAY_MS
        return listing.programmes.filter { it.startMs < now && it.startMs >= from }
    }

    /** The programme on now, for "Start over". */
    fun onNow(listing: CatchupListing): CatchupProgramme? {
        val now = clock()
        return listing.programmes.firstOrNull { it.startMs <= now && it.stopMs > now }
    }

    /** The channel as it was from [startMs], running on to the present. */
    fun url(p: PlaylistEntity, ch: ChannelEntity, listing: CatchupListing, startMs: Long): String {
        if (p.isM3u) {
            val type = ch.catchupType
            val stream = ch.streamUrl
            // Both times move, so that how long the stream runs stays right.
            val shift = listing.shiftMs
            val url = if (type == null || stream == null) {
                null
            } else {
                M3uCatchup.url(stream, type, ch.catchupSource, startMs + shift, clock() + shift)
            }
            return url ?: throw IOException(appString(R.string.data_catchup_unplayable))
        }
        // A minute over, so the stream doesn't end just short of now.
        val minutes = ((clock() - startMs) / 60_000).toInt().coerceAtLeast(1) + 1
        return playlists.client(p).catchupUrl(ch.streamId, startMs, listing, minutes)
    }

    /**
     * Where the stream of [url] for [startMs] really starts. A provider's timeshift address names only the minute, so
     * its stream starts up to 59 s before [startMs]; an M3U catch-up starts where asked.
     */
    fun streamStart(p: PlaylistEntity, listing: CatchupListing, startMs: Long): Long =
        if (p.isM3u) startMs else timeshiftStartMs(startMs, listing.serverOffsetAt(startMs))

    companion object {
        const val DAY_MS = 24 * 3_600_000L
        private const val MINUTE_MS = 60_000L
        private const val CACHE_CHANNELS = 16
        private const val MAX_AGE_MS = 10 * 60_000L

        private const val CLOCK_AGE_MS = 3_600_000L

        /** The longest that a provider refused other streams after it gave out a catch-up address (136 s), and a little more. */
        private const val HOLD_MS = 150_000L
    }
}
