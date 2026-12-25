package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.outlaw.tool.HostProcessLauncher
import com.jarves.mh.tools.impl.ExecDir
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * PB2-14 (RV-S3 S3): beside the scripted peer of [McpEndToEndFakeServerTest], one REAL stdio MCP server — a python3
 * child process on the host — driven through the real [StdioChannel.launch] + [HostProcessLauncher] + [McpClient]:
 * initialize, tools/list (readOnlyHint read), tools/call. Skipped (assume) where the host has no python3.
 */
class Pb2bRealStdioMcpTest {
    @Test fun aRealPython3StdioServer_initializes_listsAndCallsItsTool() = runBlocking {
        val py = listOf("/usr/bin/python3", "/usr/local/bin/python3", "/bin/python3").map(::File).firstOrNull { it.canExecute() }
        Assume.assumeTrue("python3 is not on this host", py != null)
        val dir = Files.createTempDirectory("pb2b-mcp").toFile()
        try {
            val script = File(dir, "server.py").apply { writeText(PY) }
            val channel = StdioChannel.launch(HostProcessLauncher(), listOf(py!!.path, "-u", script.path), ExecDir(dir, dir.path), emptyMap(), File(dir, "server.log"))
            val client = McpClient("echo", channel, requestTimeoutMs = 20_000)
            try {
                client.connect()
                val tools = client.tools()
                assertEquals(listOf("echo"), tools.map { it.name })
                assertTrue(tools.single().readOnlyHint)
                val r = client.callTool("echo", JSONObject().put("text", "bonjour"))
                assertFalse(r.isError)
                assertEquals("echo: bonjour", r.text.trim())
            } finally {
                client.close()
                channel.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private companion object {
        val PY = """
import sys, json
for line in sys.stdin:
    line = line.strip()
    if not line:
        continue
    try:
        m = json.loads(line)
    except Exception:
        continue
    if "id" not in m:
        continue
    meth = m.get("method")
    if meth == "initialize":
        res = {"protocolVersion": "2025-06-18", "capabilities": {"tools": {}}, "serverInfo": {"name": "echo", "version": "1"}}
    elif meth == "tools/list":
        res = {"tools": [{"name": "echo", "description": "echo text", "inputSchema": {"type": "object", "properties": {"text": {"type": "string"}}}, "annotations": {"readOnlyHint": True}}]}
    elif meth == "tools/call":
        res = {"content": [{"type": "text", "text": "echo: " + m["params"]["arguments"].get("text", "")}]}
    else:
        res = {}
    sys.stdout.write(json.dumps({"jsonrpc": "2.0", "id": m["id"], "result": res}) + "\n")
    sys.stdout.flush()
""".trimStart()
    }
}
