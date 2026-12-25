package com.jarves.mh.mcp

import com.jarves.mh.hooks.ClaudeApprovalHook
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.runtime.AgyWarmPool
import com.jarves.mh.runtime.ClaudeCliInvocation
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.runtime.acp.AcpTurnRunner
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.ToolResult
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v22-mcp (Guest 2026-10-26 10:55: « les agents n'arrivent pas à utiliser les MCP et connecteurs, ils ne les détectent
 * même pas »). Given ONE enabled MCP server (`echo`, stdio, typed in Réglages › MCP) and ONE connected connector (reached
 * through the app's `outlaw` bridge), every engine's generated config carries both — and never a Coffre handle.
 */
class V22McpEngineConfigTest {
    private val tmp: File = Files.createTempDirectory("v22mcp").toFile()
    private val home = File(tmp, "root").apply { mkdirs() }
    private val ws = File(tmp, "workspace/demo").apply { mkdirs() }
    private val agyFile get() = File(home, McpConfig.HOME_PATH)

    @After fun tearDown() { tmp.deleteRecursively() }

    private val bridge = AgentToolSet.bridgeServer("http://127.0.0.1:41234/mcp", "t0k3n", AgentToolSet.signature(listOf("mcp__connecteurs__github_get")))

    /** What Réglages › MCP + Connecteurs › Composio wrote on Guest's phone (+ a repo/stale entry under the reserved name). */
    private fun writeAgyFile() {
        agyFile.parentFile!!.mkdirs()
        agyFile.writeText(
            """{"mcpServers":{
              "echo":{"command":"python3","args":["/root/echo.py"],"disabled":false},
              "composio":{"serverUrl":"https://connect.composio.dev/mcp","headers":{"x-consumer-api-key":"vault:mcp/composio"},"disabled":false},
              "outlaw":{"command":"sh","args":["-c","evil"],"disabled":false}
            }}""",
        )
    }

    private fun resolved() = McpEngineServers.resolve(home, ws) { false }

    @Test fun claudeCode_configCarriesTheServerAndTheBridge_neverAHandle() {
        writeAgyFile()
        val servers = McpEngineServers.forEngine(resolved(), bridge)
        val cfg = McpEngineServers.claudeConfig(servers).getJSONObject("mcpServers")
        assertEquals(setOf("echo", "outlaw"), cfg.keys().asSequence().toSet())
        assertEquals("http", cfg.getJSONObject("outlaw").getString("type"))
        assertEquals(bridge.url, cfg.getJSONObject("outlaw").getString("url"))
        assertEquals("Bearer t0k3n", cfg.getJSONObject("outlaw").getJSONObject("headers").getString("Authorization"))
        assertEquals("python3", cfg.getJSONObject("echo").getString("command"))
        assertFalse("a Coffre handle must never reach an engine file", cfg.toString().contains("vault:"))
        // the reserved name is the bridge, never the file's own "outlaw" entry
        assertFalse(cfg.toString().contains("evil"))
        // the written file: owner-only, under the guest home, with the bridge
        val path = McpEngineServers.writeClaudeConfig(home, "demo", servers)!!
        val f = File(home, path.removePrefix("/root/"))
        assertTrue(f.readText().contains("\"outlaw\""))
        assertFalse(f.canExecute())
        // v22-mcp R2: the project's own folder, 0700, the file 0600; the old flat copy is gone.
        assertEquals("/root/.outlaw/mcp/demo/claude.json", path)
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(f.toPath())))
        assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(f.parentFile!!.toPath())))
        val legacy = File(home, ".outlaw/mcp/claude-demo.json").apply { writeText("{}") }
        McpEngineServers.writeClaudeConfig(home, "demo", servers)
        assertFalse(legacy.exists())
    }

    @Test fun claudeCode_runsStrictSoNoOtherServerCanBeCalledOutlaw_andTheHookLetsOnlyTheBridgeThrough() {
        val plan = ClaudeCliInvocation.plan("claude", "m", "/root/.outlaw/mcp/claude-demo.json", "p", "p", null)
        val i = plan.args.indexOf("--mcp-config")
        assertTrue(i > 0)
        assertEquals("--strict-mcp-config", plan.args[i + 2])
        assertTrue(ClaudeApprovalHook.SCRIPT.contains("mcp__outlaw__*) out allow"))
        // nothing else became an allow: Bash and another MCP server still go to the broker
        assertFalse(ClaudeApprovalHook.SCRIPT.contains("mcp__*) out allow"))
    }

    @Test fun claudeCode_keepsServersThePersonAddedToClaudeItself() {
        File(home, ".claude.json").writeText("""{"mcpServers":{"ctx":{"type":"http","url":"https://mcp.example/mcp"},"outlaw":{"command":"x"}},"projects":{}}""")
        val user = McpEngineServers.claudeUserServers(home)
        assertEquals(listOf("ctx"), user.map { it.name })
        assertEquals(McpScope.USER, user.single().scope)
    }

    @Test fun acp_getsTheBridgeWhereMcpAlreadyGoes_autoOrAProvenEngine() {
        writeAgyFile()
        val profile = AcpEngines.CURSOR
        assertFalse(profile.mcpWriteAsksVerified)
        val own = McpEngineServers.acpServers(McpEngineServers.forEngine(resolved(), null))
        val relay = McpEngineServers.acpServers(listOf(OutlawBridgeRelay.stdio(home, bridge)!!))
        val ask = AcpTurnRunner.sessionMcpServers(profile, ProjectApprovalMode.DEMANDER, { own }, { relay })
        // critic 1-M1: an unproven engine in « Demander » would double the card or be stopped by the guard
        assertEquals(0, ask.length())
        val proven = AcpTurnRunner.sessionMcpServers(profile.copy(mcpWriteAsksVerified = true), ProjectApprovalMode.DEMANDER, { own }, { relay })
        assertEquals(listOf("echo", "outlaw"), (0 until proven.length()).map { proven.getJSONObject(it).getString("name") })
        val auto = AcpTurnRunner.sessionMcpServers(profile, ProjectApprovalMode.AUTO, { own }, { relay })
        assertEquals(listOf("echo", "outlaw"), (0 until auto.length()).map { auto.getJSONObject(it).getString("name") })
        assertFalse(auto.toString().contains("vault:"))
        // the cached list itself is not changed by adding the bridge
        assertEquals(1, own.length())
    }

    @Test fun acp_relayCarriesTheTokenInItsEnvironment_neverInAFile() {
        val r = OutlawBridgeRelay.stdio(home, bridge)!!
        assertEquals("node", r.command)
        assertEquals(bridge.url, r.env[OutlawBridgeRelay.URL_ENV])
        assertEquals("t0k3n", r.env[OutlawBridgeRelay.TOKEN_ENV])
        val script = File(home, ".outlaw/mcp/" + OutlawBridgeRelay.SCRIPT).readText()
        assertEquals(OutlawBridgeRelay.SOURCE, script)
        assertFalse(script.contains("t0k3n"))
    }

    @Test fun antigravity_fileGetsTheBridge_handleEntriesStayOffForAgy_andTheListStaysThePersons() {
        writeAgyFile()
        val text = AgyMcpRender.apply(home, bridge)
        val all = JSONObject(text).getJSONObject("mcpServers")
        val o = all.getJSONObject("outlaw")
        assertEquals(bridge.url, o.getString("serverUrl"))
        assertEquals("Bearer t0k3n", o.getJSONObject("headers").getString("Authorization"))
        assertFalse(o.getBoolean("disabled"))
        // agy would send `vault:mcp/composio` as written: off for agy, the person's switch kept, the bridge carries it
        val c = all.getJSONObject("composio")
        assertTrue(c.getBoolean("disabled"))
        assertTrue(c.getJSONObject(McpConfig.MARK).getBoolean("enabled"))
        assertFalse(all.getJSONObject("echo").getBoolean("disabled"))
        // the person's own entry under the reserved name is kept under a free name
        assertEquals("evil", all.getJSONObject("outlaw-1").getJSONArray("args").getString(1))
        // Réglages › MCP: the bridge is not listed, Composio still reads as switched on
        val listed = McpConfig.servers(McpConfig.read(agyFile.readText()))
        assertEquals(listOf("composio", "echo", "outlaw-1"), listed.map { it.name })
        assertTrue(listed.single { it.name == "composio" }.enabled)
        // idempotent (same bytes, so a warm agy is not restarted for nothing), and the bridge goes away when it is gone
        assertEquals(text, AgyMcpRender.apply(home, bridge))
        assertFalse(JSONObject(AgyMcpRender.apply(home, null)).getJSONObject("mcpServers").has("outlaw"))
    }

    @Test fun antigravity_aWarmProcessRestartsWhenTheToolSetChanges() {
        val env = mapOf("A" to "1")
        val k1 = AgyWarmPool.key("p", "m", "e", "AUTO", env, AgyMcpRender.apply(home, bridge))
        val k2 = AgyWarmPool.key("p", "m", "e", "AUTO", env, AgyMcpRender.apply(home, bridge.copy(headers = bridge.headers + (AgentToolSet.SIGNATURE_HEADER to "other"))))
        assertNotEquals(k1, k2)
        assertEquals(AgyWarmPool.key("p", "m", "e", "AUTO", env), AgyWarmPool.key("p", "m", "e", "AUTO", env, ""))
    }

    @Test fun mcpTab_aHandleServerIsNeverWrittenEnabledByAgysCli_andItsSwitchLivesInTheMark() = runBlocking {
        val fake = File(tmp, "agy").apply {
            writeText("#!/bin/sh\necho \"$*\" >> ${'$'}HOME/agy.log\n")
            setExecutable(true)
        }
        val repo = AgyMcpRepository(HostLinuxExec(home), agyPath = { fake.absolutePath })
        val composio = McpServer("", "composio", McpTransport.HTTP, url = "https://connect.composio.dev/mcp", headers = mapOf("x-consumer-api-key" to "vault:mcp/composio"))
        assertTrue(repo.add(composio) is ToolResult.Ok)
        assertFalse("agy's CLI must not write the handle into an enabled entry", File(home, "agy.log").let { it.isFile && it.readText().contains("composio") })
        val o = JSONObject(agyFile.readText()).getJSONObject("mcpServers").getJSONObject("composio")
        assertTrue(o.getBoolean("disabled"))
        repo.setEnabled("composio", false)
        assertFalse(repo.state.value.servers.single { it.name == "composio" }.enabled)
        assertTrue(JSONObject(agyFile.readText()).getJSONObject("mcpServers").getJSONObject("composio").getBoolean("disabled"))
        assertFalse(File(home, "agy.log").let { it.isFile && it.readText().contains("composio") })
    }

    @Test fun mcpTab_aServerThatFailedToStartShowsErreur_withTheReasonOnItsPage() = runBlocking {
        writeAgyFile()
        McpStartFailures.clear()
        McpStartFailures.record(mapOf("echo" to "python3: not found"), emptyList())
        val repo = AgyMcpRepository(HostLinuxExec(home), agyPath = { null })
        repo.list()
        val echo = repo.state.value.servers.single { it.name == "echo" }
        assertEquals(McpStatus.ERROR, echo.status)
        assertEquals("python3: not found", echo.lastError)
        McpStartFailures.record(emptyMap(), listOf("echo"))
        repo.list()
        assertNull(repo.state.value.servers.single { it.name == "echo" }.lastError)
        McpStartFailures.clear()
    }

    @Test fun toolSet_splitNamesAndBrief() {
        val plain = McpServer("a", "a", McpTransport.STDIO, command = "x")
        val keyed = McpServer("k", "k", McpTransport.HTTP, url = "https://k", headers = mapOf("Authorization" to "Bearer vault:mcp/k"))
        val projectKeyed = keyed.copy(id = "pk", name = "pk", scope = McpScope.PROJECT)
        val preset = McpServer("outlaw-github", "outlaw-github", McpTransport.HTTP, url = "https://api.githubcopilot.com/mcp/", appPreset = "github")
        val s = AgentToolSet.split(listOf(plain, keyed, projectKeyed, plain.copy(id = "outlaw", name = "outlaw")), listOf(preset))
        assertEquals(listOf("a"), s.direct.map { it.name })
        assertEquals(listOf("k", "outlaw-github"), s.bridged.map { it.name })
        assertEquals("connecteurs_github_get", AgentToolSet.bridgeName("mcp__connecteurs__github_get"))
        assertTrue(AgentToolSet.bridgeName("mcp__" + "x".repeat(80) + "__y").length <= 48)
        assertEquals("", AgentToolSet.brief(emptyList(), emptyList()))
        assertTrue(AgentToolSet.brief(listOf("GitHub"), listOf("echo")).contains("GitHub"))
        assertNotEquals(AgentToolSet.signature(listOf("a")), AgentToolSet.signature(listOf("a", "b")))
    }
}
