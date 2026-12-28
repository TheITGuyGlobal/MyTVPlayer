package com.biskyt.mytvplayer.testutil

import com.biskyt.mytvplayer.core.net.HomeNetwork
import com.biskyt.mytvplayer.data.LocalNetworks
import kotlinx.coroutines.flow.MutableStateFlow

/** The Wi-Fi and cable networks that a test says the device is on: none at first. */
class FakeNetworks : LocalNetworks {
    override val changes = MutableStateFlow(emptyList<HomeNetwork>())

    override fun now() = changes.value
}
