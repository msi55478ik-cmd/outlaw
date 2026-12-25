package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.mcp.HttpChannel
import com.jarves.mh.outlaw.tool.mcp.McpDestination
import com.jarves.mh.outlaw.tool.mcp.McpException
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * A5 (2.1 security audit): a Coffre key (`vault:` handle) is never resolved for a public plain-http:// MCP server — it
 * would cross the internet unencrypted. Only https://, or http:// to a loopback / private address (the person's own
 * LAN or Tailscale server), gets it. The resolver here throws a sentinel instead of returning a value, so no socket is
 * ever opened: the test only observes whether the key would have been looked up.
 */
class A5PlainHttpVaultTest {
    private val init = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").put("params", JSONObject())

    private fun attempt(url: String, address: String): Pair<Int, String> = runBlocking {
        val calls = AtomicInteger()
        val pin = McpDestination.Pinned(url.substringBefore("://"), "mcp.example", 80, InetAddress.getByName(address))
        val ch = HttpChannel(url, mapOf("Authorization" to "Bearer vault:mcp/demo"), headerResolver = { calls.incrementAndGet(); throw IllegalStateException("RESOLVED") }, pin = pin)
        val msg = try {
            ch.send(init)
            withTimeoutOrNull(5_000) { ch.incoming.receive() }?.toString().orEmpty()
        } catch (e: Exception) {
            e.message.orEmpty()
        } finally {
            runCatching { ch.close() }
        }
        calls.get() to msg
    }

    @Test fun publicPlainHttp_neverResolvesTheKey() {
        val (calls, msg) = attempt("http://mcp.example/mcp", "203.0.113.5")
        assertEquals("the vault handle was looked up for a public http:// server: $msg", 0, calls)
        assertTrue(msg, "unencrypted" in msg)
    }

    @Test fun privateHttpAndHttps_stillResolve() {
        assertEquals(1, attempt("http://pc.lan/mcp", "192.168.1.20").first)
        assertEquals(1, attempt("http://pc.tail/mcp", "100.101.102.103").first)
        assertEquals(1, attempt("https://mcp.example/mcp", "203.0.113.5").first)
    }

    @Test fun theRuleItself() {
        fun refused(url: String, pin: McpDestination.Pinned? = null) = try { McpDestination.requireTlsForSecrets(url, pin); false } catch (e: McpException) { true }
        assertTrue(refused("http://mcp.example/mcp"))
        assertTrue(refused("http://8.8.8.8/mcp"))
        assertTrue(refused("http://localhost:9/mcp"))
        assertTrue(!refused("http://127.0.0.1:9/mcp"))
        assertTrue(!refused("http://[::1]:9/mcp"))
        assertTrue(!refused("http://10.0.0.2:9/mcp"))
        assertTrue(!refused("https://mcp.example/mcp"))
        try { McpDestination.requireTlsForSecrets("http://x.example/mcp", McpDestination.Pinned("http", "x.example", 80, InetAddress.getByName("1.1.1.1"))); fail() } catch (_: McpException) {}
    }
}
