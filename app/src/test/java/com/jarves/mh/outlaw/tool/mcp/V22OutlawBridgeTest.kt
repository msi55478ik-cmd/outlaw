package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.mcp.AgentToolSet
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalAsk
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
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * v22-mcp: the app's `outlaw` MCP server, end to end in the JVM — the SAME HTTP client the engines' configs point at
 * (McpClient over HttpChannel, as Claude/agy would connect) talks to the bridge on 127.0.0.1 with the project's token, and
 * the bridge serves one connected connector (in-app tool) and one real stdio MCP server (python3 `echo`, bridged).
 * Approvals: a read runs, a NETWORK call asks the same broker port as the native engine; « Non » = not run.
 */
class V22OutlawBridgeTest {
    private val tmp: File = Files.createTempDirectory("v22bridge").toFile()
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    @Volatile private var answer: ApprovalVerdict = ApprovalVerdict.Refused(RefusalReason.DENIED)
    @Volatile private var mode = ProjectApprovalMode.DEMANDER
    private val ran: MutableList<String> = Collections.synchronizedList(ArrayList())

    @After fun tearDown() { tmp.deleteRecursively() }

    /** A connected connector's tool, as ConnectorTools builds them (`mcp__connecteurs__<tool>`). */
    private inner class FakeConnectorTool(tool: String, access: ToolAccess, private val reply: String) : Tool {
        override val spec = ToolSpec(McpTool.wireName("connecteurs", tool), "fake $tool", """{"type":"object","properties":{"q":{"type":"string"}}}""", access)
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, spec.name, call.argumentsJson)
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            ran += spec.name
            return ToolOutcome("$reply ${JSONObject(call.argumentsJson).optString("q")} key=vault:connect/github", "ok")
        }
    }

    private fun python(): String? = listOf("/usr/bin/python3", "/usr/local/bin/python3", "/bin/python3").firstOrNull { File(it).canExecute() }

    private fun hub(bridged: BridgedServers?, echo: McpServer?): OutlawBridgeHub {
        val connectors = listOf(FakeConnectorTool("github_get", ToolAccess.READ, "repo:"), FakeConnectorTool("slack_post", ToolAccess.NETWORK, "posted:"))
        return OutlawBridgeHub(
            tools = { c -> connectors + (if (bridged != null && echo != null) bridged.tools(c, listOf(echo)) else emptyList()) },
            toolNames = { connectors.map { it.spec.name } + listOfNotNull(echo?.name) },
            port = { ApprovalPort { a: ApprovalAsk -> asked += a.call.name; answer } },
            mode = { mode },
        )
    }

    private val ctx get() = OutlawBridgeHub.contextFor("p1", "demo", File(tmp, "ws").apply { mkdirs() }, "/workspace/demo")

    /** The engine side: exactly what an engine reads from its config (URL + Authorization header). */
    private fun clientFor(entry: McpServer) = McpClient(
        AgentToolSet.BRIDGE,
        HttpChannel(entry.url, entry.headers, pin = McpDestination.pin(entry.url, allowPrivate = true)),
        requestTimeoutMs = 20_000,
    )

    @Test fun anEngineConnectsToTheBridge_listsTheConnectorAndTheServer_andCallsBoth() = runBlocking {
        val py = python()
        Assume.assumeTrue("python3 is not on this host", py != null)
        val script = File(tmp, "echo.py").apply { writeText(Pb2bEcho.PY) }
        val echo = McpServer("echo", "echo", McpTransport.STDIO, command = py!!, args = listOf("-u", script.path), scope = McpScope.USER)
        val bridged = BridgedServers(HostProcessLauncher(), File(tmp, "bridge"), vault = { null })
        val hub = hub(bridged, echo)
        try {
            val entry = hub.endpoint(ctx, BridgeTokens.CLAUDE)!!
            assertTrue(entry.url.startsWith("http://127.0.0.1:"))
            val client = clientFor(entry)
            try {
                client.connect()
                val names = client.tools().map { it.name }.toSet()
                assertEquals(setOf("connecteurs_github_get", "connecteurs_slack_post", "echo_echo"), names)
                // a read: runs without a card; the Coffre handle in its text never leaves the app as written
                val read = client.callTool("connecteurs_github_get", JSONObject().put("q", "outlaw"))
                assertFalse(read.isError)
                assertTrue(read.text, read.text.startsWith("repo: outlaw"))
                assertFalse(read.text.contains("vault:connect/github"))
                assertTrue(asked.isEmpty())
                // the bridged stdio server answers through the bridge (the built-in agent's own client is the engine here);
                // its tool is not a read, so in « Demander » it asks the same broker once, and runs on « Oui ».
                answer = ApprovalVerdict.Allowed(AllowSource.CARD_TAP)
                val e = client.callTool("echo_echo", JSONObject().put("text", "bonjour"))
                assertEquals("echo: bonjour", e.text.trim())
                assertEquals(1, asked.size)
            } finally { client.close() }
        } finally { hub.close(); bridged.closeAll() }
    }

    @Test fun aNetworkCallAsksTheSameBroker_noMeansNotRun_yesRuns_planStillAsksForNetwork() = runBlocking {
        val hub = hub(null, null)
        try {
            val client = clientFor(hub.endpoint(ctx, BridgeTokens.CLAUDE)!!)
            try {
                client.connect()
                answer = ApprovalVerdict.Refused(RefusalReason.DENIED)
                val no = client.callTool("connecteurs_slack_post", JSONObject().put("q", "hi"))
                assertTrue(no.isError)
                assertTrue(no.text.contains("refused"))
                assertEquals(listOf("mcp__connecteurs__slack_post"), asked.toList())
                assertTrue(ran.isEmpty())
                answer = ApprovalVerdict.Allowed(AllowSource.CARD_TAP)
                val yes = client.callTool("connecteurs_slack_post", JSONObject().put("q", "hi"))
                assertFalse(yes.isError)
                assertEquals(listOf("mcp__connecteurs__slack_post"), ran.toList())
                mode = ProjectApprovalMode.AUTO
                client.callTool("connecteurs_slack_post", JSONObject().put("q", "again"))
                assertEquals("NETWORK asks in Auto too (« Règle de deux »)", 3, asked.size)
            } finally { client.close() }
        } finally { hub.close() }
    }

    @Test fun withoutTheProjectsTokenTheBridgeAnswers401_andListensOnLoopbackOnly() = runBlocking {
        val hub = hub(null, null)
        try {
            val entry = hub.endpoint(ctx, BridgeTokens.CLAUDE)!!
            fun post(auth: String?): Int = (URL(entry.url).openConnection() as HttpURLConnection).run {
                requestMethod = "POST"; doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (auth != null) setRequestProperty("Authorization", auth)
                outputStream.use { it.write("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""".toByteArray()) }
                responseCode.also { disconnect() }
            }
            assertEquals(401, post(null))
            assertEquals(401, post("Bearer nope"))
            assertEquals(200, post(entry.headers["Authorization"]))
            // a second project gets its own token, and its token does not open the first project
            val other = hub.endpoint(OutlawBridgeHub.contextFor("p2", "other", File(tmp, "ws2").apply { mkdirs() }), BridgeTokens.CLAUDE)!!
            assertFalse(other.headers["Authorization"] == entry.headers["Authorization"])
            assertEquals("p2", hub.session(other.headers["Authorization"]!!.removePrefix("Bearer "))!!.context.projectId)
            // same project again: same token (a warm engine keeps working), signature header present
            assertEquals(entry.headers["Authorization"], hub.endpoint(ctx, BridgeTokens.CLAUDE)!!.headers["Authorization"])
            assertTrue(entry.headers[AgentToolSet.SIGNATURE_HEADER]!!.isNotBlank())
            assertTrue(InetAddress.getByName(URL(entry.url).host).isLoopbackAddress)
            // v22-mcp R2: one token per engine session of a project (agy's global file never holds Claude's token)…
            val agy = hub.endpoint(ctx, BridgeTokens.AGY)!!
            assertFalse(agy.headers["Authorization"] == entry.headers["Authorization"])
            assertEquals(200, post(agy.headers["Authorization"]))
            // …and a deleted project's tokens stop working at once, the other project's do not.
            hub.forget("p1")
            assertEquals(401, post(entry.headers["Authorization"]))
            assertEquals(401, post(agy.headers["Authorization"]))
            assertEquals(200, post(other.headers["Authorization"]))
        } finally { hub.close() }
    }

    companion object {
        /** The python3 stdio echo server shared with [V22ClaudeBridgeE2eTest]. */
        val ECHO_PY: String get() = Pb2bEcho.PY
    }

    private object Pb2bEcho {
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
