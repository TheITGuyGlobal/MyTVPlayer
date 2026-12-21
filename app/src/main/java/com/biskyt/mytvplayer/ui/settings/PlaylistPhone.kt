package com.biskyt.mytvplayer.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.core.net.PhoneField
import com.biskyt.mytvplayer.core.net.PhoneFormText
import com.biskyt.mytvplayer.ui.common.PhoneEntry

/** The names of the phone page's boxes for a playlist ([PlaylistPhoneEntry]). */
internal object PlaylistBoxes {
    const val NAME = "name"
    const val SERVER = "server"
    const val USERNAME = "username"
    const val PASSWORD = "password"
    const val MOVIES = "movies"
    const val SERIES = "series"
}

/**
 * The phone page for the playlist form ([PhoneEntry]), on a TV: the user types the playlist's details on their phone.
 * Its boxes are those of the form for the type chosen on the TV when the page opens. What the phone sends fills in the
 * form ([PlaylistEditViewModel.fromPhone]), and the user then checks it and selects [button] ("Save", or "Continue" on
 * first launch). The phone never saves a playlist itself, and the page never shows what the form holds.
 */
@Composable
internal fun PlaylistPhoneEntry(vm: PlaylistEditViewModel, button: String) {
    val text = PhoneFormText(
        stringResource(R.string.settings_playlist_phone_title),
        stringResource(R.string.settings_playlist_phone_hint),
        stringResource(R.string.settings_phone_send),
        stringResource(R.string.settings_playlist_phone_done, button)
    )
    val name = PhoneField(PlaylistBoxes.NAME, stringResource(R.string.settings_playlist_name))
    val xtream = listOf(
        name,
        PhoneField(PlaylistBoxes.SERVER, stringResource(R.string.settings_playlist_server), url = true),
        PhoneField(PlaylistBoxes.USERNAME, stringResource(R.string.settings_playlist_username)),
        PhoneField(PlaylistBoxes.PASSWORD, stringResource(R.string.settings_playlist_password))
    )
    val m3u = listOf(
        name,
        PhoneField(PlaylistBoxes.SERVER, stringResource(R.string.settings_playlist_address), url = true),
        PhoneField(PlaylistBoxes.MOVIES, stringResource(R.string.settings_playlist_movies), url = true),
        PhoneField(PlaylistBoxes.SERIES, stringResource(R.string.settings_playlist_series), url = true)
    )
    val received = stringResource(R.string.settings_playlist_phone_received, button)
    PhoneEntry(text, stringResource(R.string.settings_playlist_phone, button), { if (vm.m3u) m3u else xtream }) { values ->
        vm.fromPhone(values, received)
    }
}
