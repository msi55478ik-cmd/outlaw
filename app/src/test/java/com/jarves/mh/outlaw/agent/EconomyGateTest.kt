package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.economy.EconomyLoop
import com.jarves.mh.outlaw.economy.ToolPrune
import com.jarves.mh.outlaw.economy.TokenEconomizer
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RetryPolicy
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.PassthroughContext
import com.jarves.mh.outlaw.testing.RecordingCheckpointer
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.ApprovalKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Collections

/**
 * v24 (RV-v24 SHOULD 12): a tool TokenEconomizer hid in this project, called by name through the REAL loop and gate,
 * keeps its approvals: a hidden network tool asks in every mode (never auto-approved, Auto included), a hidden write is
 * refused in Plan; nothing of the economy is ever written into the project.
 */
class EconomyGateTest {
    private val tmp: File = Files.createTempDirectory("v24gate").toFile()
    private val project: File = File(tmp, "proj").apply { mkdirs() }
    private val state: File = File(tmp, "state")
    @After fun tearDown() { tmp.deleteRecursively() }

    private class Push : Tool {
        var runs = 0
        override val spec = ToolSpec("git_push", "push", "{}", ToolAccess.NETWORK)
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "push", "push", canAlwaysAllow = false)
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome { runs++; return ToolOutcome("pushed", "pushed") }
    }

    private class Note : Tool {
        var runs = 0
        override val spec = ToolSpec("write_note", "note", "{}", ToolAccess.WRITE)
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "n", "n")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome { runs++; return ToolOutcome("noted", "noted") }
    }

    private class Read : Tool {
        override val spec = ToolSpec("read_file", "read", "{}", ToolAccess.READ)
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "r", "r")
        override suspend fun run(call: ToolCall, context: ToolContext) = ToolOutcome("x", "x")
    }

    private class Port : ApprovalPort {
        val asks: MutableList<ApprovalAsk> = Collections.synchronizedList(mutableListOf())
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks += ask; return ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }
    }

    @Test fun aHiddenToolCalledByNameStillPassesTheGate() = runBlocking {
        val eco = TokenEconomizer(state)
        val push = Push()
        val note = Note()
        val reg = ToolRegistry(listOf(Read(), push, note))
        for (mode in listOf(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.AUTO, ProjectApprovalMode.PLAN)) {
            // Ten runs of this project offered git_push and never used it: it is hidden from the eleventh (one project per
            // mode: a push that ran once is protected for good in its project).
            val pid = "p-$mode"
            repeat(ToolPrune.EVIDENCE_RUNS) { i -> eco.open(ToolContext("w$i", pid, "proj", project, "/workspace/proj"), reg).finish(RunEnd.DONE) }
            val ctx = ToolContext("run-$mode", pid, "proj", project, "/workspace/proj")
            val session = eco.open(ctx, reg)
            assertFalse(mode.name, session.registry.specs.any { it.name == "git_push" })
            val port = Port()
            val events = Collections.synchronizedList(mutableListOf<EngineEvent>())
            val call = if (mode == ProjectApprovalMode.PLAN) "write_note" else "git_push"
            assertFalse(mode.name, session.registry.specs.any { it.name == call })
            val provider = FakeProvider(listOf(
                FakeProvider.turn().toolCall("c1", call, "{}").finish(FinishReason.TOOL_USE),
                FakeProvider.turn().text("ok").finish(FinishReason.END_TURN),
            ))
            val loop = EconomyLoop(OutlawAgentLoop(provider, session.registry, ToolGate(port, 5_000), { mode }, PassthroughContext(), RecordingCheckpointer(), null,
                RetryPolicy(maxAttempts = 2, jitterRatio = 0.0), options = LoopOptions(sleep = {})), session)
            val pushes = push.runs
            loop.run(RunInput(ctx.runId, ctx, mode, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "k"), "vas-y")) { events += it }
            if (mode == ProjectApprovalMode.PLAN) {
                // A hidden write in Plan: refused before any card, never ran.
                assertEquals("Plan: no card", 0, port.asks.size)
                assertEquals("Plan: the write did not run", 0, note.runs)
                assertTrue(events.any { it is EngineEvent.Refused })
            } else {
                // A hidden network tool: the person is asked, in Auto too (never auto-approved).
                assertEquals("$mode: the person is asked", 1, port.asks.size)
                assertTrue(events.any { it is EngineEvent.AwaitingApproval })
                assertEquals(pushes + 1, push.runs)
            }
        }
        // Nothing of the economy lives in the project.
        assertTrue(project.listFiles().orEmpty().isEmpty())
    }
}
