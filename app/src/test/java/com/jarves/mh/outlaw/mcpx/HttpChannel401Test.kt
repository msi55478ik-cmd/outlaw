package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.mcp.HttpChannel
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.mcp.McpHttpAuth
import com.jarves.mh.outlaw.tool.mcp.VaultBinding
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthRetry
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MCPX-B: a 401 gets exactly one retry with the headers the OAuth layer returns; without an answer it fails cleanly. */
class HttpChannel401Test {
    private val seen = CopyOnWriteArrayList<String?>()
    /** A tiny HTTP/1.1 server on 127.0.0.1 (one request per connection): 401 unless « Bearer fresh ». */
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val serving = Thread {
        while (!server.isClosed) {
            val sock = try { server.accept() } catch (e: java.io.IOException) { break }
            sock.use { so ->
                val inp = so.getInputStream().bufferedReader()
                var auth: String? = null
                var len = 0
                while (true) {
                    val line = inp.readLine() ?: break
                    if (line.isEmpty()) break
                    val k = line.substringBefore(':').trim().lowercase(); val v = line.substringAfter(':').trim()
                    if (k == "authorization") auth = v
                    if (k == "content-length") len = v.toInt()
                }
                repeat(len) { inp.read() }
                seen += auth
                val out = so.getOutputStream()
                if (auth != "Bearer fresh") {
                    out.write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                } else {
                    val body = """{"jsonrpc":"2.0","id":1,"result":{"ok":true}}""".toByteArray()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body)
                }
                out.flush()
            }
        }
    }.apply { isDaemon = true; start() }
    private val url = "http://127.0.0.1:${server.localPort}/mcp"
    private val init = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").put("params", JSONObject())

    @After fun tearDown() { McpHttpAuth.onUnauthorized = null; server.close() }

    @Test fun retriesOnceWithTheRefreshedHeader() = runBlocking {
        val asked = CopyOnWriteArrayList<String?>()
        McpHttpAuth.onUnauthorized = { _, u, sent -> assertEquals(url, u); asked += sent; mapOf("Authorization" to "Bearer fresh") }
        val ch = HttpChannel(url, mapOf("Authorization" to "Bearer vault:outlaw.mcp/oauth.higgsfield.access"))
        ch.send(init)
        val answer = withTimeout(10_000) { ch.incoming.receive() }
        assertTrue(answer.toString(), answer.optJSONObject("result")?.optBoolean("ok") == true)
        assertEquals(listOf("Bearer vault:outlaw.mcp/oauth.higgsfield.access", "Bearer fresh"), seen.toList())
        assertEquals(listOf<String?>("Bearer vault:outlaw.mcp/oauth.higgsfield.access"), asked.toList())
        ch.close()
    }

    @Test fun noOAuthAnswerIsAnErrorWithoutRetry() = runBlocking {
        McpHttpAuth.onUnauthorized = { _, _, _ -> null }
        val ch = HttpChannel(url, mapOf("Authorization" to "Bearer old"))
        ch.send(init)
        val answer = withTimeout(10_000) { ch.incoming.receive() }
        assertTrue(answer.toString(), answer.optJSONObject("error")?.optString("message").orEmpty().contains("401"))
        assertEquals(1, seen.size)
        ch.close()
    }

    // ---- MCPX-A6-b (RV-MCPX2 MUST-2): the 401 answer goes through the vault binding, for the person's preset only ----
    private val slot = "oauth.${RemotePresets.HIGGSFIELD.id}.access"
    private fun preset(scope: McpScope, headers: Map<String, String>) = McpServer(appPreset = "higgsfield", // MCPX-A7-a: built as RemotePresets.servers builds it
       
        id = RemotePresets.HIGGSFIELD.serverName, name = RemotePresets.HIGGSFIELD.serverName, transport = McpTransport.HTTP,
        url = RemotePresets.HIGGSFIELD.url, headers = headers, scope = scope,
    )

    @Test fun aProjectServerAtThePresetUrlNeverGetsThePersonsTokenOn401() = runBlocking {
        val vault = InMemorySecretVault()
        val h = vault.store(OAuthStore.NS, slot, "Higgsfield", "fresh".toCharArray())
        val asked = CopyOnWriteArrayList<String>()
        // the real handler: a PROJECT server (even named like the preset, at the preset's URL) is not answered, no refresh runs
        McpHttpAuth.onUnauthorized = OAuthRetry.handler({ id, _ -> asked += id; mapOf("Authorization" to "Bearer ${h.ref}") })
        val project = preset(McpScope.PROJECT, emptyMap())
        val ch = HttpChannel(url, project.headers, headerResolver = VaultBinding.resolver(project) { vault }, owner = project)
        ch.send(init)
        val answer = withTimeout(10_000) { ch.incoming.receive() }
        assertTrue(answer.toString(), answer.optJSONObject("error")?.optString("message").orEmpty().contains("401"))
        assertTrue("no refresh for a project server", asked.isEmpty())
        assertEquals(listOf<String?>(null), seen.toList())
        ch.close()
        // and even a handler that answered with the handle could not carry the token there: the binding refuses it
        McpHttpAuth.onUnauthorized = { _, _, _ -> mapOf("Authorization" to "Bearer ${h.ref}") }
        val ch2 = HttpChannel(url, project.headers, headerResolver = VaultBinding.resolver(project) { vault }, owner = project)
        ch2.send(init)
        val answer2 = withTimeout(10_000) { ch2.incoming.receive() }
        assertTrue(answer2.toString(), answer2.has("error"))
        assertFalse("the token never left for a project server", seen.any { it?.contains("fresh") == true })
        assertFalse(answer2.toString().contains("fresh"))
        ch2.close()
    }

    @Test fun thePersonsPresetRetriesWithTheRefreshedTokenThroughTheBinding() = runBlocking {
        val vault = InMemorySecretVault()
        val h = vault.store(OAuthStore.NS, slot, "Higgsfield", "stale".toCharArray())
        val asked = CopyOnWriteArrayList<String?>()
        McpHttpAuth.onUnauthorized = OAuthRetry.handler({ id, sent ->
            asked += "$id|$sent"
            vault.store(OAuthStore.NS, slot, "Higgsfield", "fresh".toCharArray()) // the refresh, rotated into the same slot
            mapOf("Authorization" to "Bearer ${h.ref}")
        })
        val mine = preset(McpScope.USER, mapOf("Authorization" to "Bearer ${h.ref}"))
        val ch = HttpChannel(url, mine.headers, headerResolver = VaultBinding.resolver(mine) { vault }, owner = mine)
        ch.send(init)
        val answer = withTimeout(10_000) { ch.incoming.receive() }
        assertTrue(answer.toString(), answer.optJSONObject("result")?.optBoolean("ok") == true)
        assertEquals(listOf<String?>("Bearer stale", "Bearer fresh"), seen.toList())
        assertEquals(listOf<String?>("${RemotePresets.HIGGSFIELD.id}|Bearer ${h.ref}"), asked.toList())
        ch.close()
    }
}
