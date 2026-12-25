package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.builtin.BlenderLan
import com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings
import com.jarves.mh.outlaw.tool.builtin.McpSecrets
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.tools.McpTransport
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MCPX-B: « Blender (PC) » — OFF by default, LAN streamable HTTP (NETWORK: asks every call), SAFE_MODE in the command. */
class BlenderLanTest {
    private object NoSecrets : McpSecrets {
        override fun get(slot: String): String? = null
        override fun set(slot: String, secret: String?) {}
    }

    private fun settings() = BuiltinMcpSettings(File(Files.createTempDirectory("blender").toFile(), "b.json"), NoSecrets)

    @Test fun offByDefaultAndOnlyWithAHost() {
        val s = settings()
        assertTrue(RemotePresets.servers(s).isEmpty())
        s.setRemote(BlenderLan.ID, true)
        assertTrue("no host yet", RemotePresets.servers(s).isEmpty())
        s.setBlender("192.168.1.20", 8765)
        val b = RemotePresets.servers(s).single()
        assertEquals("http://192.168.1.20:8765/mcp", b.url)
        assertEquals(McpTransport.HTTP, b.transport)
        assertTrue("no secret header", b.headers.isEmpty())
        s.setRemote(BlenderLan.ID, false)
        assertTrue(RemotePresets.servers(s).isEmpty())
    }

    @Test fun hostsAndPorts() {
        for (h in listOf("192.168.1.20", "mon-pc.local", "pc.tail1234.ts.net", "fe80::1")) assertTrue(h, BlenderLan.validHost(h))
        for (h in listOf("", "http://pc", "pc/mcp", "pc:8765", "a b", "-pc")) assertFalse(h, BlenderLan.validHost(h))
        assertEquals("http://[fe80::1]:8765/mcp", BlenderLan.url("fe80::1", 8765))
        assertFalse(BlenderLan.validPort(0)); assertFalse(BlenderLan.validPort(70000)); assertTrue(BlenderLan.validPort(BlenderLan.DEFAULT_PORT))
        assertEquals(8765, settings().blenderPort())
    }

    @Test fun theCommandKeepsSafeMode() {
        assertTrue(BlenderLan.PROXY_COMMAND.startsWith("BLENDER_MCP_SAFE_MODE=1 "))
        assertTrue(BlenderLan.PROXY_COMMAND.contains("--port 8765"))
    }
}
