package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.mcp.McpDestination
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * NET11-b (RV-FINALB SHOULD-3): an IPv6 address that carries an IPv4 one (NAT64, 6to4, Teredo, IPv4-compatible, mapped)
 * is judged by the IPv4 it carries; local-use NAT64 64:ff9b:1::/48 is never public. On an IPv6-only carrier with DNS64,
 * 64:ff9b::a00:5 IS 10.0.0.5 once translated.
 */
class McpDestinationEmbeddedIpv4Test {
    private fun ip(s: String): InetAddress = InetAddress.getByName(s) // literals only: no lookup

    private val notPublic = listOf(
        "64:ff9b::7f00:1" to "NAT64 of 127.0.0.1",
        "64:ff9b::a00:5" to "NAT64 of 10.0.0.5",
        "64:ff9b::c0a8:101" to "NAT64 of 192.168.1.1",
        "64:ff9b::a9fe:a9fe" to "NAT64 of 169.254.169.254 (cloud metadata)",
        "64:ff9b::6440:1" to "NAT64 of 100.64.0.1 (CGNAT)",
        "64:ff9b:1::808:808" to "local-use NAT64 /48, even around a public IPv4",
        "64:ff9b:1:abcd::1" to "local-use NAT64 /48",
        "2002:7f00:1::1" to "6to4 of 127.0.0.1",
        "2002:a00:5::" to "6to4 of 10.0.0.5",
        "2002:c0a8:101:1::1" to "6to4 of 192.168.1.1",
        "2001:0:4136:e378:8000:63bf:f5ff:fffa" to "Teredo, client 10.0.0.5 (public server)",
        "2001:0:4136:e378:8000:63bf:80ff:fffe" to "Teredo, client 127.0.0.1",
        "2001:0:a00:5:8000:63bf:f7f7:f7f7" to "Teredo, server 10.0.0.5 (public client)",
        "::7f00:2" to "IPv4-compatible 127.0.0.2",
        "::a00:5" to "IPv4-compatible 10.0.0.5",
        "::c0a8:101" to "IPv4-compatible 192.168.1.1",
        "::2" to "IPv4-compatible 0.0.0.2",
        "::ffff:10.0.0.5" to "IPv4-mapped 10.0.0.5 (unchanged)",
        "::ffff:0:a00:5" to "IPv4-translated (RFC 2765) 10.0.0.5",
        "::ffff:0:7f00:1" to "IPv4-translated (RFC 2765) 127.0.0.1",
        "::ffff:0:a9fe:a9fe" to "IPv4-translated (RFC 2765) 169.254.169.254",
        "fd00::1" to "unique local (unchanged)",
        "fe80::1" to "link-local (unchanged)",
        "::1" to "loopback (unchanged)",
    )
    private val public = listOf(
        "64:ff9b::808:808" to "NAT64 of 8.8.8.8",
        "64:ff9b::101:101" to "NAT64 of 1.1.1.1",
        "2002:808:808::1" to "6to4 of 8.8.8.8",
        "2001:0:4136:e378:8000:63bf:f7f7:f7f7" to "Teredo, server 65.54.227.120, client 8.8.8.8",
        "::808:808" to "IPv4-compatible 8.8.8.8",
        "::ffff:0:808:808" to "IPv4-translated (RFC 2765) 8.8.8.8",
        "2606:4700:4700::1111" to "plain global IPv6",
        "2001:4860:4860::8888" to "2001:4860:: is not Teredo",
        "2a00:1450:4007:80c::200e" to "plain global IPv6",
    )

    @Test fun anEmbeddedNonPublicIpv4MakesTheIpv6AddressNonPublic() {
        val wrong = notPublic.filter { (a, _) -> McpDestination.isPublic(ip(a)) }
        assertTrue("treated as public: $wrong", wrong.isEmpty())
    }

    @Test fun anEmbeddedPublicIpv4AndPlainGlobalIpv6StayPublic() {
        val wrong = public.filter { (a, _) -> !McpDestination.isPublic(ip(a)) }
        assertTrue("treated as non-public: $wrong", wrong.isEmpty())
    }

    @Test fun theEmbeddedAddressesAreDecodedExactly() {
        fun dec(a: String) = McpDestination.embeddedIpv4(ip(a).address)?.map { it.hostAddress }
        assertEquals(listOf("10.0.0.5"), dec("64:ff9b::a00:5"))
        assertEquals(listOf("192.168.1.1"), dec("2002:c0a8:101:1::1"))
        assertEquals(listOf("65.54.227.120", "10.0.0.5"), dec("2001:0:4136:e378:8000:63bf:f5ff:fffa"))
        assertEquals(listOf("10.0.0.5"), dec("::a00:5"))
        assertEquals(null, dec("2606:4700:4700::1111"))
    }

    /** NET11-j (RV-NET11 NIT-1): RFC 2765 IPv4-translated ::ffff:0:a.b.c.d is decoded and judged by its IPv4. */
    @Test fun anIpv4TranslatedAddressIsDecodedAndJudgedByItsIpv4() {
        assertEquals(listOf("10.0.0.5"), McpDestination.embeddedIpv4(ip("::ffff:0:a00:5").address)?.map { it.hostAddress })
        assertTrue(!McpDestination.isPublic(ip("::ffff:0:a00:5")))
        assertTrue(McpDestination.isPublic(ip("::ffff:0:808:808")))
        val pin = McpDestination.Pinned("https", "mcp.example.com", 443, ip("8.8.8.8"))
        assertTrue(!McpDestination.peerAllowed(ip("::ffff:0:c0a8:101"), pin))
    }

    @Test fun aNameAnsweringNat64OfAPrivateAddressIsRefusedAtPinTime() {
        try {
            McpDestination.pin("https://mcp.example.com/mcp", allowPrivate = false, resolve = { listOf(ip("64:ff9b::a00:5")) })
            fail("a DNS64 answer for 10.0.0.5 must be refused")
        } catch (expected: McpDestination.Refused) {
            assertTrue(expected.message!!, expected.message!!.contains("private or local"))
        }
        // The person's own server (allowPrivate) is still allowed, and a NAT64 public answer pins normally.
        McpDestination.pin("https://mcp.example.com/mcp", allowPrivate = true, resolve = { listOf(ip("64:ff9b::a00:5")) })
        McpDestination.pin("https://mcp.example.com/mcp", allowPrivate = false, resolve = { listOf(ip("64:ff9b::808:808")) })
    }

    @Test fun theGuardRefusesAPeerThatIsNat64OfAPrivateAddress() {
        val pin = McpDestination.Pinned("https", "mcp.example.com", 443, ip("8.8.8.8"))
        assertTrue(!McpDestination.peerAllowed(ip("64:ff9b::a00:5"), pin))
        assertTrue(!McpDestination.peerAllowed(ip("2002:a00:5::1"), pin))
        assertTrue(McpDestination.peerAllowed(ip("64:ff9b::808:808"), pin))
    }
}
