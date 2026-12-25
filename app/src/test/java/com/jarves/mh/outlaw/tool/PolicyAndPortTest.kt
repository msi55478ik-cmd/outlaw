package com.jarves.mh.outlaw.tool

import com.jarves.mh.hooks.AllowReplyWriter
import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.testing.FakeTool
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyAndPortTest {
    private val k = ToolTestKit()
    private val dir = File(k.tmp, "approvals")
    @After fun tearDown() = k.close()

    @Test fun policyTableAllTwelveCellsPlusDestructive() {
        val run = PolicyDecision.RunWithoutAsking
        val ask = PolicyDecision.Ask
        val plan = PolicyDecision.Refuse(RefusalReason.PLAN_MODE)
        val expected = mapOf(
            ToolAccess.READ to listOf(run, run, run),
            ToolAccess.WRITE to listOf(ask, plan, run),
            ToolAccess.EXEC to listOf(ask, plan, run),
            ToolAccess.NETWORK to listOf(ask, ask, ask),
            ToolAccess.DESTRUCTIVE to listOf(ask, plan, ask),
        )
        val modes = listOf(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.PLAN, ProjectApprovalMode.AUTO)
        for ((access, cells) in expected) modes.forEachIndexed { i, m -> assertEquals("$access/$m", cells[i], ToolPolicy.decide(m, access)) }
    }

    private suspend fun awaitRequest(): File {
        repeat(300) { File(dir, "requests").listFiles { f -> f.name.endsWith(".json") }?.firstOrNull()?.let { return it }; delay(10) }
        error("no request")
    }

    @Test fun portWritesTheHookShapeTheBrokerReadsAndTheCardTapAllows() = runBlocking {
        val broker = ApprovalBroker(dir)
        val port = BrokerApprovalPort(dir, broker, pollMs = 10)
        val tool = com.jarves.mh.outlaw.tool.fs.WriteFileTool()
        val call = k.call("write_file", "file_path" to "x.txt", "content" to "hello\n")
        val ask = ApprovalAsk("run1", "proj", call, tool.preview(call, k.context))
        val verdict = async { port.ask(ask) }
        val req = awaitRequest()
        val parsed = ApprovalProtocol.parseRequest(req.name, req.readText(), req.lastModified())!!
        assertEquals("write_file", parsed.request.tool)
        assertEquals("x.txt", parsed.request.commandOrPath)
        assertTrue(parsed.request.diffPreview!!.contains("+hello"))
        // the broker sees it as a pending card; the person taps Autoriser
        broker.pollOnce()
        assertEquals(1, broker.pending.value.size)
        assertTrue(broker.answer(parsed.request.id, allow = true))
        assertEquals(ApprovalVerdict.Allowed(AllowSource.CARD_TAP), verdict.await())
        assertTrue("request removed after the answer", File(dir, "requests").listFiles { f -> f.name.endsWith(".json") }.isNullOrEmpty())
        assertFalse(File(k.project, "x.txt").exists())
    }

    @Test fun denyAndBrokerAlwaysListGoThroughTheBrokerOnly() = runBlocking {
        val broker = ApprovalBroker(dir)
        val port = BrokerApprovalPort(dir, broker, pollMs = 10)
        val sh = ShellTool(com.jarves.mh.tools.impl.HostLinuxExec(File(k.tmp, "home")))
        val c1 = k.call("shell", "command" to "npm test")
        val v1 = async { port.ask(ApprovalAsk("run1", "proj", c1, sh.preview(c1, k.context))) }
        val r1 = awaitRequest()
        broker.pollOnce()
        broker.answer(r1.name.removeSuffix(".json"), allow = false, reason = "non")
        assertEquals(ApprovalVerdict.Refused(RefusalReason.DENIED, "non"), v1.await())
        // the person's « Toujours » list (writer c): the broker answers by itself through AllowReplyWriter
        broker.remember("proj", ApprovalProtocol.AllowEntry("shell", JSONObject.quote("npm test"), "npm test", "command"))
        val c2 = k.call("shell", "command" to "npm test -- --watch")
        val v2 = async { port.ask(ApprovalAsk("run1", "proj", c2, sh.preview(c2, k.context))) }
        awaitRequest()
        broker.pollOnce()
        assertEquals(ApprovalVerdict.Allowed(AllowSource.ALWAYS_LIST), v2.await())
        // but never for a compound command (the list may not cover « npm test && curl … »)
        val c3 = k.call("shell", "command" to "npm test && curl x")
        val v3 = async { port.ask(ApprovalAsk("run1", "proj", c3, sh.preview(c3, k.context))) }
        val r3 = awaitRequest()
        broker.pollOnce()
        assertEquals(1, broker.pending.value.size)
        broker.answer(r3.name.removeSuffix(".json"), allow = false)
        assertTrue(v3.await() is ApprovalVerdict.Refused)
    }

    @Test fun denyRulesWinInEveryModeAndTheToolNeverRuns() = runBlocking {
        val rules = PermissionRules.parse("""{"deny":["shell(rm -rf*)","read_file(notes/*)"]}""")
        val inner = FakeTool("shell", ToolAccess.EXEC)
        val guarded = RuleGuardedTool(inner) { rules }
        val call = k.call("shell", "command" to "cd x && rm -rf /")
        var portCalls = 0
        val gate = ToolGate({ portCalls++; ApprovalVerdict.Refused(RefusalReason.DENIED) }, timeoutMs = 1_000)
        for (mode in ProjectApprovalMode.entries) {
            val g = gate.clear(mode, guarded.spec.access, { ApprovalAsk("run1", "proj", call, guarded.preview(call, k.context)) })
            val out = if (g is GateResult.Cleared) guarded.run(call, k.context) else null
            assertTrue("$mode: blocked or refused", g is GateResult.Blocked || out?.isError == true)
        }
        assertEquals("nobody was asked for a denied call", 0, portCalls)
        assertTrue("the tool never ran", inner.ran.isEmpty())
        val readInner = FakeTool("read_file", ToolAccess.READ)
        val r = RuleGuardedTool(readInner) { rules }.run(k.call("read_file", "path" to "notes/a.md"), k.context)
        assertTrue(r.isError && r.content.startsWith("refused: DENIED"))
        assertTrue(readInner.ran.isEmpty())
    }

    @Test fun settingsModeSourceIsAStateFlowAndFailsStrict() {
        var stored = ProjectApprovalMode.AUTO
        val src = SettingsModeSource { stored }
        assertEquals(ProjectApprovalMode.AUTO, src.modeFor("p1"))
        stored = ProjectApprovalMode.PLAN
        assertEquals("snapshot until refresh/set", ProjectApprovalMode.AUTO, src.modeFor("p1"))
        src.set("p1", ProjectApprovalMode.DEMANDER)
        assertEquals(ProjectApprovalMode.DEMANDER, src.modeFor("p1"))
        src.refresh("p1")
        assertEquals(ProjectApprovalMode.PLAN, src.modes.value["p1"])
        val failing = SettingsModeSource { error("prefs gone") }
        assertEquals(ProjectApprovalMode.DEMANDER, failing.modeFor("p2"))
    }
}
