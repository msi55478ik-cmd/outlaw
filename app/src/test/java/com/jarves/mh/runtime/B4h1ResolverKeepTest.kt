package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * b4h1 (Guest 2026-10-28 20:30:00, `lookup … on 1.1.1.1:53`): while Android reports no network for Outlaw, the guest's
 * resolv.conf keeps the last real servers instead of shrinking to the public fallbacks, which could outlive the outage.
 */
class B4h1ResolverKeepTest {
    private val wifi = "nameserver 192.168.1.1\nnameserver 8.8.8.8\nnameserver 1.1.1.1\n"

    @Test fun noServersFromAndroidKeepsTheLastRealOnes() {
        assertNull(resolverUpdate(wifi, emptyList()))
        assertNull("only unusable (scoped) servers is no servers", resolverUpdate(wifi, listOf("fe80::1%wlan0")))
    }

    @Test fun aNewNetworksServersReplaceThem() {
        assertEquals("nameserver 10.0.0.1\nnameserver 8.8.8.8\nnameserver 1.1.1.1\n", resolverUpdate(wifi, listOf("10.0.0.1")))
    }

    @Test fun aMissingOrEmptyFileStillGetsTheFallbacks() {
        assertEquals("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", resolverUpdate(null, emptyList()))
        assertEquals("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", resolverUpdate("", emptyList()))
    }

    @Test fun aFileWithOnlyTheFallbacksIsNotARealOneToKeep() {
        // Already fallbacks: nothing to change either way (same text).
        assertEquals("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", resolverUpdate("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", emptyList()))
    }
}
