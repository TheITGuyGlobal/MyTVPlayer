package com.biskyt.mytvplayer.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.biskyt.mytvplayer.core.net.HomeNetwork
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking

/** When this device uses the playlists' proxies (the owner, 2026-12-28). */
enum class ProxyUse { ALWAYS, HOME, NEVER }

/** The Wi-Fi and cable networks that this device is on, also under a VPN. */
interface LocalNetworks {
    fun now(): List<HomeNetwork>

    /** [now], and again after each change. */
    val changes: Flow<List<HomeNetwork>>
}

/**
 * Whether this device uses the playlists' proxies now: always, only on the home network, or never. A playlist keeps its
 * proxy, and syncs it, whatever this device does: a phone away from home must not take the proxy from the TVs.
 * While the home network is not set, the proxies are used: traffic does not go around them by surprise.
 */
class ProxyChoice(private val settings: Flow<Settings>, private val networks: () -> LocalNetworks, scope: CoroutineScope) {
    private val saved = settings.map { it.proxyUse to it.homeNetwork }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, null)

    /** For a request that starts now. The settings are read already, but for the first moment of the app. */
    fun inUse(): Boolean {
        val (use, home) = saved.value ?: runBlocking { settings.first() }.let { it.proxyUse to it.homeNetwork }
        return when (use) {
            ProxyUse.ALWAYS -> true
            ProxyUse.HOME -> home == null || home.isOneOf(networks().now())
            ProxyUse.NEVER -> false
        }
    }

    /** [inUse], and each change of it. The networks are followed only when they count. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val used: Flow<Boolean> = settings.map { it.proxyUse to it.homeNetwork }.distinctUntilChanged().flatMapLatest { (use, home) ->
        if (use == ProxyUse.HOME && home != null) networks().changes.map { home.isOneOf(it) } else flowOf(use != ProxyUse.NEVER)
    }.distinctUntilChanged()
}

internal fun HomeNetwork?.isOneOf(networks: List<HomeNetwork>) = this != null && networks.any(::matches)

class AndroidNetworks(context: Context) : LocalNetworks {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    @Suppress("DEPRECATION") // allNetworks: under a VPN, the active network is the VPN's
    override fun now(): List<HomeNetwork> = connectivity.allNetworks.filter { n ->
        connectivity.getNetworkCapabilities(n)?.let { caps ->
            LOCAL.any(caps::hasTransport) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } == true
    }.mapNotNull { connectivity.getLinkProperties(it)?.homeNetwork() }

    override val changes: Flow<List<HomeNetwork>> = callbackFlow {
        val here = HashMap<Network, HomeNetwork>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            // Before Android 8, a network that comes back does not always tell its properties.
            override fun onAvailable(network: Network) = note(network, connectivity.getLinkProperties(network))

            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = note(network, properties)

            private fun note(network: Network, properties: LinkProperties?) {
                val home = properties?.homeNetwork()
                if (home == null) here.remove(network) else here[network] = home
                trySend(here.values.toList())
            }

            override fun onLost(network: Network) {
                here.remove(network)
                trySend(here.values.toList())
            }
        }
        trySend(now())
        // (Without VPNs: a request leaves them out by default.)
        val request = NetworkRequest.Builder().apply { LOCAL.forEach(::addTransportType) }.build()
        // Some Android 11 devices refuse it with a SecurityException: then only the state at the start is known.
        val follows = runCatching { connectivity.registerNetworkCallback(request, callback) }.isSuccess
        awaitClose { if (follows) connectivity.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    private companion object {
        val LOCAL = listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET)
    }
}

/** Null without an IPv4 router. */
internal fun LinkProperties.homeNetwork(): HomeNetwork? {
    val routers = routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway }.filterNot { it.isAnyLocalAddress }
    val router = routers.firstOrNull { it is Inet4Address } ?: return null
    val link = linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
    return HomeNetwork(
        router = router.hostAddress.orEmpty(),
        subnet = subnet(link.address, link.prefixLength),
        domain = domains?.trim()?.lowercase()?.ifEmpty { null },
        // Without the interface's name ("fe80::1%wlan0"): it is this device's own.
        routers6 = routers.filter { it !is Inet4Address }.mapTo(HashSet()) { it.hostAddress.orEmpty().substringBefore('%') }
    )
}

/** The first address of [address]'s network: "192.168.1.0/24". */
private fun subnet(address: InetAddress, prefix: Int): String {
    val bytes = address.address
    val network = ByteArray(bytes.size) { i ->
        val bits = (prefix - i * Byte.SIZE_BITS).coerceIn(0, Byte.SIZE_BITS)
        (bytes[i].toInt() and (BYTE shl (Byte.SIZE_BITS - bits))).toByte()
    }
    return "${InetAddress.getByAddress(network).hostAddress}/$prefix"
}

private const val BYTE = 0xFF
