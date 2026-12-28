package com.biskyt.mytvplayer.data

import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.RouteInfo
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.net.HomeNetwork
import com.biskyt.mytvplayer.core.net.ProxySettings
import com.biskyt.mytvplayer.core.net.ProxyType
import com.biskyt.mytvplayer.testutil.FakeNetworks
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import java.net.InetAddress
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** When this device uses the playlists' proxies: always, on the home network only, or never. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class ProxyChoiceTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val home = HomeNetwork("192.168.1.1", "192.168.1.0/24", "lan")
    private val cafe = HomeNetwork("10.0.0.1", "10.0.0.0/8")
    private val networks = FakeNetworks()

    @After
    fun tearDown() = scope.cancel()

    private suspend fun until(done: () -> Boolean) = withTimeout(10_000) { while (!done()) kotlinx.coroutines.delay(5) }

    @Test
    fun `the proxy is used always, at home only, or never, and each change shows`() = runBlocking {
        val settings = MutableStateFlow(Settings())
        val choice = ProxyChoice(settings, { networks }, scope)
        val seen = Collections.synchronizedList(ArrayList<Boolean>())
        scope.launch { choice.used.collect { seen += it } }
        until { seen == listOf(true) }
        assertTrue(choice.inUse())

        // No home network set yet: still used. Then with one: on mobile data, at home, and in a cafe.
        settings.value = Settings(proxyUse = ProxyUse.HOME)
        assertTrue(choice.inUse())
        settings.value = Settings(proxyUse = ProxyUse.HOME, homeNetwork = home)
        until { seen == listOf(true, false) && !choice.inUse() }
        networks.changes.value = listOf(home)
        until { seen == listOf(true, false, true) }
        assertTrue(choice.inUse())
        networks.changes.value = listOf(cafe)
        until { seen == listOf(true, false, true, false) }
        assertFalse(choice.inUse())

        networks.changes.value = listOf(home)
        until { seen.last() }
        settings.value = Settings(proxyUse = ProxyUse.NEVER, homeNetwork = home)
        until { !seen.last() && !choice.inUse() }
    }

    @Test
    fun `a playlist keeps its proxy while this device goes to the provider directly`() = runBlocking {
        val c = ApplicationProvider.getApplicationContext<TestApp>().container
        val provider = FakeProvider()
        val proxy = FakeProvider()
        try {
            val through = ProxySettings(ProxyType.HTTP, proxy.server.hostName, proxy.server.port)
            c.settings.update { it.copy(proxyUse = ProxyUse.NEVER) }
            until { !c.proxies.uses(through) }
            val id = c.playlists.add("Home", provider.url, "me", "secret", through)
            assertTrue(provider.requests.isNotEmpty())
            assertEquals(0, proxy.server.requestCount)
            assertEquals(through.host, c.playlists.get(id)!!.proxyHost)
            // A check of the proxy still asks the proxy.
            assertFalse(c.proxies.through(through) === c.proxies.forProxy(through))
        } finally {
            provider.close()
            proxy.close()
        }
    }

    private fun route(to: String, prefix: Int, router: String): RouteInfo {
        val destination = ReflectionHelpers.callConstructor(
            IpPrefix::class.java,
            ClassParameter.from(InetAddress::class.java, InetAddress.getByName(to)),
            ClassParameter.from(Int::class.javaPrimitiveType, prefix)
        )
        return ReflectionHelpers.callConstructor(
            RouteInfo::class.java,
            ClassParameter.from(IpPrefix::class.java, destination),
            ClassParameter.from(InetAddress::class.java, InetAddress.getByName(router)),
            ClassParameter.from(String::class.java, "wlan0")
        )
    }

    private fun address(ip: String, prefix: Int): LinkAddress = ReflectionHelpers.callConstructor(
        LinkAddress::class.java,
        ClassParameter.from(InetAddress::class.java, InetAddress.getByName(ip)),
        ClassParameter.from(Int::class.javaPrimitiveType, prefix)
    )

    @Test
    fun `a network is known by its routers, its addresses and its domain`() {
        val properties = LinkProperties().apply {
            interfaceName = "wlan0"
            domains = "Lan"
            setLinkAddresses(listOf(address("fe80::5", 64), address("192.168.6.37", 22)))
        }
        assertNull("no router yet", properties.homeNetwork())
        properties.addRoute(route("0.0.0.0", 0, "192.168.4.1"))
        properties.addRoute(route("::", 0, "fe80::1"))
        assertEquals(HomeNetwork("192.168.4.1", "192.168.4.0/22", "lan", setOf("fe80:0:0:0:0:0:0:1")), properties.homeNetwork())
    }

    @Test
    fun `Android's networks can be read and followed`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        val android = AndroidNetworks(app)
        android.now()
        val seen = Collections.synchronizedList(ArrayList<List<HomeNetwork>>())
        val job = scope.launch { android.changes.collect { seen += it } }
        until { seen.isNotEmpty() }
        val callbacks = org.robolectric.Shadows.shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks
        val network = org.robolectric.shadows.ShadowNetwork.newInstance(7)
        val properties = LinkProperties().apply {
            interfaceName = "wlan0"
            setLinkAddresses(listOf(address("192.168.1.20", 24)))
            addRoute(route("0.0.0.0", 0, "192.168.1.1"))
        }
        until { callbacks.isNotEmpty() }
        callbacks.toList().forEach { it.onLinkPropertiesChanged(network, properties) }
        until { seen.last() == listOf(home.copy(domain = null)) }
        callbacks.toList().forEach { it.onLost(network) }
        until { seen.last().isEmpty() }
        job.cancel()
    }
}
