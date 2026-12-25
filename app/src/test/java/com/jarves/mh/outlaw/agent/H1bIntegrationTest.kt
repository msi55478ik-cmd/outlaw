package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.context.Vaccins
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RetryPolicy
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.testing.PassthroughContext
import com.jarves.mh.outlaw.testing.RecordingCheckpointer
import com.jarves.mh.outlaw.testing.ScriptedVerifiedGate
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.DefaultTools
import com.jarves.mh.outlaw.tool.EscalationGate
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane H1b (integration of h1 with h3/h5): per-call tool access through the REAL h3 tools (DefaultTools + RuleGuardedTool),
 * one card per call with h3's EscalationGate, the parked run's steering handed back by the bridge, and « Vaccins » fed by the loop.
 * Each test fails on fae6e72 (static tool.spec.access, double card, PARKED words truncated/not offered, no vaccin hook).
 */
class H1bIntegrationTest {
    private val tmp: File = Files.createTempDirectory("h1b").toFile()
    private val project: File = File(tmp, "proj").apply { mkdirs() }
    private val ctx = ToolContext("run-1", "p1", "proj", project, "/workspace/proj")
    @After fun tearDown() { tmp.deleteRecursively() }

    private class Port(private val answer: (ApprovalAsk) -> ApprovalVerdict) : ApprovalPort {
        val asks: MutableList<ApprovalAsk> = Collections.synchronizedList(mutableListOf())
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks += ask; return answer(ask) }
    }

    private fun allowing() = Port { ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }
    private fun denying() = Port { ApprovalVerdict.Refused(RefusalReason.DENIED, "non") }
    private fun turn() = FakeProvider.turn()
    private val exec by lazy { HostLinuxExec(File(tmp, "home").apply { mkdirs() }) }

    /** The real h3 registry (every tool wrapped by RuleGuardedTool), Claude's str_replace_editor style. */
    private fun realTools(escalation: EscalationGate? = null): ToolRegistry =
        DefaultTools.registry(DefaultTools.Config(exec, EditStyle.STR_REPLACE, escalation = escalation, web = false, rules = { PermissionRules.EMPTY }), onDemand = false)

    private class Run(val result: RunResult, val events: List<EngineEvent>)

    private suspend fun run(
        provider: FakeProvider,
        tools: ToolRegistry,
        port: ApprovalPort,
        mode: ProjectApprovalMode,
        checkpoints: RecordingCheckpointer = RecordingCheckpointer(),
        verified: ScriptedVerifiedGate? = null,
        role: AgentRole = AgentRole.MAIN,
        options: LoopOptions = LoopOptions(),
    ): Run {
        val events = Collections.synchronizedList(mutableListOf<EngineEvent>())
        val loop = OutlawAgentLoop(provider, tools, ToolGate(port, 5_000), { mode }, PassthroughContext(), checkpoints, verified,
            RetryPolicy(maxAttempts = 2, jitterRatio = 0.0), options = options.copy(sleep = {}))
        val input = RunInput("run-1", ctx, mode, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "k"), "regarde a.txt", role = role)
        return Run(loop.run(input) { events += it }, events.toList())
    }

    private val view = """{"command":"view","path":"a.txt"}"""
    private val replace = """{"command":"str_replace","path":"a.txt","old_str":"bonjour","new_str":"salut"}"""

    // Scope 1: view is READ per call — no card in « Demander », allowed in Plan, no checkpoint, does not mark the run as written.
    @Test fun strReplaceEditorViewRunsWithoutCardCheckpointOrVerifiedInPlanAndDemander() = runBlocking {
        for (mode in listOf(ProjectApprovalMode.PLAN, ProjectApprovalMode.DEMANDER)) {
            File(project, "a.txt").writeText("bonjour\n")
            val port = denying(); val cps = RecordingCheckpointer()
            val verified = ScriptedVerifiedGate(VerifyVerdict.Passed("./gradlew test", "ok"))
            val r = run(FakeProvider(listOf(
                turn().toolCall("c1", "str_replace_editor", view).finish(FinishReason.TOOL_USE),
                turn().text("Le fichier dit bonjour.").finish(FinishReason.END_TURN),
            )), realTools(), port, mode, cps, verified)
            val reply = r.result.transcript.filterIsInstance<ModelMessage.ToolReply>().single()
            assertFalse("$mode: ${reply.content}", reply.isError)
            assertTrue(mode.name, reply.content.contains("bonjour"))
            assertEquals("$mode: no card", 0, port.asks.size)
            assertTrue("$mode: no checkpoint before a read", cps.labels.isEmpty())
            assertEquals("$mode: a view never runs « Vérifié »", 0, verified.calls)
            assertTrue(r.events.none { it is EngineEvent.AwaitingApproval || it is EngineEvent.Refused })
            assertNotEquals(RunEnd.UNVERIFIED, r.result.end)
        }
    }

    // Scope 1: a per-call READ never covers a write — str_replace of the same tool asks in « Demander » and is refused in Plan.
    @Test fun strReplaceOfTheSameToolStillAsksInDemanderAndIsRefusedInPlan() = runBlocking {
        File(project, "a.txt").writeText("bonjour\n")
        val port = allowing(); val cps = RecordingCheckpointer()
        run(FakeProvider(listOf(
            turn().toolCall("c1", "str_replace_editor", replace).finish(FinishReason.TOOL_USE),
            turn().text("fait").finish(FinishReason.END_TURN),
        )), realTools(), port, ProjectApprovalMode.DEMANDER, cps)
        assertEquals(1, port.asks.size)
        assertEquals(listOf("Avant str_replace_editor"), cps.labels)
        assertEquals("salut\n", File(project, "a.txt").readText())

        File(project, "a.txt").writeText("bonjour\n")
        val plan = allowing()
        val r = run(FakeProvider(listOf(
            turn().toolCall("c1", "str_replace_editor", replace).finish(FinishReason.TOOL_USE),
            turn().text("refusé").finish(FinishReason.END_TURN),
        )), realTools(), plan, ProjectApprovalMode.PLAN)
        val reply = r.result.transcript.filterIsInstance<ModelMessage.ToolReply>().single()
        assertTrue(reply.isError && reply.content.startsWith("refused: PLAN_MODE"))
        assertEquals(0, plan.asks.size)
        assertEquals("bonjour\n", File(project, "a.txt").readText())
    }

    // Scope 1: a read-only role (explorer) may view through the editor but never resolves its write commands.
    @Test fun aReadOnlyRoleResolvesTheViewButNotTheWriteOfTheSameTool() = runBlocking {
        File(project, "a.txt").writeText("bonjour\n")
        val port = allowing()
        val r = run(FakeProvider(listOf(
            turn().toolCall("c1", "str_replace_editor", view).toolCall("c2", "str_replace_editor", replace).finish(FinishReason.TOOL_USE),
            turn().text("lu").finish(FinishReason.END_TURN),
        )), realTools(), port, ProjectApprovalMode.AUTO, role = AgentRole.EXPLORER)
        val replies = r.result.transcript.filterIsInstance<ModelMessage.ToolReply>().associateBy { it.callId }
        assertFalse(replies.getValue("c1").isError)
        assertTrue(replies.getValue("c2").isError && replies.getValue("c2").content.contains("unknown tool"))
        assertEquals("bonjour\n", File(project, "a.txt").readText())
        assertEquals(0, port.asks.size)
    }

    // Scope 2: a shell `curl` in Auto is asked ONCE (by the loop, NETWORK), not again by h3's EscalationGate inside run().
    @Test fun aNetworkShellCallInAutoGetsExactlyOneCard() = runBlocking {
        for (allow in listOf(false, true)) {
            val port = if (allow) allowing() else denying()
            val gate = ToolGate(port, 5_000)
            val command = if (allow) "curl --version > v.txt" else "curl -s https://example.com > got.txt"
            val r = run(FakeProvider(listOf(
                turn().toolCall("c1", "shell", org.json.JSONObject().put("command", command).toString()).finish(FinishReason.TOOL_USE),
                turn().text("ok").finish(FinishReason.END_TURN),
            )), realTools(EscalationGate(gate) { ProjectApprovalMode.AUTO }), port, ProjectApprovalMode.AUTO)
            assertEquals("allow=$allow: one card per call", 1, port.asks.size)
            val reply = r.result.transcript.filterIsInstance<ModelMessage.ToolReply>().single()
            if (!allow) {
                assertTrue(reply.isError && reply.content.startsWith("refused: DENIED"))
                assertFalse(File(project, "got.txt").exists())
            } else {
                assertFalse(reply.content, reply.content.startsWith("refused"))
            }
        }
    }

    // « Vaccins » (H5): the same tool error twice becomes one rule in .outlaw/vaccins.md, shown once as a note.
    @Test fun aRepeatedToolErrorBecomesAVaccinThroughTheLoop() = runBlocking {
        val failing = FakeTool("read_file", ToolAccess.READ) { ToolOutcome("error: No such file: src/Absent.kt", "Échec", isError = true) }
        val vaccins = Vaccins(threshold = 2, countsRoot = File(tmp, "counts"))
        val r = run(FakeProvider(listOf(
            turn().toolCall("c1", "read_file", """{"path":"src/Absent.kt"}""").finish(FinishReason.TOOL_USE),
            turn().toolCall("c2", "read_file", """{"path":"src/Absent.kt","x":1}""").finish(FinishReason.TOOL_USE),
            turn().text("absent").finish(FinishReason.END_TURN),
        )), ToolRegistry(listOf(failing)), allowing(), ProjectApprovalMode.DEMANDER,
            options = LoopOptions(onToolError = { c, name, error -> vaccins.recordFailure(c, name, error)?.text }))
        val notes = r.events.filterIsInstance<EngineEvent.Note>().filter { it.title == OutlawAgentLoop.VACCIN_TITLE }
        assertEquals(1, notes.size)
        assertEquals(1, vaccins.list(ctx).size)
        assertTrue(File(project, ".outlaw/vaccins.md").readText().contains("read_file"))
    }

    // Scope 3: a parked run's kept steering is handed back WHOLE as unread on the legacy bridge path (no resume before H6).
    @Test fun theBridgeHandsBackAParkedRunsKeptSteeringWhole() = runBlocking {
        val long = "utilise plutôt Ktor " + "et garde l'API publique stable ".repeat(10)
        assertTrue(long.length > 160)
        val offered = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val bridge = OutlawRuntimeBridge(
            scope = this,
            factory = { runId, _, _, _, _, controls, andon ->
                val p = FakeProvider(listOf(
                    turn().fail(ProviderError(ProviderErrorKind.NETWORK, "reset")),
                    turn().fail(ProviderError(ProviderErrorKind.QUOTA, "quota")),
                ))
                val loop = OutlawAgentLoop(p, ToolRegistry(emptyList()), ToolGate({ ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }),
                    { ProjectApprovalMode.AUTO }, PassthroughContext(), retry = RetryPolicy(maxAttempts = 3, jitterRatio = 0.0),
                    options = LoopOptions(controls = controls, andon = andon, sleep = { controls[runId]!!.steer(long) }))
                NativeRun(loop, ctx.copy(runId = runId), ProjectApprovalMode.AUTO, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "anthropic"))
            },
            answers = { _, _ -> true },
            newRunId = { "run-1" },
            onUnreadSteering = { id, text -> offered += id to text },
        )
        val got = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val done = CompletableDeferred<Unit>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect { got += it; if (it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed) done.complete(Unit) }
        }
        bridge.startSession("p1", "proj", ProjectKind.entries.first(), "salut", emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
        withTimeout(5_000) { done.await() }
        collector.cancel()
        assertEquals(StopReason.QUOTA, (got.last() as RuntimeEvent.SessionFailed).kind)
        assertEquals("handed back once", 1, offered.size)
        assertEquals("run-1", offered.single().first)
        assertTrue("whole words, not cut at 160", offered.single().second.contains(long.trim()))
        assertTrue(bridge.unreadSteering("run-1")!!.contains(long.trim()))
        assertTrue(got.any { it is RuntimeEvent.RuntimeLog && it.title == com.jarves.mh.outlaw.core.EngineEventMapping.PARKED_TITLE })
    }
}
