package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.tools.ApprovalKind
import java.util.Collections
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** H4 sub-agents (NATIVE_HARNESS §9): spawn_agent end-to-end through two real loops, with fake providers. */
class SubAgentsTest {
    private val read = FakeTool("read_file", ToolAccess.READ) { ToolOutcome("class Main", "lu") }
    private fun write() = FakeTool("write_file", ToolAccess.WRITE, ApprovalKind.FILE_EDIT) { ToolOutcome("wrote", "x", changedPaths = listOf("src/A.kt")) }

    /** A tool whose access depends on the call, like str_replace_editor: view = READ, anything else = WRITE. */
    private class Editor : com.jarves.mh.outlaw.tool.Tool, CallAccess {
        val ran = Collections.synchronizedList(mutableListOf<String>())
        override val spec = com.jarves.mh.outlaw.core.ToolSpec("str_replace_editor", "edit", """{"type":"object"}""", ToolAccess.WRITE)
        override fun accessFor(call: ToolCall) = if (call.argumentsJson.contains("\"view\"")) ToolAccess.READ else ToolAccess.WRITE
        override suspend fun preview(call: ToolCall, context: ToolContext) = com.jarves.mh.outlaw.tool.ApprovalPreview(ApprovalKind.FILE_EDIT, "edit", "x")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome { ran += call.argumentsJson; return ToolOutcome("ok", "ok") }
    }

    private fun kit(children: H4.Children, base: ToolRegistry, maxParallel: Int = 2, maxChildren: Int = 8): Triple<SubAgentHub, OutlawSubAgentRunner, ToolRegistry> {
        val hub = SubAgentHub()
        val runner = OutlawSubAgentRunner(children, maxParallel, maxChildren, toolsOf = { hub[it.runId]!!.tools })
        val tools = ToolRegistry(base.specs.mapNotNull { base[it.name] } + SpawnAgentTool(runner, hub))
        return Triple(hub, runner, tools)
    }

    @Test fun explorerChildRunsReadOnlyInPlanAndItsAnswerComesBackAsTheToolReply() = runBlocking {
        val port = H4Port()
        val w = write()
        val children = H4.Children(port, scripts = mapOf(SubAgentKind.EXPLORER to listOf(
            H4.call("e1", "read_file", """{"path":"src/Main.kt"}"""),
            H4.say("Main est dans src/Main.kt:1"),
        )))
        val (hub, _, tools) = kit(children, H4.registry(read, w))
        val parent = FakeProvider(listOf(
            H4.call("c1", "spawn_agent", """{"role":"explorer","task":"Où est Main ?"}"""),
            H4.say("Trouvé."),
        ))
        val events = Collections.synchronizedList(mutableListOf<EngineEvent>())
        val r = hub.run(H4.loop(parent, tools, port), H4.input(), tools) { events += it }

        assertEquals(RunEnd.DONE, r.end)
        // spawn_agent explorer is READ per call (CallAccess) and the loop clears each call with its own access: no card for
        // the spawn, and nothing the explorer did asked or wrote (so the parent run is DONE, not « Non vérifié »).
        assertTrue(port.asks.isEmpty())
        val (kind, names) = children.tools.single()
        assertEquals(SubAgentKind.EXPLORER, kind)
        assertEquals("read-only child: read tools only, never spawn_agent", listOf("read_file"), names)
        val reply = parent.requests.last().messages.filterIsInstance<com.jarves.mh.outlaw.core.ModelMessage.ToolReply>().single()
        assertEquals("Main est dans src/Main.kt:1", reply.content)
        val wrapped = events.filterIsInstance<EngineEvent.SubAgent>()
        assertTrue(wrapped.isNotEmpty())
        assertTrue("child events are never bare", events.none { it.runId != "run-1" })
        assertTrue(wrapped.all { it.childRunId == "run-1.sub1-explorer" && it.role == "explorer" })
        assertTrue(wrapped.any { it.event is EngineEvent.RunEnded })
        assertTrue(w.ran.isEmpty())
    }

    @Test fun workerChildWritesOnlyThroughTheSameBrokerAndARefusalMeansNothingWritten() = runBlocking {
        val port = H4Port { a -> if (a.call.name == "spawn_agent") ApprovalVerdict.Allowed(com.jarves.mh.hooks.AllowSource.CARD_TAP) else ApprovalVerdict.Refused(RefusalReason.DENIED) }
        val w = write()
        val children = H4.Children(port, scripts = mapOf(SubAgentKind.WORKER to listOf(
            H4.call("w1", "write_file", """{"path":"src/A.kt"}"""),
            H4.say("Refusé, rien écrit."),
        )))
        val (hub, _, tools) = kit(children, H4.registry(read, w))
        val parent = FakeProvider(listOf(H4.call("c1", "spawn_agent", """{"role":"worker","task":"Écris A.kt"}"""), H4.say("ok")))
        hub.run(H4.loop(parent, tools, port), H4.input(), tools) {}

        assertEquals(listOf("spawn_agent", "write_file"), port.asks.map { it.call.name })
        assertTrue("the person said no: the worker wrote nothing", w.ran.isEmpty())
        assertEquals(listOf("read_file", "write_file"), children.tools.single().second)
    }

    @Test fun workerSpawnIsRefusedInPlanWithoutAnyCard() = runBlocking {
        val port = H4Port()
        val children = H4.Children(port, ProjectApprovalMode.PLAN)
        val (hub, _, tools) = kit(children, H4.registry(read, write()))
        val parent = FakeProvider(listOf(H4.call("c1", "spawn_agent", """{"role":"worker","task":"x"}"""), H4.say("ok")))
        hub.run(H4.loop(parent, tools, port, ProjectApprovalMode.PLAN), H4.input(mode = ProjectApprovalMode.PLAN), tools) {}
        assertEquals(0, port.asks.size)
        assertTrue("no child ran", children.tools.isEmpty())
    }

    @Test fun readOnlyChildOnlyEverRunsTheReadFormOfAPerCallTool() = runBlocking {
        val editor = Editor()
        val shaped = SubAgentShapes.tools(SubAgentKind.CRITIC, H4.registry(read, write(), editor))
        assertEquals(listOf("read_file", "str_replace_editor"), shaped.specs.map { it.name })
        val t = shaped["str_replace_editor"]!!
        assertEquals(ToolAccess.READ, t.spec.access)
        val ctx = H4.ctx()
        assertFalse(t.run(ToolCall("1", "str_replace_editor", """{"command":"view","path":"a"}"""), ctx).isError)
        val create = t.run(ToolCall("2", "str_replace_editor", """{"command":"create","path":"a"}"""), ctx)
        assertTrue(create.isError)
        assertEquals(listOf("""{"command":"view","path":"a"}"""), editor.ran)
        assertEquals(ToolAccess.DESTRUCTIVE, (t as CallAccess).accessFor(ToolCall("3", "str_replace_editor", """{"command":"create"}""")))
        assertEquals(ProjectApprovalMode.PLAN, SubAgentShapes.startMode(SubAgentKind.EXPLORER, ProjectApprovalMode.AUTO))
        assertEquals(ProjectApprovalMode.DEMANDER, SubAgentShapes.startMode(SubAgentKind.WORKER, ProjectApprovalMode.DEMANDER))
    }

    @Test fun childLimitsNeverExceedTheParentsOrTheKindsBudget() {
        val l = SubAgentShapes.limits(SubAgentKind.CRITIC, com.jarves.mh.outlaw.core.LoopLimits(maxSteps = 40, maxRunMillis = 60_000))
        assertEquals(6, l.maxSteps)
        assertEquals(60_000, l.maxRunMillis)
        assertEquals(3, SubAgentShapes.limits(SubAgentKind.EXPLORER, com.jarves.mh.outlaw.core.LoopLimits(maxSteps = 3)).maxSteps)
    }

    @Test fun noGrandchildrenAndAPerRunBudget() = runBlocking {
        val port = H4Port()
        val children = H4.Children(port, scripts = mapOf(SubAgentKind.EXPLORER to listOf(H4.say("a"), H4.say("b"))))
        val (hub, runner, tools) = kit(children, H4.registry(read), maxChildren = 2)
        val input = H4.input()
        hub.register(input, tools) {}
        assertEquals(RunEnd.DONE, runner.spawnKind(input, SubAgentKind.EXPLORER, "q1", {}).end)
        assertEquals(RunEnd.DONE, runner.spawnKind(input, SubAgentKind.EXPLORER, "q2", {}).end)
        val third = runner.spawnKind(input, SubAgentKind.EXPLORER, "q3", {})
        assertEquals(RunEnd.FAILED, third.end)
        assertTrue(third.summary.startsWith("refused:"))
        val child = input.copy(runId = "run-1.sub1-explorer", parentRunId = "run-1")
        assertTrue(runner.spawnKind(child, SubAgentKind.EXPLORER, "q", {}).summary.startsWith("refused:"))
        assertEquals(2, children.tools.size)
    }

    @Test fun parallelChildrenNeverExceedTheRamSlots() = runBlocking {
        val port = H4Port()
        val children = H4.Children(port, scripts = mapOf(SubAgentKind.EXPLORER to List(4) { H4.say("r$it") }), delayMs = 50)
        val (hub, runner, tools) = kit(children, H4.registry(read), maxParallel = 2)
        val input = H4.input()
        hub.register(input, tools) {}
        coroutineScope { (1..4).map { i -> async { runner.spawnKind(input, SubAgentKind.EXPLORER, "q$i", {}) } }.awaitAll() }
        assertEquals(2, children.maxRunning)
    }

    @Test fun findingsAreParsedFromStructuredLines() {
        val f = SubAgentReports.findings("Voilà :\n- FINDING|high|a.kt:3|null\nSCORE|7\nCLAIM|REFUTED|x|y\nPASS|ok")
        assertEquals(listOf("FINDING|high|a.kt:3|null", "CLAIM|REFUTED|x|y", "PASS|ok"), f)
        assertEquals(SubAgentKind.FACT_CHECKER, SubAgentKind.fromWire(" Fact_Checker "))
        assertEquals(AgentRole.CRITIC, SubAgentKind.FACT_CHECKER.role)
        val tool = SpawnAgentTool(OutlawSubAgentRunner({ _, _, _ -> error("no") }, toolsOf = { ToolRegistry(emptyList()) }), SubAgentHub())
        assertEquals(ToolAccess.READ, tool.accessFor(ToolCall("1", "spawn_agent", """{"role":"critic","task":"x"}""")))
        assertEquals(ToolAccess.WRITE, tool.accessFor(ToolCall("1", "spawn_agent", """{"role":"worker","task":"x"}""")))
        assertEquals(ToolAccess.WRITE, tool.accessFor(ToolCall("1", "spawn_agent", """{"role":"boss"}""")))
        assertEquals(ToolAccess.WRITE, tool.spec.access)
    }
}
