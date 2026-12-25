package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.mcp.McpEngineServers
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.HostProcessLauncher
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * v22-mcp, end to end with the REAL Claude Code binary (skipped where it is not on the host): the config the app writes
 * points Claude at the running `outlaw` bridge; Claude's own init line must report the bridge connected and list one
 * connector tool and one bridged stdio server tool. No model call is needed (no API key: the init line comes first).
 */
class V22ClaudeBridgeE2eTest {
    private val tmp: File = Files.createTempDirectory("v22cc").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private class Connector : Tool {
        override val spec = ToolSpec(McpTool.wireName("connecteurs", "github_get"), "repo", """{"type":"object"}""", ToolAccess.READ)
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, spec.name, call.argumentsJson)
        override suspend fun run(call: ToolCall, context: ToolContext) = ToolOutcome("repo", "ok")
    }

    private fun claude(): File? = (listOfNotNull(System.getenv("OUTLAW_CLAUDE_BIN")) + "/tmp/rb-v22mcp/cc/x64/package/claude")
        .map(::File).firstOrNull { it.canExecute() }

    private fun python(): String? = listOf("/usr/bin/python3", "/usr/local/bin/python3", "/bin/python3").firstOrNull { File(it).canExecute() }

    @Test fun claudeCodeSeesTheBridge_withTheConnectorAndTheServer() {
        val bin = claude()
        val py = python()
        Assume.assumeTrue("Claude Code or python3 is not on this host", bin != null && py != null)
        val script = File(tmp, "echo.py").apply { writeText(V22OutlawBridgeTest.ECHO_PY) }
        val echo = McpServer("echo", "echo", McpTransport.STDIO, command = py!!, args = listOf("-u", script.path), scope = McpScope.USER)
        val bridged = BridgedServers(HostProcessLauncher(), File(tmp, "bridge"), vault = { null })
        val hub = OutlawBridgeHub(
            tools = { c -> listOf<Tool>(Connector()) + bridged.tools(c, listOf(echo)) },
            toolNames = { listOf(McpTool.wireName("connecteurs", "github_get"), "echo") },
            port = { ApprovalPort { ApprovalVerdict.Refused(RefusalReason.DENIED) } },
            mode = { ProjectApprovalMode.DEMANDER },
        )
        try {
            val entry = hub.endpoint(OutlawBridgeHub.contextFor("p1", "demo", File(tmp, "ws").apply { mkdirs() }, "/workspace/demo"), BridgeTokens.CLAUDE)!!
            val cfg = File(tmp, "mcp.json").apply { writeText(McpEngineServers.claudeConfig(listOf(entry)).toString()) }
            val home = File(tmp, "home").apply { mkdirs() }
            val pb = ProcessBuilder(bin!!.path, "-p", "hi", "--mcp-config", cfg.path, "--strict-mcp-config", "--output-format", "stream-json", "--verbose")
                .directory(home).redirectErrorStream(true)
            pb.environment().apply { remove("ANTHROPIC_API_KEY"); put("HOME", home.path) }
            val proc = pb.start()
            // critic: a Claude that hangs before its init line must not hang the suite
            Thread { runCatching { if (!proc.waitFor(60, TimeUnit.SECONDS)) proc.destroyForcibly() } }.apply { isDaemon = true }.start()
            val init = proc.inputStream.bufferedReader().useLines { lines -> lines.firstOrNull { it.contains("\"subtype\":\"init\"") } }
            proc.waitFor(30, TimeUnit.SECONDS)
            proc.destroyForcibly()
            val o = JSONObject(requireNotNull(init) { "no init line from Claude Code" })
            val servers = o.getJSONArray("mcp_servers")
            assertEquals(1, servers.length())
            assertEquals("outlaw", servers.getJSONObject(0).getString("name"))
            assertEquals("connected", servers.getJSONObject(0).getString("status"))
            val tools = (0 until o.getJSONArray("tools").length()).map { o.getJSONArray("tools").getString(it) }
            assertTrue(tools.toString(), "mcp__outlaw__connecteurs_github_get" in tools)
            assertTrue(tools.toString(), "mcp__outlaw__echo_echo" in tools)
            assertFalse("the bridge token is never in Claude's output", init.contains(entry.headers.values.first().removePrefix("Bearer ")))
        } finally { hub.close(); bridged.closeAll() }
    }
}
