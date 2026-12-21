package com.biskyt.mytvplayer.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.core.net.PhoneChoice
import com.biskyt.mytvplayer.core.net.PhoneField
import com.biskyt.mytvplayer.core.net.PhoneFormText
import com.biskyt.mytvplayer.core.net.PhoneInput
import com.biskyt.mytvplayer.ui.common.PhoneEntry

/** The names of the phone page's boxes for a playlist ([PlaylistPhoneEntry]). */
internal object PlaylistBoxes {
    const val NAME = "name"
    const val SERVER = "server"
    const val USERNAME = "username"
    const val PASSWORD = "password"
    const val MOVIES = "movies"
    const val SERIES = "series"
    const val PROXY = "proxy"
    const val PROXY_HOST = "proxyHost"
    const val PROXY_PORT = "proxyPort"
    const val PROXY_USERNAME = "proxyUsername"
    const val PROXY_PASSWORD = "proxyPassword"

    /** The proxy list's value for no proxy. A proxy type's value is its name ([com.biskyt.mytvplayer.core.net.ProxyType.name]). */
    const val NO_PROXY = "none"
}

/**
 * The phone page for the playlist form ([PhoneEntry]), on a TV: the user types the playlist's details on their phone.
 * Its boxes are those of the form for the type chosen on the TV when the page opens, then the proxy's: its type ("As on
 * the TV" at first, which sends nothing) and its boxes. What the phone sends fills in the form ([PlaylistEditViewModel.fromPhone]), and the
 * user then checks it and selects [button] ("Save", or "Continue" on first launch). The phone never saves a playlist
 * itself, and the page never shows what the form's boxes hold.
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
        PhoneField(PlaylistBoxes.SERVER, stringResource(R.string.settings_playlist_server), PhoneInput.URL),
        PhoneField(PlaylistBoxes.USERNAME, stringResource(R.string.settings_playlist_username)),
        PhoneField(PlaylistBoxes.PASSWORD, stringResource(R.string.settings_playlist_password))
    )
    val m3u = listOf(
        name,
        PhoneField(PlaylistBoxes.SERVER, stringResource(R.string.settings_playlist_address), PhoneInput.URL),
        PhoneField(PlaylistBoxes.MOVIES, stringResource(R.string.settings_playlist_movies), PhoneInput.URL),
        PhoneField(PlaylistBoxes.SERIES, stringResource(R.string.settings_playlist_series), PhoneInput.URL)
    )
    // First, a choice that sends nothing, so that the proxy chosen on the TV stays unless one is chosen here.
    val keep = PhoneChoice("", stringResource(R.string.settings_playlist_phone_proxy_keep), selected = true)
    val proxyChoices = listOf(keep) +
        PROXY_TYPES.map { (type, label) -> PhoneChoice(type?.name ?: PlaylistBoxes.NO_PROXY, stringResource(label)) }
    val proxyBoxes = listOf(
        PhoneField(PlaylistBoxes.PROXY, stringResource(R.string.settings_proxy_title), choices = proxyChoices),
        PhoneField(PlaylistBoxes.PROXY_HOST, stringResource(R.string.settings_proxy_host), PhoneInput.URL),
        PhoneField(PlaylistBoxes.PROXY_PORT, stringResource(R.string.settings_proxy_port), PhoneInput.NUMBER),
        PhoneField(PlaylistBoxes.PROXY_USERNAME, stringResource(R.string.settings_proxy_username)),
        PhoneField(PlaylistBoxes.PROXY_PASSWORD, stringResource(R.string.settings_proxy_password))
    )
    val received = stringResource(R.string.settings_playlist_phone_received, button)
    PhoneEntry(text, stringResource(R.string.settings_playlist_phone, button), { (if (vm.m3u) m3u else xtream) + proxyBoxes }) { values ->
        vm.fromPhone(values, received)
    }
}
