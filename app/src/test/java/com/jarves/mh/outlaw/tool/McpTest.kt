package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.tool.mcp.HttpChannel
import com.jarves.mh.outlaw.tool.mcp.McpClient
import com.jarves.mh.outlaw.tool.mcp.McpException
import com.jarves.mh.outlaw.tool.mcp.McpTool
import com.jarves.mh.outlaw.tool.mcp.OutlawMcpHost
import com.jarves.mh.outlaw.tool.mcp.OutlawMcpServer
import com.jarves.mh.outlaw.tool.mcp.StdioChannel
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MCP over a scripted stdio peer (in-memory pipes) and a local HTTP server — no network. */
class McpTest {
    private val k = ToolTestKit()
    @After fun tearDown() = k.close()

    /** A scripted MCP server on pipes: answers initialize, two pages of tools, calls; logs noise on "stderr". */
    private class Peer(val hangOn: String? = null) {
        val toServer = PipedOutputStream()
        private val serverIn = PipedInputStream(toServer, 1 shl 16)
        private val serverOut = PipedOutputStream()
        val fromServer = PipedInputStream(serverOut, 1 shl 16)
        val received = java.util.Collections.synchronizedList(ArrayList<JSONObject>())

        private fun send(o: JSONObject) = synchronized(serverOut) { serverOut.write((o.toString() + "\n").toByteArray()); serverOut.flush() }

        val thread = Thread {
            runCatching {
                send(JSONObject().put("note", "not protocol"))
                serverOut.write("starting server v1 (log line)\n".toByteArray())
                serverIn.bufferedReader().forEachLine { line ->
                    val m = JSONObject(line)
                    received += m
                    if (!m.has("id")) return@forEachLine
                    val id = m.get("id")
                    val r = JSONObject().put("jsonrpc", "2.0").put("id", id)
                    when (m.optString("method")) {
                        "initialize" -> send(r.put("result", JSONObject().put("protocolVersion", "2025-06-18").put("capabilities", JSONObject()).put("serverInfo", JSONObject().put("name", "peer"))))
                        "tools/list" -> {
                            val cursor = m.optJSONObject("params")?.optString("cursor").orEmpty()
                            val tool = JSONObject().put("name", if (cursor.isEmpty()) "read_db" else "drop_db").put("description", "db tool")
                                .put("inputSchema", JSONObject().put("type", "object")).put("annotations", JSONObject().put("readOnlyHint", true))
                            val res = JSONObject().put("tools", JSONArray().put(tool))
                            if (cursor.isEmpty()) res.put("nextCursor", "p2")
                            send(r.put("result", res))
                        }
                        "tools/call" -> {
                            val name = m.getJSONObject("params").getString("name")
                            if (name == hangOn) return@forEachLine
                            // ask the client something first (a server request), then answer
                            send(JSONObject().put("jsonrpc", "2.0").put("id", "srv1").put("method", "ping"))
                            send(JSONObject().put("jsonrpc", "2.0").put("method", "notifications/tools/list_changed"))
                            val err = name == "drop_db"
                            send(r.put("result", JSONObject().put("isError", err).put("content", JSONArray().put(JSONObject().put("type", "text").put("text", if (err) "nope" else "rows: 3")))))
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }

    @Test fun stdioHandshakePaginationCallsListChangedAndTimeout() = runBlocking {
        val peer = Peer(hangOn = "slow")
        val channel = StdioChannel(peer.fromServer, peer.toServer)
        val client = McpClient("db", channel, requestTimeoutMs = 2_000)
        client.connect()
        // the notification is written before connect() returns but read by the peer's own thread: wait for it (flake fix)
        repeat(200) { if (peer.received.size > 1) return@repeat; kotlinx.coroutines.delay(10) }
        assertEquals("notifications/initialized", peer.received[1].optString("method"))
        val tools = client.tools()
        assertEquals(listOf("read_db", "drop_db"), tools.map { it.name })
        assertTrue(channel.log.any { "log line" in it })
        // readOnlyHint is NOT trusted: a stdio MCP tool is EXEC, an HTTP one NETWORK
        val t = McpTool(client, tools[0], remote = false)
        assertEquals(ToolAccess.EXEC, t.spec.access)
        assertEquals("mcp__db__read_db", t.spec.name)
        assertEquals(ToolAccess.NETWORK, McpTool(client, tools[0], remote = true).spec.access)
        val ok = t.run(k.raw(t.spec.name, "{}"), k.context)
        assertEquals("rows: 3", ok.content)
        // the client's answer to the server ping is read by the peer's own thread: wait for it (same race as above; PB2e flake fix)
        repeat(200) { if (peer.received.any { it.opt("id") == "srv1" && it.has("result") }) return@repeat; kotlinx.coroutines.delay(10) }
        assertTrue("server ping was answered", peer.received.any { it.opt("id") == "srv1" && it.has("result") })
        assertTrue(client.listChanged)
        val err = McpTool(client, tools[1], remote = false).run(k.raw("mcp__db__drop_db", "{}"), k.context)
        assertTrue(err.isError && err.content == "nope")
        // timeout → error + notifications/cancelled sent to the server
        val slow = McpTool(client, McpClient.ToolInfo("slow", "", "{}", false, false), remote = false, callTimeoutMs = 300).run(k.raw("mcp__db__slow", "{}"), k.context)
        assertTrue(slow.isError && slow.content.contains("did not answer"))
        repeat(100) { if (peer.received.any { it.optString("method") == "notifications/cancelled" }) return@repeat; Thread.sleep(10) }
        assertTrue(peer.received.any { it.optString("method") == "notifications/cancelled" })
        client.close()
        assertTrue(runCatching { client.tools(); false }.getOrElse { it is McpException })
    }

    @Test fun streamableHttpJsonAndSseWithSession() = runBlocking {
        val sessions = java.util.Collections.synchronizedList(ArrayList<String?>())
        TinyHttp { req ->
            val m = JSONObject(req.body)
            sessions += req.headers["mcp-session-id"]
            if (!m.has("id")) return@TinyHttp TinyHttp.Response(202)
            val r = JSONObject().put("jsonrpc", "2.0").put("id", m.get("id"))
            when (m.optString("method")) {
                "initialize" -> TinyHttp.Response(200, r.put("result", JSONObject().put("protocolVersion", "2025-06-18")).toString(), mapOf("Mcp-Session-Id" to "S1", "Content-Type" to "application/json"))
                "tools/list" -> {
                    val res = r.put("result", JSONObject().put("tools", JSONArray().put(JSONObject().put("name", "search").put("inputSchema", JSONObject().put("type", "object")))))
                    TinyHttp.Response(200, "event: message\ndata: $res\n\n", mapOf("Content-Type" to "text/event-stream"))
                }
                else -> TinyHttp.Response(500, "boom")
            }
        }.use { server ->
            val client = McpClient("web", HttpChannel("${server.base}/mcp"), requestTimeoutMs = 3_000)
            client.connect()
            val tools = client.tools()
            assertEquals("search", tools.single().name)
            assertEquals(null, sessions.first())
            assertTrue("session id sent after initialize", sessions.drop(1).all { it == "S1" })
            assertEquals(ToolAccess.NETWORK, McpTool(client, tools.single(), remote = true).spec.access)
            val bad = McpTool(client, tools.single(), remote = true).run(k.raw("mcp__web__search", "{}"), k.context)
            assertTrue(bad.content, bad.isError && bad.content.contains("HTTP 500"))
            client.close()
        }
    }

    @Test fun outlawMcpServerAnswersToolsAndNeverInventsAnAnswer() = runBlocking {
        val shown = ArrayList<String>()
        val host = object : OutlawMcpHost {
            var answer: String? = "B"
            override suspend fun askUser(question: String, choices: List<String>) = answer
            override suspend fun showCard(title: String, body: String) { shown += title }
            override fun dataBudget() = JSONObject().put("usedBytes", 10).put("budgetBytes", 100).put("onWifi", false)
            override suspend fun waitForWifi(timeoutMs: Long) = false
        }
        val s = OutlawMcpServer(host)
        val init = s.handle(JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").put("params", JSONObject()))!!
        assertEquals("outlaw", init.getJSONObject("result").getJSONObject("serverInfo").getString("name"))
        val list = s.handle(JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "tools/list"))!!
        assertEquals(4, list.getJSONObject("result").getJSONArray("tools").length())
        val ask = s.call("ask_user", JSONObject().put("question", "A or B?").put("choices", JSONArray(listOf("A", "B"))))
        assertEquals("the person answered: B", ask.content)
        host.answer = null
        assertTrue(s.call("ask_user", JSONObject().put("question", "?")).isError)
        s.call("show_card", JSONObject().put("title", "T").put("body", "b"))
        assertEquals(listOf("T"), shown)
        assertTrue(s.call("wait_for_wifi", JSONObject().put("timeout_s", 1)).isError)
        assertEquals(null, s.handle(JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized")))
        assertEquals(-32601, s.handle(JSONObject().put("jsonrpc", "2.0").put("id", 3).put("method", "sampling/createMessage"))!!.getJSONObject("error").getInt("code"))
        assertTrue(s.nativeTools().all { it.spec.access == ToolAccess.READ })
        assertFalse(s.nativeTools().first().run(k.raw("ask_user", """{"question":"x"}"""), k.context).content.isEmpty())
    }
}
