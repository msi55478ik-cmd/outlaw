package com.jarves.mh.outlaw

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.EngineEventMapping
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.testing.ContractProbeLoop
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.PolicyDecision
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolPolicy
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HX0 contract test (NATIVE_HARNESS.md §9): a scripted provider and a fake tool run a 2-step tool turn through the
 * approval gate; denied, error and timeout are refusals and the tool never runs; the policy table holds; the native
 * events map onto the RuntimeEvent stream the UI already renders. Pure JVM, no Android, no network.
 */
class EngineContractTest {
    private val args = """{"path":"src/Main.kt","content":"fun main() {}"}"""
    private val context = ToolContext("run-1", "p1", "demo", File("unused-host-dir"), "/root/projects/demo")

    private fun twoStepScript() = listOf(
        FakeProvider.turn().text("Je modifie le fichier.").toolCall("c1", "write_file", args, fragments = 3).finish(FinishReason.TOOL_USE),
        FakeProvider.turn().text("Fini.").finish(FinishReason.END_TURN),
    )

    private class RecordingPort(private val answer: suspend (ApprovalAsk) -> ApprovalVerdict) : ApprovalPort {
        val asks = mutableListOf<ApprovalAsk>()
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks += ask; return answer(ask) }
    }

    private class Harness(
        script: List<List<com.jarves.mh.outlaw.core.ModelEvent>>,
        val port: ApprovalPort,
        mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
        gateTimeoutMs: Long = 5_000,
        val tool: FakeTool = FakeTool("write_file", ToolAccess.WRITE, ApprovalKind.FILE_EDIT) {
            com.jarves.mh.outlaw.tool.ToolOutcome("wrote 13 bytes", "src/Main.kt", changedPaths = listOf("src/Main.kt"))
        },
    ) {
        val provider = FakeProvider(script)
        val events = mutableListOf<EngineEvent>()
        val loop = ContractProbeLoop(provider, ToolRegistry(listOf(tool)), ToolGate(port, gateTimeoutMs)) { mode }
        fun runtime(): List<RuntimeEvent> = events.flatMap(EngineEventMapping::toRuntime)
    }

    private fun input(mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER, limits: LoopLimits = LoopLimits()) =
        RunInput("run-1", context, mode, ProviderConfig(ProviderId.GEMINI, "gemini-flash", "k1"), "Crée Main.kt", limits = limits)

    @Test fun approvedTwoStepToolTurnRunsTheToolOnceAndFinishes() = runBlocking {
        val port = RecordingPort { ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }
        val h = Harness(twoStepScript(), port)
        val result = h.loop.run(input()) { h.events += it }

        assertEquals(RunEnd.DONE, result.end)
        assertEquals(2, result.steps)
        assertEquals(1, port.asks.size)
        assertEquals("the streamed argument fragments reassemble exactly", args, h.tool.ran.single().argumentsJson)
        val reply = h.provider.requests[1].messages.last() as ModelMessage.ToolReply
        assertEquals("c1", reply.callId)
        assertFalse(reply.isError)
        assertEquals(0, h.provider.remaining)

        val rt = h.runtime()
        val order = rt.map { it::class.simpleName }
        assertEquals("SessionStarted", order.first())
        assertEquals("SessionCompleted", order.last())
        val i = listOf("ToolProgress", "ToolApproved", "ToolStarted", "ToolCompleted").map(order::indexOf)
        assertTrue("approval then run, in order: $order", i.all { it >= 0 } && i == i.sorted())
        assertTrue("native asks never open the legacy in-chat card", rt.none { it is RuntimeEvent.ToolRequested })
        assertEquals("Je modifie le fichier.Fini.", rt.filterIsInstance<RuntimeEvent.AssistantDelta>().joinToString("") { it.text })
    }

    @Test fun deniedIsRefusedTheToolNeverRunsAndTheModelIsTold() = runBlocking {
        val port = RecordingPort { ApprovalVerdict.Refused(RefusalReason.DENIED) }
        val h = Harness(twoStepScript(), port)
        val result = h.loop.run(input()) { h.events += it }

        assertEquals(RunEnd.DONE, result.end)
        assertTrue(h.tool.ran.isEmpty())
        val reply = h.provider.requests[1].messages.last() as ModelMessage.ToolReply
        assertTrue(reply.isError)
        assertTrue(reply.content.startsWith("refused: DENIED"))
        val rt = h.runtime()
        assertTrue(rt.any { it is RuntimeEvent.ToolRejected })
        assertTrue(rt.none { it is RuntimeEvent.ToolApproved || it is RuntimeEvent.ToolStarted })
    }

    @Test fun portErrorAndNoAnswerAreRefusalsNeverAllows() = runBlocking {
        val throwing = Harness(twoStepScript(), ApprovalPort { error("broker dir gone") })
        throwing.loop.run(input()) { throwing.events += it }
        assertTrue(throwing.tool.ran.isEmpty())
        assertEquals("ERROR", throwing.events.filterIsInstance<EngineEvent.Refused>().single().reason)

        val silent = Harness(twoStepScript(), ApprovalPort { awaitCancellation() }, gateTimeoutMs = 50)
        silent.loop.run(input()) { silent.events += it }
        assertTrue(silent.tool.ran.isEmpty())
        assertEquals("TIMEOUT", silent.events.filterIsInstance<EngineEvent.Refused>().single().reason)
    }

    @Test fun policyTableReadRunsNetworkAlwaysAsksPlanRefusesWrites() = runBlocking {
        val modes = ProjectApprovalMode.entries
        modes.forEach { assertEquals(PolicyDecision.RunWithoutAsking, ToolPolicy.decide(it, ToolAccess.READ)) }
        modes.forEach { assertEquals("Règle de deux in $it", PolicyDecision.Ask, ToolPolicy.decide(it, ToolAccess.NETWORK)) }
        assertEquals(PolicyDecision.Ask, ToolPolicy.decide(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC))
        assertEquals(PolicyDecision.Ask, ToolPolicy.decide(ProjectApprovalMode.AUTO, ToolAccess.DESTRUCTIVE))
        assertEquals(PolicyDecision.RunWithoutAsking, ToolPolicy.decide(ProjectApprovalMode.AUTO, ToolAccess.WRITE))
        assertEquals(PolicyDecision.Refuse(RefusalReason.PLAN_MODE), ToolPolicy.decide(ProjectApprovalMode.PLAN, ToolAccess.WRITE))
        assertEquals(ProjectApprovalMode.PLAN, ToolPolicy.stricter(ProjectApprovalMode.PLAN, ProjectApprovalMode.AUTO))
        assertEquals(ProjectApprovalMode.DEMANDER, ToolPolicy.stricter(ProjectApprovalMode.AUTO, ProjectApprovalMode.DEMANDER))

        val neverCalled = ApprovalPort { throw AssertionError("must not ask") }
        val gate = ToolGate(neverCalled, 50)
        val ask: suspend () -> ApprovalAsk = { throw AssertionError("must not build a card") }
        assertEquals(GateResult.Cleared(false, null), gate.clear(ProjectApprovalMode.DEMANDER, ToolAccess.READ, ask))
        assertEquals(
            GateResult.Blocked(RefusalReason.PLAN_MODE, ""),
            gate.clear(ProjectApprovalMode.PLAN, ToolAccess.EXEC, ask),
        )
    }

    @Test fun aRunStartedInPlanStaysPlanEvenIfTheProjectIsSwitchedToAuto() = runBlocking {
        val h = Harness(twoStepScript(), ApprovalPort { ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }, mode = ProjectApprovalMode.AUTO)
        h.loop.run(input(ProjectApprovalMode.PLAN)) { h.events += it }
        assertTrue(h.tool.ran.isEmpty())
        assertEquals("PLAN_MODE", h.events.filterIsInstance<EngineEvent.Refused>().single().reason)
    }

    @Test fun stepLimitEndsTheRunAndMapsToAFailedSession() = runBlocking {
        val read = FakeTool("read_file", ToolAccess.READ)
        val loopTurn = { n: Int -> FakeProvider.turn().toolCall("r$n", "read_file", """{"path":"a"}""").finish(FinishReason.TOOL_USE) }
        val h = Harness(listOf(loopTurn(1), loopTurn(2), loopTurn(3)), ApprovalPort { throw AssertionError("read never asks") }, tool = read)
        val result = h.loop.run(input(limits = LoopLimits(maxSteps = 2))) { h.events += it }
        assertEquals(RunEnd.STEP_LIMIT, result.end)
        assertEquals(2, read.ran.size)
        assertTrue(h.runtime().last() is RuntimeEvent.SessionFailed)
    }
}
