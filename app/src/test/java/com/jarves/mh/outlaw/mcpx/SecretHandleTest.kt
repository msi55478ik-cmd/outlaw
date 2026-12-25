package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.vault.SecretHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecretHandleTest {
    @Test fun formatParseAndToStringAreTheRefOnly() {
        val h = SecretHandle.of("outlaw.mcp", "remote.higgsfield")
        assertEquals("vault:outlaw.mcp/remote.higgsfield", h.toString())
        assertEquals(h, SecretHandle.parse(" vault:outlaw.mcp/remote.higgsfield "))
        assertEquals("outlaw.mcp", h.namespace)
        assertEquals("remote.higgsfield", h.slot)
        assertEquals("handle=vault:outlaw.mcp/remote.higgsfield", "handle=$h")
    }

    @Test fun rejectsMalformedRefs() {
        assertNull(SecretHandle.parse("sk-live-123"))
        assertNull(SecretHandle.parse("vault:/x"))
        assertNull(SecretHandle.parse("vault:NS/x"))
        assertNull(SecretHandle.parse("vault:ns/"))
    }

    @Test fun findsHandlesInText() {
        assertEquals(listOf("vault:outlaw.mcp/a", "vault:meta/key"),
            SecretHandle.findIn("Bearer vault:outlaw.mcp/a and vault:meta/key.").map { it.ref })
    }
}
