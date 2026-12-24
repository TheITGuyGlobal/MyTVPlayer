package com.biskyt.mytvplayer.ui.live

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.container
import com.biskyt.mytvplayer.data.CatchupRepository
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.common.formatDayTime

/*
 * "Resume from last played" (the owner, 2026-12-24): a channel with catch-up plays again from where the user stopped
 * watching it the last time, on this TV or on another one (see ChannelRepository.leftAt). It is in the channel's
 * options (Home, Live TV, the TV guide, search), on its Catch-up page and in the More menu of both players.
 */

/** Where the user stopped watching [playlistId]'s channel [streamId], as it changes; null while not read, or with none. */
@Composable
fun rememberResumePoint(playlistId: Long, streamId: Long): Long? {
    val channels = LocalContext.current.container.channels
    return remember(playlistId, streamId) { channels.observeResumePoint(playlistId, streamId) }.collectAsState(initial = null).value
}

/** Whether [ch]'s catch-up still goes back as far as the moment [point]. */
fun catchupHas(ch: ChannelEntity, point: Long, now: Long = System.currentTimeMillis()) =
    point >= now - ch.archiveDays * CatchupRepository.DAY_MS

/**
 * The screen that plays [ch]'s catch-up from the moment [point], for a list or a page to open. When the provider's
 * catch-up no longer goes back that far, it is null and a message says so. A moment in catch-up's newest minutes plays
 * live (see CatchupPlayerViewModel).
 */
internal fun resumeScreen(context: Context, ch: ChannelEntity, point: Long, filter: ChannelFilter): Screen.CatchupPlayer? {
    if (catchupHas(ch, point)) return Screen.CatchupPlayer(ch.playlistId, ch.streamId, point, filter)
    Toast.makeText(context.applicationContext, resumeGone(point), Toast.LENGTH_LONG).show()
    return null
}

/** "Catch-up from Wed 3 Dec 21:14 is no longer available for this channel." */
fun resumeGone(point: Long) = appString(R.string.live_resume_gone, formatDayTime(point))
