package com.biskyt.mytvplayer.ui.player

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.core.net.ProxySettings
import com.biskyt.mytvplayer.core.xtream.XtreamClient
import com.biskyt.mytvplayer.data.CatchupRepository
import com.biskyt.mytvplayer.data.StreamFormat
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.ChannelProgramme
import com.biskyt.mytvplayer.data.db.proxy
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.common.cycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Live TV: zapping through the list it was started from, number entry, now/next and the channel guide panel. */
class PlayerViewModel(c: AppContainer, appContext: Context, private val screen: Screen.Player) :
    ChannelPlayerViewModel(c, appContext, screen.playlistId, screen.filter, screen.kinds) {
    /** Channel previewed in the guide panel (may differ from the one playing). */
    val guideChannel: ChannelEntity? get() = guide.channel

    /**
     * Live TV with catch-up is catch-up at the present (the owner, 2026-11-23): ◀ ▶ move along the play bar, as in
     * catch-up, from the channel's oldest catch-up to now, starting where the picture is (behind now after a pause,
     * the owner, 2026-12-04). Live streams cannot skip themselves: once the button rests, a moment in the past switches
     * to catch-up, or goes back to live (see [playFrom]). Without catch-up, as any stream.
     */
    override fun scrubBounds(): Pair<LongRange, Long>? {
        val ch = channel ?: return null
        if (ch.archiveDays <= 0) return super.scrubBounds()
        if (next != null) return null // switching already
        val now = System.currentTimeMillis()
        return now - ch.archiveDays * CatchupRepository.DAY_MS..now to now - behind()
    }

    /**
     * Back: catch-up from there. At least [CatchupPlayerViewModel.LIVE_MARGIN_MS] back, with a little more, or catch-up
     * would go straight back to live (its archive has not got the last minutes yet). Forward from a picture behind
     * live: catch-up from there, or live if that is in those last minutes. Forward from live: stays live.
     */
    override fun playFrom(ms: Long) {
        val ch = channel ?: return
        if (ch.archiveDays <= 0) return super.playFrom(ms)
        val now = System.currentTimeMillis()
        val newest = now - CatchupPlayerViewModel.LIVE_MARGIN_MS - NEWEST_MARGIN_MS
        when {
            ms > now - behind() && ms > newest -> goLive()
            ms < now -> goTo(catchupScreen(ch.streamId, minOf(ms, newest), switched = true))
        }
    }

    /** ▶ on a stream that cannot skip, with the picture behind live (after a pause): back to live. Not while it switches. */
    override fun skipUnavailable(ms: Long) = if (ms > 0 && next == null && behind() > 0) goLive() else super.skipUnavailable(ms)

    /** How far the picture is behind live, or 0 when it is less than [LIVE_MS] behind. */
    private fun behind() = (engine?.behindLiveMs() ?: 0).takeIf { it >= LIVE_MS } ?: 0

    override val failureMessage = R.string.player_failure_live

    /** What's on now, with its description once read (for the controls and About); read again as the programme changes. */
    var nowDetails by mutableStateOf<ChannelProgramme?>(null)
        private set
    override val about: ChannelProgramme? get() = nowDetails

    init {
        viewModelScope.launch {
            // Read again after a guide update too (a description may be new).
            combine(snapshotFlow { channel?.let { nowNext.entries[it.streamId]?.now } }, c.epg.changes) { p, _ -> p }.collectLatest { p ->
                // In one step, so About in the More menu doesn't go and come back meanwhile.
                nowDetails = p?.let { details(it) }
                // Nothing on (a gap in the guide): nothing to tell of, so back to More, which opened About.
                if (p == null && sheet == Sheet.ABOUT) sheetBack()
            }
        }
    }

    /** [p] with its description, or as it is if that can't be read (e.g. the guide being replaced just then). */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun details(p: ChannelProgramme) = try {
        c.epg.withDetails(screen.playlistId, p)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("Player", "Programme details", e)
        p
    }

    private var client: XtreamClient? = null

    /** The playlist's proxy, for its streams too. */
    private var proxy: ProxySettings? = null

    /** The format provider channels are played in first: the one that worked for this provider, else the setting. */
    private var format = StreamFormat.TS

    /** The format the channel being tuned is playing in: null for an M3U one, else [format] until the other is tried. */
    private var tuning: StreamFormat? = null

    /** Whether the channel list (for zapping and the guide panel's ◀ ▶) has loaded: it comes after tuning starts. */
    internal val channelListLoaded: Boolean get() = guide.ids.isNotEmpty()

    private var tuneJob: Job? = null

    /** The channel being tuned to; updated immediately so rapid zapping steps through channels one by one. */
    private var targetStreamId: Long = screen.streamId

    init {
        viewModelScope.launch {
            startEngine()
            format = c.settings.streamFormatFor(screen.playlistId) ?: settings.streamFormat
            val playlist = c.playlists.get(screen.playlistId)
            proxy = playlist?.proxy
            client = playlist?.takeUnless { it.isM3u }?.let(c.playlists::client)
            tuneTo(screen.streamId)
            // Only needed for changing channel: not worth delaying the first picture for.
            guide.load()
        }
    }

    /** The channel that plays was watched, not passed over (see [tune]). */
    private var watched = false

    /**
     * Now, less how far the picture is behind live. Not for a channel passed over, nor for a stream that showed no
     * picture (it loaded and the user gave up), nor once the player has stopped.
     */
    override fun leftAt(): Long? {
        val player = engine?.player
        if (!watched || !hasPlayed || player == null || player.playbackState == Player.STATE_IDLE) return null
        return System.currentTimeMillis() - behind()
    }

    /**
     * Catch-up from there. The moment of this player's own picture is not kept as it goes: the moment to resume from
     * stays until catch-up has played, so a catch-up stream that fails does not lose it. A moment in catch-up's newest
     * minutes is live TV, which plays already (the same limit as in [playFrom]).
     */
    override fun resumeFrom(ms: Long) {
        val ch = channel ?: return
        val newest = System.currentTimeMillis() - CatchupPlayerViewModel.LIVE_MARGIN_MS - NEWEST_MARGIN_MS
        when {
            ms < newest -> goTo(catchupScreen(ch.streamId, ms), note = false)
            behind() > 0 -> goLive()
            else -> flash(appString(R.string.player_live))
        }
    }

    /** "Start over": the programme on now from its start, in catch-up. */
    fun startOver() {
        val ch = channel ?: return
        goTo(catchupScreen(ch.streamId, null))
    }

    /** Starts tuning to [streamId], cancelling any tune still in progress so the last request always wins. */
    private fun tuneTo(streamId: Long) {
        // Before the channel that played stops.
        noteLeft()
        watched = false
        targetStreamId = streamId
        tuning = null // the last channel's failures mustn't try it in the other format any more
        tuneJob?.cancel()
        tuneJob = viewModelScope.launch { tune(streamId) }
    }

    private suspend fun tune(streamId: Long) {
        val ch = c.channels.get(screen.playlistId, streamId) ?: return
        val client = client
        channel = ch
        guide.show(ch)
        resetForNewStream()
        if (ch.streamUrl != null) {
            // M3U channel: its own URL; the format is worked out from the stream itself.
            engine?.play(ch.streamUrl, hls = null, userAgent = ch.userAgent, referrer = ch.referrer, proxy = proxy)
        } else {
            playFrom(client ?: return, ch, format)
        }
        nowNext.refresh(ch.streamId)
        showControls()
        // Only remember channels actually watched: zapping past one shouldn't write to storage.
        delay(WATCHED_AFTER_MS)
        c.channels.markWatched(ch.playlistId, ch.streamId)
        // Before the save of the last channel: ResumeUiTest waits for that save to know that the channel is watched.
        watched = true
        c.settings.update { it.copy(lastChannelId = ch.streamId) }
    }

    private fun playFrom(client: XtreamClient, ch: ChannelEntity, f: StreamFormat) {
        tuning = f
        val hls = f == StreamFormat.HLS
        engine?.play(
            client.liveStreamUrl(ch.streamId, if (hls) "m3u8" else "ts"),
            hls,
            proxy = proxy,
            noteClock = !hls && ch.archiveDays > 0
        )
    }

    /** Some providers only offer one of HLS and MPEG-TS (or only one works): a channel that won't start gets the other. */
    override fun tryOtherFormat(): Boolean {
        val ch = channel
        val client = client
        val tried = tuning
        if (ch == null || client == null || tried != format) return false
        playFrom(client, ch, StreamFormat.entries.cycle(tried))
        return true
    }

    /** The other format played: this provider starts with it from now on. */
    override fun onPlayingChanged(playing: Boolean) {
        val playingIn = tuning
        // For the channel's catch-up: whether it plays the time asked for (see CatchupClock).
        if (playing) channel?.let { ch -> engine?.startClock?.let { c.catchup.noteLive(ch, it) } }
        if (!playing || playingIn == null || playingIn == format) return
        format = playingIn
        // Kept even if the player is closed straight away.
        c.appScope.launch { c.settings.rememberStreamFormat(screen.playlistId, playingIn) }
    }

    /** Live TV is refused too for a while after a catch-up stream. At any other time, a refusal is the channel's or the login's. */
    override fun refusalPasses() = client != null && c.catchup.askedLately(screen.playlistId)

    /** A provider channel starts again in its usual format (then the other); anything else as before. */
    override fun retry() {
        val ch = channel
        val client = client
        if (tuning == null || ch == null || client == null) return super.retry()
        resetForNewStream()
        playFrom(client, ch, format)
    }

    /** Zapping counts from the channel being tuned to, so that quick presses each count. */
    override fun zapFrom() = targetStreamId

    override fun watch(streamId: Long) {
        if (streamId != targetStreamId) tuneTo(streamId)
    }

    /** Moves the guide panel's preview to the previous/next channel without changing what is playing. */
    fun previewGuide(step: Int) = guide.step(step)

    private companion object {
        const val WATCHED_AFTER_MS = 3_000L

        /** How much further back than catch-up's live margin skipping back from live starts it. */
        const val NEWEST_MARGIN_MS = 30_000L

        /**
         * Less behind live than this is live: ▶ then has nothing ahead. It is more than one HLS segment, because an
         * HLS live point moves on only when its playlist is read again.
         */
        const val LIVE_MS = 15_000L
    }
}
