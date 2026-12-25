package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.AgentKind
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2e: Hermes Agent and OpenClaw behind Outlaw's ACP driver.
 *
 * FIXTURES — every session/update and session/request_permission below is written from the engines' own source, NOT
 * captured from a live run (no phone, no account): Hermes Agent v0.22.5 acp_adapter/tools.py (build_tool_title
 * « <tool>: <preview> », TOOL_KIND_MAP, start_tool_call then update_tool_call completed/failed), acp_adapter/permissions.py
 * (options allow_once / allow_session / allow_always / deny, kind execute, status pending) and acp_adapter/edit_approval.py
 * (« edit-approval-N », « Approve edit: <path> », kind edit, options allow_once / deny); OpenClaw main
 * src/acp/translator.agent-events.ts (tool_call with status in_progress at start, tool_call_update completed/failed),
 * src/acp/event-mapper.ts (formatToolTitle « <name>: key: value, … », inferToolKind) and src/acp/permission-relay.ts
 * (options allow-once / allow-always / deny).
 */
class AcpEnginesB2Test {
    private val tmp: File = Files.createTempDirectory("acp-b2").toFile()
    private val approvals = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    @After fun tearDown() { tmp.deleteRecursively() }

    private val events: MutableList<AcpTurnEvent> = Collections.synchronizedList(ArrayList())

    // ---- profiles: the flags the docs give, nothing else ----

    @Test fun bothEnginesAreAcpProfilesThatAskThroughTheBroker() {
        assertEquals(AcpEnginesB2.HERMES, AcpEngines.of(AgentKind.HERMES_AGENT))
        assertEquals(AcpEnginesB2.OPENCLAW, AcpEngines.of(AgentKind.OPENCLAW))
        for (kind in listOf(AgentKind.HERMES_AGENT, AgentKind.OPENCLAW)) {
            assertTrue(kind.isAcp)
            assertTrue(kind.asksThroughBroker)
            assertTrue("« expérimental »: not offered at first run", kind.preview && kind !in AgentKind.firstRunChoices)
            val p = AcpEngines.of(kind)!!
            assertEquals(AcpSignIn.PROVIDER_KEY, p.signIn)
            assertEquals("OPENROUTER_API_KEY", p.tokenEnv)
            assertNull("no account login in ACP mode", p.authMethodId)
            assertFalse("MCP stays off in « Demander » until proven", p.mcpWriteAsksVerified)
        }
        // beta-4 F3: the v22-gem merge added Gemini CLI as the fifth ACP profile (AcpEngines.all); this list predates it.
        assertEquals(listOf("cursor", "copilot", "hermes", "openclaw", "gemini", "codex"), AcpEngines.all.map { it.engineId })
    }

    @Test fun hermesLaunchesAcpWithYoloRemovedAndInstallsThePinnedVerifiedRelease() {
        val p = AcpEnginesB2.HERMES
        assertEquals(listOf("/usr/bin/env", "-u", "HERMES_YOLO_MODE", "/root/.hermes/hermes-agent/.hermes/bin/hermes", "acp"), p.launch)
        assertEquals("/root/.hermes", p.environment["HERMES_HOME"])
        val i = p.installCommand
        assertTrue(i.contains("https://raw.githubusercontent.com/NousResearch/hermes-agent/v0.22.5/scripts/install.sh"))
        assertTrue(i.contains("${AcpEnginesB2.HERMES_INSTALLER_SHA256}  ") && i.contains("sha256sum -c -"))
        assertTrue(i.contains("--commit ${AcpEnginesB2.HERMES_COMMIT} --non-interactive --skip-browser --skip-computer-use"))
        assertTrue("dangerous commands always ask", i.contains("config set approvals.mode manual"))
        assertTrue(i.contains("acp --check"))
        assertTrue(p.versionCommand.endsWith("hermes acp --version"))
        for (bad in listOf("--yolo", "approvals.mode off", "HERMES_YOLO_MODE=1", "activate", "dont_ask")) {
            assertFalse(bad, (p.launch.joinToString(" ") + "\n" + i).contains(bad))
        }
    }

    @Test fun openClawInstallsItsOwnCheckedNodeAndAPinnedPackageAndAsksForEveryCommand() {
        val p = AcpEnginesB2.OPENCLAW
        val i = p.installCommand
        assertTrue(i.contains("https://nodejs.org/dist/v24.22.1/node-v24.22.1-linux-"))
        assertTrue(i.contains(AcpEnginesB2.OPENCLAW_NODE_SHA256_ARM64) && i.contains(AcpEnginesB2.OPENCLAW_NODE_SHA256_X64))
        assertTrue(i.contains("sha256sum -c -"))
        assertTrue(i.contains("npm install -g --prefix") && i.contains("openclaw@2026.10.7"))
        assertTrue("the launcher lands in the install", i.contains(AcpEnginesB2.openClawLauncher))
        assertEquals(listOf("/bin/bash", "/opt/outlaw/openclaw/2026.10.7/outlaw-openclaw-acp"), p.launch)
        val l = AcpEnginesB2.openClawLauncher
        assertTrue(l.contains("onboard --non-interactive --accept-risk --skip-health --auth-choice openrouter-api-key --secret-input-mode ref"))
        assertTrue(l.contains("exec-policy set --host gateway --security allowlist --ask always --ask-fallback deny"))
        assertTrue(l.contains("gateway run --bind loopback --port 18789 --auth token"))
        assertTrue(l.contains("exec openclaw acp --url ws://127.0.0.1:18789 --token-file"))
        assertTrue("onboarding output never reaches the ACP stream", l.contains("--secret-input-mode ref >&2") && l.contains("--ask-fallback deny >&2"))
        for (bad in listOf("--security full", "--ask off", "yolo", "approve-all", "--bind lan", "--auth none", "secret-input-mode plaintext")) {
            assertFalse(bad, (i + l).contains(bad))
        }
    }

    // ---- turns replayed from the fixtures through the real driver, gate and guard ----

    private fun gate(engine: String, mode: ProjectApprovalMode, waitMs: Long = 300L) =
        AcpPermissionGate(approvals, "proj", engine, { mode }, waitMs = waitMs, pollMs = 20L)

    private fun run(profile: AcpEngineProfile, mode: ProjectApprovalMode, script: ReplayAgent.() -> Unit): Pair<AcpTurnResult, ReplayAgent> {
        val pipe = QueuePipe()
        val agent = ReplayAgent(pipe.agent, script)
        Thread { runCatching { agent.serve() } }.apply { isDaemon = true; start() }
        val result = runBlocking {
            withTimeout(30_000) {
                val runner = AcpTurnRunner(profile, pipe.client, gate(profile.engineId, mode), { mode }, { events += it })
                withContext(Dispatchers.IO) { runner.run("/workspace/proj", "lis le README puis lance les tests") }
            }
        }
        return result to agent
    }

    @Test fun hermesAutoTurnStreamsThinkingToolsAndAnswer() {
        val (result, agent) = run(AcpEnginesB2.HERMES, ProjectApprovalMode.AUTO) {
            thought("Je regarde d’abord le README.")
            toolStart("tc-0a1b2c3d4e5f", "read_file: README.md", "read", status = null, path = "README.md")
            toolEnd("tc-0a1b2c3d4e5f", "read", "completed", "# Outlaw\n12 lines")
            val answer = ask(hermesEditApproval("edit-approval-1", "app/build.gradle.kts"))
            toolStart("tc-1b2c3d4e5f60", "patch: app/build.gradle.kts", "edit", status = null, path = "app/build.gradle.kts")
            toolEnd("tc-1b2c3d4e5f60", "edit", "completed", "1 file changed")
            say("Fait : $answer")
        }
        assertTrue(result.toString(), result.completed)
        assertEquals("allow_once", agent.answers.single())
        assertTrue(events.any { it is AcpTurnEvent.Thought && it.delta.startsWith("Je regarde") })
        assertTrue(events.any { it is AcpTurnEvent.ToolStarted && it.name == "read_file: README.md" && it.detail == "README.md" })
        assertTrue(events.any { it is AcpTurnEvent.ToolFinished && it.name == "patch: app/build.gradle.kts" && !it.failed })
        assertTrue(events.filterIsInstance<AcpTurnEvent.Text>().joinToString("") { it.delta }.contains("Fait : allow_once"))
    }

    @Test fun hermesEditApprovalWithNoAnswerIsRefusedWithItsOwnDenyOption() {
        val (result, agent) = run(AcpEnginesB2.HERMES, ProjectApprovalMode.DEMANDER) {
            say(ask(hermesEditApproval("edit-approval-1", "src/Main.kt")))
        }
        assertTrue(result.completed)
        assertEquals("fail closed: Hermes' reject option", "deny", agent.answers.single())
    }

    @Test fun hermesDangerousCommandNeverGetsAllowSessionOrAllowAlways() {
        val (_, agent) = run(AcpEnginesB2.HERMES, ProjectApprovalMode.AUTO) {
            say(ask(hermesTerminalApproval("tc-2c3d4e5f6071", "rm -rf build")))
        }
        assertEquals("allow_once", agent.answers.single())
    }

    @Test fun hermesOrdinaryCommandRunUnaskedStopsTheTurnInDemander() {
        // The stated limit: Hermes does not ask before an ordinary command (security.md), so the guard stops the turn.
        val (result, _) = run(AcpEnginesB2.HERMES, ProjectApprovalMode.DEMANDER) {
            toolStart("tc-3d4e5f607182", "terminal: npm test", "execute", status = null, path = null)
            toolEnd("tc-3d4e5f607182", "execute", "completed", "{\"output\": \"ok\", \"exit_code\": 0}")
            say("never shown")
        }
        assertFalse(result.completed)
        assertEquals("terminal: npm test", result.stoppedUnasked)
        assertFalse(events.any { it is AcpTurnEvent.Text && it.delta.contains("never shown") })
    }

    @Test fun openClawToolStartingInProgressBeforeItsApprovalIsStoppedInDemander() {
        // The stated limit: OpenClaw emits tool_call status in_progress at start, before relaying the exec approval.
        val (result, _) = run(AcpEnginesB2.OPENCLAW, ProjectApprovalMode.DEMANDER) {
            toolStart("call_7f3a", "exec: command: ls -la, workdir: /workspace/proj", "execute", status = "in_progress", path = null)
            say(ask(openClawExecApproval("call_7f3a", "ls -la")))
        }
        assertFalse(result.completed)
        assertEquals("exec: command: ls -la, workdir: /workspace/proj", result.stoppedUnasked)
    }

    @Test fun openClawAutoTurnStreamsAndAllowsOnceOnly() {
        val (result, agent) = run(AcpEnginesB2.OPENCLAW, ProjectApprovalMode.AUTO) {
            thought("Listing first.")
            toolStart("call_1", "read: path: README.md", "read", status = "in_progress", path = "README.md")
            toolEnd("call_1", null, "completed", "# Outlaw")
            toolStart("call_2", "exec: command: npm test", "execute", status = "in_progress", path = null)
            val answer = ask(openClawExecApproval("call_2", "npm test"))
            toolEnd("call_2", null, "completed", "12 passing")
            say("Tests OK ($answer).")
        }
        assertTrue(result.toString(), result.completed)
        assertEquals("allow-once", agent.answers.single())
        assertTrue(events.any { it is AcpTurnEvent.ToolStarted && it.name == "exec: command: npm test" })
        assertTrue(events.any { it is AcpTurnEvent.ToolFinished && it.summary == "12 passing" })
    }

    // ---- fixture builders (shapes from the upstream files named in the class comment) ----

    private fun option(id: String, kind: String, name: String) = JSONObject().put("optionId", id).put("name", name).put("kind", kind)

    private fun hermesEditApproval(id: String, path: String) = JSONObject()
        .put("toolCall", JSONObject().put("toolCallId", id).put("title", "Approve edit: $path").put("kind", "edit")
            .put("content", JSONArray().put(JSONObject().put("type", "diff").put("path", path).put("oldText", "a").put("newText", "b"))))
        .put("options", JSONArray().put(option("allow_once", "allow_once", "Allow edit")).put(option("deny", "reject_once", "Deny")))

    private fun hermesTerminalApproval(id: String, command: String) = JSONObject()
        .put("toolCall", JSONObject().put("toolCallId", id).put("title", command).put("kind", "execute").put("status", "pending")
            .put("rawInput", JSONObject().put("command", command)))
        .put("options", JSONArray()
            .put(option("allow_once", "allow_once", "Allow once"))
            .put(option("allow_session", "allow_always", "Allow for session"))
            .put(option("allow_always", "allow_always", "Allow always"))
            .put(option("deny", "reject_once", "Deny")))

    private fun openClawExecApproval(id: String, command: String) = JSONObject()
        .put("toolCall", JSONObject().put("toolCallId", id).put("title", "exec: command: $command").put("kind", "execute")
            .put("rawInput", JSONObject().put("command", command)))
        .put("options", JSONArray()
            .put(option("allow-once", "allow_once", "Allow once"))
            .put(option("allow-always", "allow_always", "Allow always"))
            .put(option("deny", "reject_once", "Deny")))
}

/** A scripted ACP agent: answers the handshake like the engines do, then plays [script] for the prompt. */
class ReplayAgent(private val peer: FakeAcpAgent.Peer, private val script: ReplayAgent.() -> Unit) {
    private var sessionId = "sess-replay"
    private var nextId = 500
    val answers: MutableList<String> = Collections.synchronizedList(ArrayList())

    fun serve() {
        while (true) {
            val line = peer.read() ?: return
            val msg = runCatching { JSONObject(line) }.getOrNull() ?: continue
            when (msg.optString("method")) {
                "initialize" -> reply(msg, JSONObject().put("protocolVersion", 1)
                    .put("authMethods", JSONArray().put(JSONObject().put("id", "hermes-setup").put("name", "Configure Hermes provider")))
                    .put("agentCapabilities", JSONObject().put("loadSession", true)))
                "session/new" -> reply(msg, JSONObject().put("sessionId", sessionId).put("modes", JSONObject()
                    .put("currentModeId", "default")
                    .put("availableModes", JSONArray().put(JSONObject().put("id", "default")).put(JSONObject().put("id", "accept_edits")))))
                "session/prompt" -> {
                    runCatching { script() }
                    reply(msg, JSONObject().put("stopReason", "end_turn"))
                }
                else -> if (msg.has("id") && msg.has("method")) reply(msg, JSONObject())
            }
        }
    }

    fun say(t: String) = update(JSONObject().put("sessionUpdate", "agent_message_chunk").put("content", text(t)))
    fun thought(t: String) = update(JSONObject().put("sessionUpdate", "agent_thought_chunk").put("content", text(t)))

    fun toolStart(id: String, title: String, kind: String, status: String?, path: String?) {
        val u = JSONObject().put("sessionUpdate", "tool_call").put("toolCallId", id).put("title", title).put("kind", kind)
        status?.let { u.put("status", it) }
        path?.let { u.put("locations", JSONArray().put(JSONObject().put("path", it))) }
        update(u)
    }

    fun toolEnd(id: String, kind: String?, status: String, result: String) {
        val u = JSONObject().put("sessionUpdate", "tool_call_update").put("toolCallId", id).put("status", status)
            .put("content", JSONArray().put(JSONObject().put("type", "content").put("content", text(result))))
        kind?.let { u.put("kind", it) }
        update(u)
    }

    /** A session/request_permission; returns the option id the client chose (or its outcome word). */
    fun ask(params: JSONObject): String {
        val id = nextId++
        peer.write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "session/request_permission")
            .put("params", params.put("sessionId", sessionId)).toString())
        while (true) {
            val line = peer.read() ?: error("client gone")
            val m = runCatching { JSONObject(line) }.getOrNull() ?: continue
            if (m.optInt("id", -1) == id && !m.has("method")) {
                val outcome = m.optJSONObject("result")?.optJSONObject("outcome")
                val answer = if (outcome?.optString("outcome") == "selected") outcome.optString("optionId") else outcome?.optString("outcome") ?: "error"
                answers += answer
                return answer
            }
        }
    }

    private fun text(t: String) = JSONObject().put("type", "text").put("text", t)
    private fun update(u: JSONObject) = peer.write(JSONObject().put("jsonrpc", "2.0").put("method", "session/update")
        .put("params", JSONObject().put("sessionId", sessionId).put("update", u)).toString())
    private fun reply(msg: JSONObject, result: JSONObject) =
        peer.write(JSONObject().put("jsonrpc", "2.0").put("id", msg.get("id")).put("result", result).toString())
}
