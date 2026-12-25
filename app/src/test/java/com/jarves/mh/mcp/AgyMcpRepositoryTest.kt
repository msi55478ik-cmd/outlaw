package com.jarves.mh.mcp

import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.tools.ToolResult
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** agy's MCP config, the `agy mcp` CLI path (a fake agy that records its argv) and the real handshake probes. */
class AgyMcpRepositoryTest {
    private val tmp: File = Files.createTempDirectory("l7mcp").toFile()
    private val home = File(tmp, "home").apply { mkdirs() }
    private val exec = HostLinuxExec(home)
    private val config get() = File(home, McpConfig.HOME_PATH)

    @After fun tearDown() { tmp.deleteRecursively() }

    // The shape `agy mcp add` writes (AGY_FEATURES.md §3), plus an unknown key that must survive.
    private val agyWritten = """{"mcpServers":{
        "apiserver":{"disabled":false,"headers":{"Authorization":"Bearer TOK"},"serverUrl":"https://example.com/mcp"},
        "testfs":{"disabled":true,"command":"npx","args":["-y","@modelcontextprotocol/server-filesystem","/work"],"trust":true}
        },"other":1}"""

    @Test fun parsesAgyConfigTolerantly() {
        val servers = McpConfig.servers(McpConfig.read(agyWritten))
        assertEquals(listOf("apiserver", "testfs"), servers.map { it.name })
        assertEquals(McpTransport.HTTP, servers[0].transport)
        assertEquals("https://example.com/mcp", servers[0].url)
        assertEquals("Bearer TOK", servers[0].headers["Authorization"])
        assertEquals(listOf("-y", "@modelcontextprotocol/server-filesystem", "/work"), servers[1].args)
        assertFalse(servers[1].enabled)
        assertTrue(McpConfig.servers(McpConfig.read("garbage")).isEmpty())
        assertTrue(McpConfig.servers(McpConfig.read("""{"mcpServers":{"x":3,"y":{"url":"https://y"}}}""")).single().transport == McpTransport.HTTP)
    }

    @Test fun addArgsFollowAgysFlagOrder() {
        val stdio = McpServer("gh", "gh", McpTransport.STDIO, command = "docker", args = listOf("run", "-i", "ghcr.io/github/mcp"), env = mapOf("GITHUB_TOKEN" to "x"))
        assertEquals(listOf("agy", "mcp", "add", "-e", "GITHUB_TOKEN=x", "gh", "--", "docker", "run", "-i", "ghcr.io/github/mcp"), McpConfig.addArgs("agy", stdio))
        val http = McpServer("api", "api", McpTransport.HTTP, url = "https://example.com/mcp", headers = mapOf("Authorization" to "Bearer T"))
        assertEquals(listOf("agy", "mcp", "add", "-t", "http", "-H", "Authorization: Bearer T", "api", "https://example.com/mcp"), McpConfig.addArgs("agy", http))
    }

    @Test fun fileModeCrudKeepsUnknownKeys() = runBlocking {
        config.parentFile?.mkdirs(); config.writeText(agyWritten)
        val repo = AgyMcpRepository(exec, agyPath = { null })
        assertEquals(2, repo.list().let { (it as ToolResult.Ok).value.size })
        val added = repo.add(McpServer("", "fs2", McpTransport.STDIO, command = "node", args = listOf("server.js")))
        assertTrue(added is ToolResult.Ok)
        repo.setEnabled("testfs", true)
        assertTrue(repo.state.value.servers.single { it.name == "testfs" }.enabled)
        // Rename = remove + add.
        val renamed = repo.update(McpServer("fs2", "fs3", McpTransport.STDIO, command = "node", args = listOf("s.js")))
        assertTrue(renamed is ToolResult.Ok)
        assertEquals(listOf("apiserver", "fs3", "testfs"), repo.state.value.servers.map { it.name })
        repo.remove("apiserver")
        val json = JSONObject(config.readText())
        assertEquals(1, json.getInt("other"))
        assertTrue(json.getJSONObject("mcpServers").getJSONObject("testfs").getBoolean("trust"))
        assertFalse(json.getJSONObject("mcpServers").has("apiserver"))
        // Validation: duplicate name refused before anything runs.
        val dup = repo.add(McpServer("", "fs3", McpTransport.STDIO, command = "x"))
        assertEquals(ToolErrorKind.INVALID_INPUT, (dup as ToolResult.Err).error.kind)
    }

    @Test fun cliModeRunsAgyMcpAndReadsTheFileBack() = runBlocking {
        // A fake agy: records argv and edits the config like the real one would.
        val fake = File(tmp, "agy").apply {
            writeText(
                "#!/bin/sh\necho \"$*\" >> ${'$'}HOME/agy.log\n" +
                    "if [ \"$2\" = add ]; then mkdir -p ${'$'}HOME/.gemini/config; " +
                    "printf '{\"mcpServers\":{\"fs\":{\"command\":\"npx\",\"args\":[\"-y\",\"pkg\"]}}}' > ${'$'}HOME/.gemini/config/mcp_config.json; fi\n",
            )
            setExecutable(true)
        }
        val repo = AgyMcpRepository(exec, agyPath = { fake.absolutePath })
        val r = repo.add(McpServer("", "fs", McpTransport.STDIO, command = "npx", args = listOf("-y", "pkg")))
        assertTrue(r.toString(), r is ToolResult.Ok)
        repo.setEnabled("fs", false)
        val log = File(home, "agy.log").readLines()
        assertEquals("mcp add fs -- npx -y pkg", log[0])
        assertEquals("mcp disable fs", log[1])
    }

    @Test fun stdioProbeRunsTheRealHandshake() = runBlocking {
        val server = File(tmp, "fake_mcp.py").apply {
            writeText(
                """
                import sys, json
                for line in sys.stdin:
                    m = json.loads(line)
                    if m.get("method") == "initialize":
                        print(json.dumps({"jsonrpc": "2.0", "id": m["id"], "result": {"capabilities": {}}}), flush=True)
                    elif m.get("method") == "tools/list":
                        print(json.dumps({"jsonrpc": "2.0", "id": m["id"], "result": {"tools": [{"name": "read_file"}, {"name": "write_file"}]}}), flush=True)
                """.trimIndent(),
            )
        }
        config.parentFile?.mkdirs()
        config.writeText("""{"mcpServers":{"py":{"command":"python3","args":["${server.absolutePath}"]},"nope":{"command":"no-such-mcp-cmd"}}}""")
        val repo = AgyMcpRepository(exec, agyPath = { null })
        repo.list()
        val ok = repo.test("py")
        assertTrue(ok.toString(), ok is McpTestResult.Ok)
        assertEquals(listOf("read_file", "write_file"), (ok as McpTestResult.Ok).toolNames)
        val py = repo.state.value.servers.single { it.name == "py" }
        assertEquals(McpStatus.CONNECTED, py.status)
        assertEquals(2, py.toolCount)
        val missing = repo.test("nope")
        assertEquals(ToolErrorKind.COMMAND_NOT_FOUND, (missing as McpTestResult.Failed).error.kind)
        assertEquals(McpStatus.ERROR, repo.state.value.servers.single { it.name == "nope" }.status)
    }

    @Test fun parseStdioCoversTimeoutsAndErrors() {
        val rs = "\u001eOUTLAW-STDERR\u001e"
        assertEquals(ToolErrorKind.TIMEOUT, (McpProbe.parseStdio("${rs}\u001eEXIT 0", 1) as McpTestResult.Failed).error.kind)
        assertEquals(ToolErrorKind.OTHER, (McpProbe.parseStdio("${rs}boom\n\u001eEXIT 3", 1) as McpTestResult.Failed).error.kind)
        val err = McpProbe.parseStdio("""{"jsonrpc":"2.0","id": 1,"error":{"message":"bad version"}}""" + "\n${rs}\u001eEXIT 0", 1)
        assertEquals("bad version", (err as McpTestResult.Failed).error.message)
    }

    /** A tiny HTTP/1.1 server (the unit-test classpath has no com.sun httpserver). */
    private class MiniHttp(private val handler: (path: String, headers: Map<String, String>, body: String) -> Triple<Int, Map<String, String>, String>) {
        private val socket = java.net.ServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        private val thread = Thread {
            while (!socket.isClosed) {
                val c = runCatching { socket.accept() }.getOrNull() ?: break
                c.use { conn ->
                    val input = java.io.BufferedInputStream(conn.getInputStream())
                    fun line(): String {
                        val sb = StringBuilder()
                        while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; if (b != '\r'.code) sb.append(b.toChar()) }
                        return sb.toString()
                    }
                    val path = line().split(' ').getOrElse(1) { "/" }
                    val headers = HashMap<String, String>()
                    while (true) { val h = line(); if (h.isEmpty()) break; headers[h.substringBefore(':').trim().lowercase()] = h.substringAfter(':').trim() }
                    val len = headers["content-length"]?.toIntOrNull() ?: 0
                    val body = String(ByteArray(len).also { var off = 0; while (off < len) { val n = input.read(it, off, len - off); if (n < 0) break; off += n } })
                    val (code, outHeaders, outBody) = handler(path, headers, body)
                    val bytes = outBody.toByteArray()
                    val head = StringBuilder("HTTP/1.1 $code X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n")
                    outHeaders.forEach { (k, v) -> head.append("$k: $v\r\n") }
                    head.append("\r\n")
                    conn.getOutputStream().apply { write(head.toString().toByteArray()); write(bytes); flush() }
                }
            }
        }.apply { isDaemon = true; start() }
        fun stop() { socket.close() }
    }

    @Test fun httpProbeHandlesJsonSseSessionsAndAuth() {
        var sessionSeen: String? = null
        val server = MiniHttp { path, headers, body ->
            val id = runCatching { JSONObject(body).optInt("id", -1) }.getOrDefault(-1)
            when {
                path == "/auth" -> Triple(401, emptyMap(), "")
                id < 0 -> Triple(202, emptyMap(), "")
                path == "/json" -> {
                    if (id == 2) sessionSeen = headers["mcp-session-id"]
                    val result = if (id == 1) """{"capabilities":{}}""" else """{"tools":[{"name":"search"}]}"""
                    Triple(200, mapOf("Content-Type" to "application/json", "Mcp-Session-Id" to "s-42"), """{"jsonrpc":"2.0","id":$id,"result":$result}""")
                }
                else -> {
                    val result = if (id == 1) """{"capabilities":{}}""" else """{"tools":[{"name":"a"},{"name":"b"}]}"""
                    Triple(200, mapOf("Content-Type" to "text/event-stream"), "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":$result}\n\n")
                }
            }
        }
        try {
            val base = "http://127.0.0.1:${server.port}"
            val json = McpProbe.probeHttp("$base/json", emptyMap())
            assertEquals(listOf("search"), (json as McpTestResult.Ok).toolNames)
            assertEquals("s-42", sessionSeen)
            assertEquals(listOf("a", "b"), (McpProbe.probeHttp("$base/sse", emptyMap()) as McpTestResult.Ok).toolNames)
            assertEquals(ToolErrorKind.AUTH_REQUIRED, (McpProbe.probeHttp("$base/auth", emptyMap()) as McpTestResult.Failed).error.kind)
            assertEquals(ToolErrorKind.NETWORK, (McpProbe.probeHttp("http://127.0.0.1:1/x", emptyMap(), 2_000) as McpTestResult.Failed).error.kind)
        } finally {
            server.stop()
        }
    }
}
