package com.biskyt.mytvplayer.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.ChannelKinds
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.ui.common.cycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The list a player zaps through, and the channel guide panel's channel, for live TV and catch-up alike (the owner,
 * 2026-11-23: they are both live TV, catch-up only earlier). ◀ ▶ in the panel move its channel through the list,
 * without changing what plays.
 */
class ChannelGuide(
    private val scope: CoroutineScope,
    private val c: AppContainer,
    private val playlistId: Long,
    private val filter: ChannelFilter,
    /** The kinds of channels in the list (see ChannelKinds), read once the player has its settings. */
    private val kinds: () -> ChannelKinds,
) {
    /** The channel the panel shows. */
    var channel by mutableStateOf<ChannelEntity?>(null)
        private set

    /** The list's channels, in order; empty until [load]. */
    var ids: List<Long> = emptyList()
        private set

    /** The channel that the panel is on. A move changes it once the channel that it goes to is read (see [step]). */
    var shownId: Long? = null
        private set
    private var job: Job? = null

    /** The moves asked for and not made yet, in order. */
    private val steps = ArrayDeque<Int>()

    /** Reads the list (after the first picture: it is not worth holding that up for). */
    suspend fun load() {
        ids = c.channels.ids(playlistId, filter, kinds())
    }

    /** Shows [ch] in the panel. */
    fun show(ch: ChannelEntity?) {
        job?.cancel()
        steps.clear()
        channel = ch
        shownId = ch?.streamId
    }

    /**
     * Moves the panel's channel [step] channels on through the list. A move reads the channel that it goes to, so the
     * moves are made one after the other: quick presses each count, each from where the one before went.
     */
    fun step(step: Int) {
        if (shownId == null || ids.isEmpty()) return
        steps += step
        if (job?.isActive == true) return
        job = scope.launch {
            while (steps.isNotEmpty()) {
                val next = steps.removeFirst()
                // With nothing to go to (a list of only titles), the panel stays where it is.
                shownId?.let { current -> channelFrom(ids.cycle(current, next), next) }?.let { ch ->
                    shownId = ch.streamId
                    channel = ch
                }
            }
        }
    }

    /** The channel that the panel is on once the moves asked for are made: the one to watch. */
    suspend fun settled(): Long? {
        while (job?.isActive == true) job?.join()
        return shownId
    }

    /**
     * The channel at [streamId], or the first channel after it in the direction of [step] when it is a section title
     * (see SectionTitles: a divider, not a channel to watch; the owner, 2026-12-24) or is not there any more (an update
     * removed it since the list was read). It reads only the channel that it goes to, and one more for each one
     * passed: the list of ids has no names, and a query for the titles of a large playlist took as long again as the
     * list (16 ms after 27 ms for 29,000 channels on a PC).
     */
    private suspend fun channelFrom(streamId: Long, step: Int): ChannelEntity? {
        var id = streamId
        repeat(minOf(ids.size, MOST_PASSED)) {
            val ch = c.channels.get(playlistId, id)
            if (ch != null && ch.sectionTitle == null) return ch
            id = ids.cycle(id, if (step < 0) -1 else 1)
        }
        return null
    }

    /** The channel to watch [step] on from [streamId] in the list (zapping), past any section titles; null until it is read. */
    suspend fun nextChannel(streamId: Long, step: Int): Long? = next(streamId, step)?.let { channelFrom(it, step)?.streamId }

    /** The channel [step] on from [streamId] in the list (zapping); null until it is read. */
    fun next(streamId: Long, step: Int): Long? = ids.takeIf { it.isNotEmpty() }?.cycle(streamId, step)

    private companion object {
        /** A move passes over this many titles and removed channels in a row at most: providers put one title before a group. */
        const val MOST_PASSED = 20
    }
}

/** A player with the channel guide panel. */
interface GuidePlayer {
    val guide: ChannelGuide

    /** Closes the panel. */
    fun closeGuide()

    /** OK on a programme on now or later: the panel's channel, live. */
    fun watchGuideChannel()

    /** OK on a past programme of a channel with catch-up: the panel's channel, from [startMs]. */
    fun watchFromGuide(startMs: Long)
}
