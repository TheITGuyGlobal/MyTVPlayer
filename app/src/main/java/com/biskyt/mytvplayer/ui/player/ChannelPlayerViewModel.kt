package com.biskyt.mytvplayer.ui.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.core.player.OverlayState
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.ChannelKinds
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.common.ItemAction
import com.biskyt.mytvplayer.ui.common.NumberEntry
import com.biskyt.mytvplayer.ui.common.channelActions
import com.biskyt.mytvplayer.ui.common.favouriteFlash
import com.biskyt.mytvplayer.ui.common.formatDayTime
import com.biskyt.mytvplayer.ui.common.guideNowNext
import com.biskyt.mytvplayer.ui.live.catchupHas
import com.biskyt.mytvplayer.ui.live.resumeGone
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * A channel's player, live or catch-up: they are both live TV, catch-up only earlier (the owner, 2026-11-23), so they
 * share all this: the channel guide panel, zapping through the list it was opened from (of [screenKinds], TV, radio
 * or both), channel numbers, now and next, favourites in More, and the screen that takes this one's place.
 */
abstract class ChannelPlayerViewModel(
    c: AppContainer,
    appContext: Context,
    protected val playlistId: Long,
    /** The list being zapped through (kept when going to catch-up and back). */
    val filter: ChannelFilter,
    private val screenKinds: ChannelKinds,
) : PlaybackViewModel(c, appContext),
    GuidePlayer {
    var channel by mutableStateOf<ChannelEntity?>(null)
        protected set

    override val infoChannel: ChannelEntity? get() = channel

    /** The kinds of channels zapped through: the list's, or, from a list of both, those shown (see ChannelKinds). */
    val kinds: ChannelKinds get() = if (screenKinds == ChannelKinds.ALL) shownKinds else screenKinds

    override val isLive = true

    override val guide = ChannelGuide(viewModelScope, c, playlistId, filter) { kinds }

    val nowNext = guideNowNext(viewModelScope, c) { playlistId }

    /**
     * The screen to go to in this one's place: catch-up from a moment (skipping back, a past programme in the guide),
     * or a channel live (catch-up reaching the present, Watch live, zapping, a number, the guide).
     */
    var next by mutableStateOf<Screen?>(null)
        private set

    /** [note]: keep where the picture was, to resume from (see [noteLeft]). */
    protected fun goTo(screen: Screen, note: Boolean = true) {
        if (note) noteLeft()
        engine?.player?.stop()
        next = screen
    }

    /**
     * The moment of the picture that plays, to resume from another time: null when the channel did not play. Asked
     * before the player stops, while its position is still known.
     */
    protected abstract fun leftAt(): Long?

    /**
     * Playback of the channel stops (Back, Stop, another channel or screen, the app left): where the picture was is
     * kept for "Resume from last played" (the owner, 2026-12-24), for a channel with catch-up. Not while it plays: the
     * moment of the last time stays until then, so the user can play the channel and then resume from that moment.
     * [send]: the other TVs get it soon. Not while the next stream opens: saves during playback only mark a change.
     */
    protected fun noteLeft(send: Boolean = false) {
        val ch = channel?.takeIf { it.archiveDays > 0 } ?: return
        val at = leftAt() ?: return
        // Kept even though the player closes now.
        c.appScope.launch { c.channels.leftAt(ch.playlistId, ch.streamId, at, send) }
    }

    override fun stop() {
        noteLeft(send = true)
        super.stop()
    }

    override fun onAppHidden() {
        // Not as the screen goes for another player's ([goTo] kept the moment, and nothing is sent while a stream opens).
        if (next == null) noteLeft(send = true)
        super.onAppHidden()
    }

    /** Where the user stopped watching the channel the last time, as it changes (see ChannelRepository.leftAt). */
    private var resumePoint by mutableStateOf<Long?>(null)

    init {
        viewModelScope.launch {
            snapshotFlow { channel?.takeIf { it.archiveDays > 0 }?.streamId }.collectLatest { id ->
                resumePoint = null
                if (id != null) c.channels.observeResumePoint(playlistId, id).collect { resumePoint = it }
            }
        }
    }

    /**
     * "Resume from last played" in the More menu: catch-up from where the user stopped watching the channel the last
     * time, or why not. The moment is the last time's until this player stops. The menu closes: the picture changes.
     */
    private fun resumeAction(): ItemAction? {
        val ch = channel ?: return null
        val point = resumePoint?.takeIf { canResume } ?: return null
        return ItemAction.Run(appString(R.string.live_option_resume), formatDayTime(point)) {
            sheet = null
            if (catchupHas(ch, point)) resumeFrom(point) else flash(resumeGone(point), GONE_MESSAGE_MS)
        }
    }

    /** Whether [resumeFrom] can go to a moment now. */
    protected open val canResume: Boolean get() = true

    /** Plays the channel's catch-up from the moment [ms], which it still has. */
    protected abstract fun resumeFrom(ms: Long)

    /** [streamId]'s catch-up from [startMs]; [switched]: by skipping back on the live channel. */
    protected fun catchupScreen(streamId: Long, startMs: Long?, switched: Boolean = false) =
        Screen.CatchupPlayer(playlistId, streamId, startMs, filter, switched, screenKinds)

    protected fun liveScreen(streamId: Long) = Screen.Player(playlistId, streamId, filter, screenKinds)

    /** Typed digits switch to that channel number. */
    val numberEntry = NumberEntry(viewModelScope) { n ->
        // (A provider's section title has a number too: it is not a channel to watch.)
        val ch = c.channels.byNumber(playlistId, n, kinds)?.takeIf { it.sectionTitle == null }
        if (ch != null) watch(ch.streamId) else flash(appString(R.string.player_no_channel, n))
    }

    override fun typeDigit(digit: Int) = numberEntry.type(digit)

    /** Plays channel [streamId] live: tuned here (live TV), or in this one's place (catch-up). */
    protected abstract fun watch(streamId: Long)

    /** The channel buttons: the next channel in the list, live. */
    override fun zap(step: Int) {
        // It reads the channel that it goes to (a section title is passed over). One after the other, so that quick
        // presses each count: each starts from where the one before went.
        val before = zapJob
        zapJob = viewModelScope.launch {
            before?.join()
            guide.nextChannel(zapFrom(), step)?.let(::watch)
        }
    }

    private var zapJob: Job? = null

    /** The channel zapping counts from: the one playing, or the one being tuned to. */
    protected open fun zapFrom(): Long = channel?.streamId ?: 0

    override fun openGuide() {
        cancelAutoHide()
        guide.show(channel)
        overlay = OverlayState.GUIDE
    }

    override fun watchGuideChannel() {
        viewModelScope.launch {
            // (Once the panel's move has ended: it passes over a section title.)
            val target = guide.settled() ?: return@launch
            closeGuide()
            watch(target)
        }
    }

    /** A past programme in the guide: the channel shown there, replayed from its start. */
    override fun watchFromGuide(startMs: Long) {
        viewModelScope.launch {
            val target = guide.settled() ?: return@launch
            closeGuide()
            goTo(catchupScreen(target, startMs))
        }
    }

    /** This playlist's favourite channels, for the More menu's "Add to / Remove from favourites". */
    private var favouriteIds by mutableStateOf(emptySet<Long>())

    init {
        viewModelScope.launch { c.channels.observeFavouriteIds(playlistId).collect { favouriteIds = it.toSet() } }
    }

    override fun menuActions(): List<ItemAction> {
        val ch = channel ?: return emptyList()
        // All about the programme that plays, first (the owner, 2026-11-26: not a button on the controls).
        val about = about?.takeIf { it.description != null || it.subtitle != null }?.let {
            ItemAction.Run(appString(R.string.player_about_programme)) { sheet = Sheet.ABOUT }
        }
        // The channel's category, guide and more, as Live TV's options show them (the owner, 2026-11-26).
        val info = ItemAction.Run(appString(R.string.live_option_more_info), appString(R.string.live_option_more_info_help)) {
            sheet = Sheet.CHANNEL_INFO
        }
        return listOfNotNull(about, info, resumeAction()) + channelActions(ch, ch.streamId in favouriteIds) { favourite ->
            viewModelScope.launch {
                c.channels.setFavourite(ch.playlistId, ch.streamId, favourite)
                flash(favouriteFlash(favourite))
            }
        }
    }

    private companion object {
        /** How long "Catch-up from … is no longer available" shows: a sentence to read. */
        const val GONE_MESSAGE_MS = 5_000L
    }
}
