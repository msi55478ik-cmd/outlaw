package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class ResolverConfigTest {
    @Test fun emptyFallsBackToPublicResolvers() {
        assertEquals("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", resolverConfig(emptyList()))
    }

    @Test fun scopedIpv6IsDroppedAndIpv4ComesFirst() {
        val config = resolverConfig(listOf("fe80::1%wlan0", "2001:4860:4860::8888", "192.168.1.1"))
        assertEquals("nameserver 192.168.1.1\nnameserver 2001:4860:4860::8888\nnameserver 8.8.8.8\n", config)
    }

    @Test fun atMostThreeServers() {
        val config = resolverConfig(listOf("10.0.0.1", "10.0.0.2", "10.0.0.3", "10.0.0.4"))
        assertEquals(3, config.lines().count { it.startsWith("nameserver") })
    }
}
