package com.biskyt.mytvplayer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.container
import com.biskyt.mytvplayer.data.ProxyUse
import com.biskyt.mytvplayer.data.isOneOf
import com.biskyt.mytvplayer.ui.appViewModel
import com.biskyt.mytvplayer.ui.common.CycleSettingRow
import com.biskyt.mytvplayer.ui.common.SettingRow
import com.biskyt.mytvplayer.ui.common.cycle

/**
 * When this device uses the playlists' proxies (see ProxyChoice), and for "At home only", which network is home. Only the
 * user sets it, with its own row: a first look at the choices in a hotel must not make the hotel home.
 */
@Composable
internal fun ProxyUseRows() {
    val vm = appViewModel { SettingsViewModel(it) }
    val s = vm.settings.collectAsState().value ?: return
    val c = LocalContext.current.container
    val networks = remember { c.localNetworks }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val label = when (s.proxyUse) {
            ProxyUse.ALWAYS -> R.string.settings_proxy_use_always
            ProxyUse.HOME -> R.string.settings_proxy_use_home
            ProxyUse.NEVER -> R.string.settings_proxy_use_never
        }
        CycleSettingRow(
            stringResource(R.string.settings_proxy_use),
            stringResource(R.string.settings_proxy_use_help),
            stringResource(label),
            { d -> vm.update { it.copy(proxyUse = ProxyUse.entries.cycle(it.proxyUse, d)) } }
        )
        if (s.proxyUse == ProxyUse.HOME) {
            val here = networks.changes.collectAsState(initial = null).value
            val help = when {
                here == null -> null
                s.homeNetwork.isOneOf(here) -> R.string.settings_home_network_here
                s.homeNetwork == null -> R.string.settings_home_network_unset
                here.isEmpty() -> R.string.settings_home_network_none
                else -> R.string.settings_home_network_other
            }
            SettingRow(stringResource(R.string.settings_home_network), help?.let { stringResource(it) }, {
                networks.now().firstOrNull()?.let { home -> vm.update { it.copy(homeNetwork = home) } }
            })
        }
    }
}
