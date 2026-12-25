package com.jarves.mh.outlaw.tool.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress

/** ENG-R: « .invalid » (RFC 6761) is refused before any lookup, even when a resolver answers it; refusals carry a kind. */
class McpDestinationReservedNameTest {
    private val answersEverything = { _: String -> listOf(InetAddress.getByName("93.184.215.14")) }

    @Test fun invalidNamesNeverPin() {
        for (u in listOf("https://rakazo.invalid", "https://x.INVALID./mcp", "http://invalid")) {
            val e = assertThrows(McpDestination.Refused::class.java) { McpDestination.pin(u, allowPrivate = true, resolve = answersEverything) }
            assertEquals(u, McpDestination.Kind.UNRESOLVABLE, e.kind)
        }
    }

    @Test fun kinds() {
        assertEquals(McpDestination.Kind.SCHEME, assertThrows(McpDestination.Refused::class.java) { McpDestination.pin("ftp://a.example", false, answersEverything) }.kind)
        assertEquals(McpDestination.Kind.PRIVATE, assertThrows(McpDestination.Refused::class.java) { McpDestination.pin("https://a.example", false) { listOf(InetAddress.getByName("10.0.0.1")) } }.kind)
    }
}
