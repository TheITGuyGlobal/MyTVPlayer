package com.biskyt.mytvplayer.core.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNetworkTest {
    private val home = HomeNetwork("192.168.1.1", "192.168.1.0/24", "lan", setOf("fe80::1"))

    @Test
    fun `the home network is known again, also before its IPv6 router is there`() {
        assertTrue(home.matches(home))
        assertTrue(home.matches(home.copy(routers6 = emptySet())))
        assertTrue(home.copy(domain = null).matches(home))
    }

    @Test
    fun `another network is not it, also with the same router address`() {
        assertFalse(home.matches(home.copy(router = "192.168.0.1", subnet = "192.168.0.0/24")))
        assertFalse(home.matches(home.copy(subnet = "192.168.0.0/16")))
        assertFalse(home.matches(home.copy(domain = "cafe")))
        assertFalse(home.matches(home.copy(routers6 = setOf("fe80::2"))))
    }
}
