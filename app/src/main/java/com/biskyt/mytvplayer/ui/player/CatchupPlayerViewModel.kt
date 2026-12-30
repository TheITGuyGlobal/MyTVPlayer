package com.biskyt.mytvplayer.ui.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.core.m3u.M3uCatchup
import com.biskyt.mytvplayer.core.player.OverlayState
import com.biskyt.mytvplayer.core.xtream.CatchupListing
import com.biskyt.mytvplayer.core.xtream.CatchupProgramme
import com.biskyt.mytvplayer.data.CatchupRepository
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.ChannelProgramme
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.proxy
import com.biskyt.mytvplayer.ui.Screen
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A catch-up channel as it was from a moment in the past: like watching the channel live, only earlier. The stream
 * runs on from one programme into the next up to the present (then it switches to live). A skip to a moment that the
 * stream's file has plays the file from that place (the owner, 2026-12-24: a provider's archive is one file with a
 * known length; see [playFrom]). Any other skip reopens the stream at the new moment.
 */
class CatchupPlayerViewModel(
    c: AppContainer,
    appContext: Context,
    private val screen: Screen.CatchupPlayer,
    private val clock: () -> Long = System::currentTimeMillis
) : ChannelPlayerViewModel(c, appContext, screen.playlistId, screen.filter, screen.kinds) {
    /** The programme being watched (moves on as playback crosses into the next one). */
    var programme by mutableStateOf<CatchupProgramme?>(null)
        private set

    /** The moment on screen, updated while the controls are up. */
    var at by mutableLongStateOf(screen.startMs ?: clock())
        private set

    /** The programme after [programme], as live TV shows what is next. */
    val upNext: CatchupProgramme?
        get() = programme?.let { p -> listing?.programmes?.firstOrNull { it.startMs >= p.stopMs } }

    /** The programme being watched, for the controls and About, as live TV's now. */
    override val about: ChannelProgramme?
        get() = programme?.let { ChannelProgramme(screen.streamId, it.startMs, it.stopMs, it.title, null, it.description) }

    /** Another channel plays live in this one's place. */
    override fun watch(streamId: Long) = goTo(liveScreen(streamId))

    /** A past programme in the channel guide: this channel's catch-up goes there; another's opens in this one's place. */
    override fun watchFromGuide(startMs: Long) {
        if (guide.shownId != screen.streamId) return super.watchFromGuide(startMs)
        closeGuide()
        cancelScrub()
        playFrom(startMs)
    }

    override val failureMessage = R.string.player_failure_catchup

    // A provider can list catch-up for a channel that it has no recordings of (the owner's trial, 2026-12-27).
    // Not once the stream played, nor for the one that carries on after its end: the next minute can come later.
    override val goneMessage get() = R.string.player_failure_no_recording.takeUnless { hasPlayed || carriesOn }

    /** The stream carries on from the one before, which ran out (see [onEnded]). */
    private var carriesOn = false

    override fun refusalPasses() = playlist?.isM3u == false

    private var playlist: PlaylistEntity? = null
    private var listing by mutableStateOf<CatchupListing?>(null)

    /** The moment the current stream starts at; the player's position counts from there. */
    private var openedAt = 0L
    private var tickJob: Job? = null

    // Declared before init: its start can run at once (viewModelScope's Main.immediate), and it uses these.
    /** How far into the stream that opened to skip once it can play: to the second asked for, inside its minute. */
    private var skip = 0L

    /** Where the stream skipped to (0: it did not skip). */
    private var skippedTo = 0L

    /** Set when a stream failed straight after its skip: the provider's streams are then opened with no skip. */
    private var skipFails = false

    /** Whether the skip into the stream was asked for as the stream opened (see [play]). */
    private var skipAsked = false

    /** Set when a stream failed before it was ready, with its skip asked for as it opened: the next ones skip when ready. */
    private var askFails = false

    /** How long the stream was when it opened, by the clock: from its start to then. */
    private var expectedLength = 0L

    /**
     * The file of the stream that opened last, when its server gives parts of it: its address, the moment that it
     * starts at, and how long it was when it opened (also by the clock, [expectedMs]). [estimated]: the player found no
     * length, so [lengthMs] is the clock's.
     */
    private class StreamFile(val url: String, val startMs: Long, val lengthMs: Long, val expectedMs: Long, val estimated: Boolean)

    private var file: StreamFile? = null

    /** The stream that plays is [file] from a place inside it (see [playFrom]), not from its start. */
    private var partOfFile = false

    /**
     * Set when a part of a file with an estimated length started far from the moment asked for (see [partReady]): the
     * provider's files are not as long as the time that they cover, so no such file is noted on this screen again.
     */
    private var estimateFails = false

    /** What was added to the provider's clock before the correction that plays now, until that is checked (see [atRightTime]). */
    private var shiftBefore: Long? = null

    /** Set when a part of a file failed straight away: skips then open a new stream, as before. */
    private var partFails = false

    /**
     * Skips into a stream that opened at the start of its minute, if the skip was not asked for as it opened (see
     * [streamReady]). Only once a stream can play is it known whether the player can skip in it: this is noted for the
     * playlist's later streams. For a part of a file (see [playFrom]), it puts the time shown right, and opens a new
     * stream if the player starts the part again.
     */
    private val skipOnReady = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            val player = engine?.player
            if (player == null || state != Player.STATE_READY) return
            if (partOfFile) partReady() else streamReady(player)
        }

        /**
         * The player started a part again from its start, which is the place of the skip. It does so with a stream of
         * no length when its load failed and did not go on (see DirectRanges.resume), and it can for a failure of its
         * own. A new stream opens at the moment that the picture had got to.
         */
        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (partOfFile && reason == Player.DISCONTINUITY_REASON_INTERNAL && new.positionMs < old.positionMs) {
                open(openedAt + old.positionMs, again = true)
            }
        }
    }

    /**
     * A part of the file can play: where it really starts comes from the file's own clock. The place was worked out,
     * and can be a little off: the time shown is then right.
     */
    private fun partReady() {
        val f = file ?: return
        val starts = f.startMs + (engine?.partOffsetMs() ?: return)
        // A file whose length was only the clock's, and the part is far from the moment asked for ([openedAt], until
        // now): the file is not as long as the time that it covers (parts missing). The later skips open new streams.
        if (f.estimated && kotlin.math.abs(starts - openedAt) > ESTIMATE_SLACK_MS) {
            estimateFails = true
            file = null
        }
        openedAt = starts
    }

    /**
     * A stream from its start can play: its file is noted for skips in it, and it skips into its minute. The file's
     * length is the player's, or the time from the stream's start to when it opened when the player found none: with
     * the owner's provider, a file that still grows did not always give one (2026-12-24), and the stream then played
     * from the start of its minute. Such a file is noted only when its server gave a part of it when asked (the
     * player's read of its end): from a server that sends the whole file each time, a part costs all the bytes before
     * it. The skip into the minute is a part of the file (one request, see [playFrom]) when it was not asked for as
     * the stream opened. Else the player's own skip, if it can skip.
     */
    private fun streamReady(player: Player) {
        val seekable = player.isCurrentMediaItemSeekable
        playlist?.let { c.catchup.noteSkipsInStream(it.id, seekable) }
        if (!atRightTime()) return
        // An M3U archive can be a playlist of parts with some missing: its time is then not the clock's.
        val url = engine?.currentUrl
        val parts = seekable || !estimateFails && engine?.rangesServed == true
        if (file == null && parts && url != null && playlist?.isM3u == false && engine?.fileBytes != null) {
            file = StreamFile(url, openedAt, if (seekable) player.duration else expectedLength, expectedLength, estimated = !seekable)
        }
        val inside = skip
        if (inside < MIN_SKIP_MS) return
        skip = 0
        when {
            skipAsked && seekable -> skippedTo = inside
            playPart(openedAt + inside, hop = true) -> Unit
            seekable -> {
                player.seekTo(inside)
                skippedTo = inside
            }
            // Else it cannot be skipped in at all: it plays from the start of its minute.
        }
    }

    /**
     * Whether the stream shows the time asked for, by its own clock and live TV's (see CatchupClock; the owner,
     * 2026-12-30: catch-up from 11:00 played 10:00). If not, it opens again with the provider's clock corrected. That
     * stream is checked too: when it is right, the correction is kept, and when it is not, the correction is
     * taken back and not tried again. Nothing is changed when the clocks do not tell, or the user chose the correction.
     */
    private fun atRightTime(): Boolean {
        val ch = channel
        val now = listing
        val checks = playlist?.let { !it.isM3u && it.catchupShiftMin == null } == true
        val more = if (checks && ch != null) engine?.startClock?.let { c.catchup.shiftFor(ch, it.clockMs, openedAt) } else null
        val before = shiftBefore
        // The clocks do not tell, and no correction waits for its check.
        if (ch == null || now == null || more == null && before == null) return true
        if (more == 0L) {
            shiftBefore = null
            // Kept even if the player is closed straight away.
            if (before != null) c.appScope.launch { c.catchup.rememberShift(ch, now.shiftMs) }
            return true
        }
        if (before == null) {
            shiftBefore = now.shiftMs
            listing = now.copy(shiftMs = now.shiftMs + (more ?: 0))
        } else {
            undoShift(ch, before)
        }
        openCorrected()
        return false
    }

    /** Takes back a correction that was not right, and does not try one again. */
    private fun undoShift(ch: ChannelEntity, before: Long) {
        shiftBefore = null
        c.catchup.noteMisled(ch)
        listing = listing?.copy(shiftMs = before)
    }

    /** The same moment again, with the provider's clock as corrected now. A pause that the viewer asked for stays. */
    private fun openCorrected() {
        val paused = engine?.player?.playWhenReady == false
        open(position(), carryOn = carriesOn)
        if (paused) engine?.player?.pause()
    }

    /** The corrected address has no recording, and the one before it had: that one plays. */
    override fun openedAnotherWay(): Boolean {
        val before = shiftBefore
        val ch = channel
        if (before == null || ch == null) return false
        undoShift(ch, before)
        openCorrected()
        return true
    }

    init {
        // From the live channel by ◀: why the picture pauses, for as long as catch-up loads. Focus stays on the play
        // bar, where ◀ ▶ go on skipping (the owner, 2026-11-23).
        if (screen.switched) {
            showWhileLoading(appString(R.string.player_catchup_switching))
            focusOnBar()
        }
        viewModelScope.launch {
            startEngine().player.addListener(skipOnReady)
            val p = c.playlists.get(screen.playlistId) ?: return@launch stop()
            val ch = c.channels.get(screen.playlistId, screen.streamId) ?: return@launch stop()
            playlist = p
            channel = ch
            guide.show(ch)
            try {
                val l = c.catchup.listing(p, ch)
                listing = l
                val start = screen.startMs ?: c.catchup.onNow(l)?.startMs
                if (start == null) fail(appString(R.string.player_catchup_nothing_to_start_over)) else open(start)
                startTicking()
            } catch (e: java.io.IOException) {
                fail(e.message)
            }
            guide.load()
        }
    }

    /**
     * Where playback is now. For a stream that waits to skip into its minute when it is ready, the moment that it will
     * skip to: a stream that fails before it is ready is then opened again at the moment asked for, not at the start of
     * its minute (seen with the owner's provider, 2026-12-24: a 30 s skip went back to the place of the skip before).
     */
    internal fun position(): Long = openedAt + maxOf(engine?.player?.currentPosition ?: 0, skip)

    /** Opens the stream at [startMs] (a new stream: its failures so far are forgotten, unless [again]). */
    private fun open(startMs: Long, again: Boolean = false, carryOn: Boolean = false) {
        if (!again) carriesOn = carryOn
        val p = playlist ?: return
        val ch = channel ?: return
        val l = listing ?: return
        if (startMs >= clock() - LIVE_MARGIN_MS) watchLive() else play(p, ch, l, startMs, again)
    }

    private fun play(p: PlaylistEntity, ch: ChannelEntity, l: CatchupListing, startMs: Long, again: Boolean) {
        // The stream starts at the start of its minute: counted from there, the time shown is right. It skips to the
        // second asked for as it opens, so a reconnect replays nothing.
        openedAt = c.catchup.streamStart(p, l, startMs)
        skip = if (skipFails) 0 else startMs - openedAt
        skippedTo = 0
        at = startMs
        programme = programmeAt(startMs)
        if (!again) resetForNewStream()
        // An M3U channel whose catch-up address can't be made: say so, as for any stream that won't play.
        val url = try {
            c.catchup.url(p, ch, l, startMs)
        } catch (e: java.io.IOException) {
            return fail(e.message)
        }
        // Xtream archives are MPEG-TS; M3U ones may be either (told by the address when it can), and may need the
        // channel's headers.
        val hls = if (p.isM3u) M3uCatchup.isHls(url, ch.streamUrl.orEmpty(), ch.catchupType.orEmpty()) else false
        file = null
        partOfFile = false
        // (A provider's archive is MPEG-TS: where its moments are is noted as it is read, for skips in it.)
        c.catchup.noteAsked(p.id)
        engine?.play(url, hls = hls, userAgent = ch.userAgent, referrer = ch.referrer, proxy = p.proxy, fileTimes = !p.isM3u)
        expectedLength = clock() - openedAt
        // When the playlist's streams can be skipped in, the skip is asked for before the stream is read: it then loads
        // once, from there. Asked for when it is ready (see skipOnReady), the stream first loads and shows the start of
        // its minute. Not for a stream that cannot be skipped in: the player would open that one two times.
        skipAsked = skip >= MIN_SKIP_MS && !askFails && c.catchup.skipsInStream(p.id)
        if (skipAsked) engine?.player?.seekTo(skip)
        if (!again) showControls(forSkip = screen.switched)
    }

    /** How long the stream played, from where it skipped to. */
    private fun playedMs() = (engine?.player?.currentPosition ?: 0) - skippedTo

    /** The programme on at [t]. */
    fun programmeAt(t: Long) = listing?.programmes?.lastOrNull { it.startMs <= t }

    /** Keeps the title and timeline on the programme being watched. */
    private fun startTicking() {
        tickJob?.cancel()
        tickJob = viewModelScope.launch {
            while (isActive) {
                val t = position()
                val current = programme
                if (current == null || t >= current.stopMs || t < current.startMs) programme = programmeAt(t)
                if (overlay == OverlayState.CONTROLS) at = t
                delay(TICK_MS)
            }
        }
    }

    override fun onControlsShown() {
        if (openedAt != 0L) at = position()
    }

    /** Skipping moves between the channel's oldest catch-up (or where it is, if older) and now (where it goes live). */
    override fun scrubBounds(): Pair<LongRange, Long>? {
        val ch = channel ?: return null
        if (listing == null || openedAt == 0L) return null // nothing playing yet
        val now = clock()
        val position = position()
        return minOf(now - ch.archiveDays * CatchupRepository.DAY_MS, position)..now to position
    }

    /**
     * Plays the stream's file from the place of [ms] when the file has that moment, with one request; else reopens the
     * stream there. The player's own skip in such a file (MPEG-TS, with no index) searches for the moment with 2 or 3
     * requests, each a new connection (the owner, 2026-12-24: a skip in catch-up was still slow, and one in a film is
     * fast). The place is worked out from the file's own clock where it was read, else in proportion to the file
     * (PlaybackEngine.byteAt). Where the picture really is then comes from the file's clock too (see partReady).
     */
    override fun playFrom(ms: Long) {
        forgiveIfPlayed()
        if (!playPart(ms)) open(ms)
    }

    /**
     * Plays the stream's file from the place of [ms], if the file has that moment: else false. [hop]: the stream's own
     * skip into its minute as it gets ready, not the user's skip.
     */
    private fun playPart(ms: Long, hop: Boolean = false): Boolean {
        val f = file
        val p = playlist
        val ch = channel
        val offset = inFile(ms)
        // A little before the moment: the picture starts at the next whole picture after the place.
        val byte = if (f != null && offset != null) engine?.byteAt((offset - LEAD_MS).coerceAtLeast(0), f.lengthMs) else null
        // (Byte 0 is the whole file: a new stream, as the engine takes it.)
        if (f == null || p == null || ch == null || byte == null || byte == 0L) return false
        if (!hop) resetForNewStream()
        partOfFile = true
        // Until the part's first bytes say where it really starts.
        openedAt = ms
        skip = 0
        skippedTo = 0
        skipAsked = false
        at = ms
        programme = programmeAt(ms)
        // (The stream's own skip keeps a pause that the viewer asked for while it loaded.)
        val paused = hop && engine?.player?.playWhenReady == false
        engine?.play(f.url, hls = false, userAgent = ch.userAgent, referrer = ch.referrer, proxy = p.proxy, fromByte = byte)
        if (paused) engine?.player?.pause()
        if (!hop) showControls(forSkip = screen.switched)
        return true
    }

    /**
     * A stream that played for a while shows that what failed before has passed: the skips that were turned off are
     * tried again. Without this, one failure straight after a skip (a request that the provider refused) turned the
     * skip inside the minute off for as long as the screen stayed open, and every later stream started at the start
     * of its minute.
     */
    private fun forgiveIfPlayed() {
        // (A stream that still waits to skip did not play: its position is the skip that was asked for as it opened.)
        if (skip >= MIN_SKIP_MS || playedMs() < MIN_PLAYED_MS) return
        partFails = false
        askFails = false
        skipFails = false
    }

    /**
     * How far into the stream's file the moment [ms] is, or null when a new stream must open for it: the file does not
     * have the moment or cannot be skipped in, the stream does not play (it failed, or waits to try again), or the
     * moment is live.
     */
    private fun inFile(ms: Long): Long? {
        val player = engine?.player ?: return null
        val f = file ?: return null
        val loaded = player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING
        if (!loaded || partFails || ms >= clock() - LIVE_MARGIN_MS) return null
        return offsetInStream(ms - f.startMs, f.lengthMs, f.expectedMs)
    }

    fun fromStart() {
        // (A skip that waits for the play bar to rest would move away from the start again.)
        cancelScrub()
        programme?.let { playFrom(it.startMs) }
    }

    fun watchLive() = watch(screen.streamId)

    /**
     * The stream ran out: carry on from where it stopped (some providers cap how long one runs), or go live. A stream
     * that ends almost at once won't do better if asked again.
     */
    override fun onEnded() {
        if (playedMs() < MIN_PLAYED_MS) fail() else open(position(), carryOn = true)
    }

    // Coming back to the app, or trying again after an error, carries on from where playback was (the same address
    // would start again from where it first opened).
    private var resumeAt: Long? = null

    /** Not before the channel's catch-up is read: until then, this player can open no moment. */
    override val canResume get() = listing != null

    /** This player goes to the moment itself. */
    override fun resumeFrom(ms: Long) {
        cancelScrub()
        playFrom(ms)
    }

    /** Where the picture is, once the stream played or skipped (before that, its position is only its start). */
    override fun leftAt(): Long? = position().takeIf { openedAt != 0L && (engine?.player?.currentPosition ?: 0) > 0 }

    override fun onAppHidden() {
        // Not before a stream has opened (its position would count from 1970): coming back then plays what opens.
        resumeAt = position().takeIf { openedAt != 0L }
        super.onAppHidden()
    }

    override fun resume() {
        val t = resumeAt ?: return super.resume()
        resumeAt = null
        if (!exit) open(t)
    }

    override fun retry() = open(position())

    /** The stream failed: its address again, at the moment it got to (the same address would start where it first opened). */
    override fun reconnect() {
        forgiveIfPlayed()
        // A part of the file that failed straight away: the provider's streams are then opened as before.
        if (partOfFile && (engine?.player?.currentPosition ?: 0) < MIN_SKIP_MS) partFails = true
        // Failed before it was ready, with its skip asked for as it opened: the skip can be the cause, or anything
        // else. The next stream skips when it is ready, and a failure straight after that skip is the skip's.
        if (skipAsked && skip >= MIN_SKIP_MS) askFails = true
        if (skippedTo > 0 && playedMs() < MIN_SKIP_MS) skipFails = true
        open(position(), again = true)
    }

    override fun stop() {
        tickJob?.cancel()
        super.stop()
    }

    internal companion object {
        private const val TICK_MS = 1_000L

        private const val MIN_PLAYED_MS = 10_000L

        /** A skip into a stream shorter than this is not worth a seek. */
        private const val MIN_SKIP_MS = 1_000L

        /** Closer than this to now is live. */
        const val LIVE_MARGIN_MS = 2 * 60_000L

        /** How long before the moment asked for a part of the file starts (see [playFrom]). */
        private const val LEAD_MS = 1_000L

        /** A skip to closer than this to a stream's end reopens the stream, which then has more after that moment. */
        const val STREAM_END_MARGIN_MS = 60_000L

        /** How far from the moment asked for a part of a file with an estimated length can start (see [partReady]). */
        private const val ESTIMATE_SLACK_MS = 10_000L

        /** A stream whose length differs by more than this from the time that it covers has parts missing. */
        const val LENGTH_SLACK_MS = 2 * 60_000L

        /**
         * [offsetMs] from a stream's start, when the stream has that moment: else null. A stream
         * is as long as it was when it opened ([lengthMs], below 0 when not known), though its archive grows. Its
         * length must be the time that it covers ([expectedMs], from its start to when it opened): in a stream with
         * parts missing, a moment is not where the clock says.
         */
        fun offsetInStream(offsetMs: Long, lengthMs: Long, expectedMs: Long): Long? = offsetMs.takeIf {
            lengthMs > 0 &&
                kotlin.math.abs(lengthMs - expectedMs) <= LENGTH_SLACK_MS &&
                it >= 0 &&
                it <= lengthMs - STREAM_END_MARGIN_MS
        }
    }
}
