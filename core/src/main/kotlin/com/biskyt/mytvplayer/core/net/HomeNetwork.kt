package com.biskyt.mytvplayer.core.net

import kotlinx.serialization.Serializable

/**
 * What a Wi-Fi or cable network looks like from this device, to know the home network again. The name of a Wi-Fi network
 * needs the location permission, so it is not used.
 *
 * [router] is the router's IPv4 address and [subnet] the network's ("192.168.1.0/24"). Many homes have the same ones, so
 * [domain] (such as "lan") and [routers6], the router's IPv6 addresses, tell two such networks apart when both have them.
 */
@Serializable
data class HomeNetwork(
    val router: String,
    val subnet: String,
    val domain: String? = null,
    val routers6: Set<String> = emptySet()
) {
    /** Whether [other] is this network. IPv6 can come a moment after IPv4: a part that one of them lacks does not count. */
    fun matches(other: HomeNetwork): Boolean = router == other.router &&
        subnet == other.subnet &&
        (domain == null || other.domain == null || domain == other.domain) &&
        (routers6.isEmpty() || other.routers6.isEmpty() || routers6.any { it in other.routers6 })
}
