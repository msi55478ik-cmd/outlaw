package com.jarves.mh.outlaw

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.EngineEventMapping
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RetryPolicy
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.run.EngineId
import com.jarves.mh.outlaw.run.RunSpec
import com.jarves.mh.outlaw.testing.ContractProbeLoop
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolPolicy
import com.jarves.mh.outlaw.tool.ToolRegistry
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract v2 (lane HX0c, review RV-API): opaque provider state round-trips, new enum values, typed failures and
 * PARKED at the RunHost seam, usage with cache/reasoning tokens, ToolGate cancellation and bounded preview, steering,
 * per-step tool registry, sub-agent wrapping, RetryPolicy. Pure JVM, no Android, no network.
 */
class EngineContractV2Test {
    private val context = ToolContext("run-2", "p1", "demo", File("unused-host-dir"), "/root/projects/demo")
    private val readArgs = """{"path":"a.kt"}"""

    private fun input(
        mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
        steering: (suspend () -> List<String>)? = null,
    ) = RunInput("run-2", context, mode, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "k1"), "Lis a.kt", steering = steering)

    private fun loop(provider: FakeProvider, tools: ToolRegistry, port: ApprovalPort = ApprovalPort { throw AssertionError("no ask") },
                     mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER) =
        ContractProbeLoop(provider, tools, ToolGate(port, 5_000)) { mode }

    @Test fun opaqueThinkingAndCallSignatureFromStep1AreInRequest2() = runBlocking {
        val read = FakeTool("read_file", ToolAccess.READ)
        val provider = FakeProvider(listOf(
            FakeProvider.turn().thinking("je regarde").opaque("thinking", """{"signature":"sig-A"}""")
                .toolCall("c1", "read_file", readArgs, signature = "ts-1").finish(FinishReason.TOOL_USE),
            FakeProvider.turn().text("ok").finish(FinishReason.END_TURN),
        ))
        val result = loop(provider, ToolRegistry(listOf(read))).run(input()) {}
        assertEquals(RunEnd.DONE, result.end)
        val assistant = provider.requests[1].messages.filterIsInstance<ModelMessage.Assistant>().single()
        assertEquals(listOf(OpaqueBlock(ToolDialect.ANTHROPIC_MESSAGES, "thinking", """{"signature":"sig-A"}""")), assistant.opaque)
        assertEquals("ts-1", assistant.toolCalls.single().signature)
        assertEquals(readArgs, assistant.toolCalls.single().argumentsJson)
        assertEquals("the tool saw the same call", "ts-1", read.ran.single().signature)
    }

    @Test fun v2EnumValuesExistAndContextTooLongIsNotABackoffRetry() {
        val finish = FinishReason.entries.map { it.name }
        listOf("REFUSAL", "CONTENT_FILTER", "PAUSE", "OTHER").forEach { assertTrue(it, it in finish) }
        assertFalse(ProviderError(ProviderErrorKind.CONTEXT_TOO_LONG, "too long").retryable)
        assertTrue(ProviderError(ProviderErrorKind.NETWORK, "4G").retryable)
    }

    @Test fun failedWithAKindMapsToATypedStopReasonElseTheWordsClassify() = runBlocking {
        val provider = FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(ProviderErrorKind.AUTH, "clé refusée"))))
        val events = mutableListOf<EngineEvent>()
        val result = loop(provider, ToolRegistry(emptyList())).run(input()) { events += it }
        assertEquals(RunEnd.FAILED, result.end)
        assertEquals(ProviderErrorKind.AUTH, result.error)
        val failed = events.flatMap(EngineEventMapping::toRuntime).last() as RuntimeEvent.SessionFailed
        assertEquals(StopReason.AUTH, failed.kind)

        fun kindOf(k: ProviderErrorKind?) =
            (EngineEventMapping.toRuntime(EngineEvent.RunEnded("r", RunEnd.FAILED, "x", k)).single() as RuntimeEvent.SessionFailed).kind
        assertEquals(StopReason.QUOTA, kindOf(ProviderErrorKind.QUOTA))
        assertEquals(StopReason.NETWORK, kindOf(ProviderErrorKind.RATE_LIMIT))
        assertEquals(StopReason.NETWORK, kindOf(ProviderErrorKind.NETWORK))
        assertEquals(StopReason.MODEL_UNAVAILABLE, kindOf(ProviderErrorKind.MODEL_UNAVAILABLE))
        assertNull("no kind → the words classify (was UNKNOWN)", kindOf(ProviderErrorKind.SERVER))
        assertNull(kindOf(null))
    }

    @Test fun parkedIsWaitingNotCompleted() {
        val rt = EngineEventMapping.toRuntime(EngineEvent.RunEnded("r", RunEnd.PARKED, "Budget atteint"))
        assertTrue(rt.none { it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed })
        assertEquals(EngineEventMapping.PARKED_TITLE, (rt.single() as RuntimeEvent.RuntimeLog).title)
        listOf(RunEnd.DONE, RunEnd.VERIFIED, RunEnd.UNVERIFIED).forEach {
            assertTrue(EngineEventMapping.toRuntime(EngineEvent.RunEnded("r", it)).single() is RuntimeEvent.SessionCompleted)
        }
    }

    @Test fun usageCarriesCacheAndReasoningTokensIntoTheResult() = runBlocking {
        val provider = FakeProvider(listOf(
            FakeProvider.turn().toolCall("c1", "read_file", readArgs).usage(1000, 200, cachedInput = 800, cacheWrite = 150, reasoning = 50)
                .finish(FinishReason.TOOL_USE),
            FakeProvider.turn().text("ok").usage(1100, 10, cachedInput = 1000).finish(FinishReason.END_TURN),
        ))
        val events = mutableListOf<EngineEvent>()
        val result = loop(provider, ToolRegistry(listOf(FakeTool("read_file", ToolAccess.READ)))).run(input()) { events += it }
        assertEquals(UsageTotals(2100, 210, 1800, 150, 50), result.usage)
        val first = events.filterIsInstance<EngineEvent.UsageReport>().first()
        assertEquals(800L, first.cachedInputTokens)
        assertEquals(UsageTotals(1000, 200, 800, 150, 50), first.totals)
        assertEquals(UsageTotals(2, 2, 2, 2, 2), UsageTotals(1, 1, 1, 1, 1) + UsageTotals(1, 1, 1, 1, 1))
    }

    @Test fun runSpecCarriesItsStartModeSoAQueuedRunIsNeverUpgradedToAuto() {
        val spec = RunSpec("q1", EngineId.OUTLAW, "p1", "chat1", "fais-le", startMode = ProjectApprovalMode.DEMANDER, parentRunId = "parent")
        assertEquals(ProjectApprovalMode.DEMANDER, ToolPolicy.stricter(spec.startMode, ProjectApprovalMode.AUTO))
        assertNull(spec.provider)
        assertEquals("parent", spec.parentRunId)
    }

    // ---- ToolGate (review MUST 5 + missing contract tests) ----

    private val ask: suspend () -> ApprovalAsk = {
        ApprovalAsk("r", "demo", ToolCall("c", "shell", "{}"), FakeTool("shell", ToolAccess.EXEC).preview(ToolCall("c", "shell", "{}"), context))
    }

    @Test fun aCancellationRaisedByThePortWhileTheRunIsAliveIsARefusal() = runBlocking {
        val innerTimeout = ToolGate(ApprovalPort { withTimeout(10) { delay(1_000) }; ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }, 5_000)
        val r1 = innerTimeout.clear(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC, ask)
        assertEquals(RefusalReason.ERROR, (r1 as GateResult.Blocked).reason)

        val closedChannel = ToolGate(ApprovalPort { throw CancellationException("broker channel closed") }, 5_000)
        val r2 = closedChannel.clear(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC, ask)
        assertEquals(RefusalReason.ERROR, (r2 as GateResult.Blocked).reason)
    }

    @Test fun aCancellationOfTheRunItselfPropagates() = runBlocking {
        val gate = ToolGate(ApprovalPort { awaitCancellation() }, 60_000)
        val pending = async { gate.clear(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC, ask) }
        delay(50)
        pending.cancel()
        val outcome = runCatching { pending.await() }
        assertTrue("the run's cancel is not turned into a result: $outcome", outcome.exceptionOrNull() is CancellationException)
    }

    @Test fun aThrowingOrHangingPreviewIsARefusalAndTheToolNeverRuns() = runBlocking {
        val port = ApprovalPort { throw AssertionError("no card without a preview") }
        val throwing = ToolGate(port, 5_000).clear(ProjectApprovalMode.DEMANDER, ToolAccess.WRITE, { error("diff failed") })
        assertEquals(GateResult.Blocked(RefusalReason.ERROR, "diff failed"), throwing)
        val hanging = ToolGate(port, 5_000, previewTimeoutMs = 50).clear(ProjectApprovalMode.DEMANDER, ToolAccess.WRITE, { awaitCancellation() })
        assertEquals(RefusalReason.ERROR, (hanging as GateResult.Blocked).reason)
    }

    @Test fun autoRunsExecWithoutACardButNetworkStillAsksThroughTheGate() = runBlocking {
        val asks = mutableListOf<ApprovalAsk>()
        val gate = ToolGate(ApprovalPort { asks += it; ApprovalVerdict.Refused(RefusalReason.DENIED) }, 5_000)
        assertEquals(GateResult.Cleared(false, null), gate.clear(ProjectApprovalMode.AUTO, ToolAccess.EXEC, ask))
        assertTrue(asks.isEmpty())
        val net = gate.clear(ProjectApprovalMode.AUTO, ToolAccess.NETWORK, ask)
        assertEquals(1, asks.size)
        assertEquals(RefusalReason.DENIED, (net as GateResult.Blocked).reason)
    }

    // ---- SHOULD items done now ----

    @Test fun steeringTextQueuedMidRunReachesTheNextModelCall() = runBlocking {
        val queue = ArrayDeque<List<String>>(listOf(emptyList(), listOf("utilise plutôt b.kt")))
        val provider = FakeProvider(listOf(
            FakeProvider.turn().toolCall("c1", "read_file", readArgs).finish(FinishReason.TOOL_USE),
            FakeProvider.turn().text("ok").finish(FinishReason.END_TURN),
        ))
        loop(provider, ToolRegistry(listOf(FakeTool("read_file", ToolAccess.READ)))).run(input(steering = { queue.removeFirstOrNull() ?: emptyList() })) {}
        assertTrue(provider.requests[0].messages.none { it is ModelMessage.User && it.text == "utilise plutôt b.kt" })
        assertEquals(ModelMessage.User("utilise plutôt b.kt"), provider.requests[1].messages.last())
    }

    @Test fun aRegistryMayOfferDifferentToolsPerStep() = runBlocking {
        val read = FakeTool("read_file", ToolAccess.READ)
        val grep = FakeTool("grep", ToolAccess.READ)
        val perStep = object : ToolRegistry {
            var calls = 0
            override val specs: List<ToolSpec> get() = if (calls++ == 0) listOf(read.spec) else listOf(read.spec, grep.spec)
            override operator fun get(name: String): Tool? = listOf(read, grep).firstOrNull { it.spec.name == name }
        }
        val provider = FakeProvider(listOf(
            FakeProvider.turn().toolCall("c1", "read_file", readArgs).finish(FinishReason.TOOL_USE),
            FakeProvider.turn().text("ok").finish(FinishReason.END_TURN),
        ))
        loop(provider, perStep).run(input()) {}
        assertEquals(listOf("read_file"), provider.requests[0].tools.map { it.name })
        assertEquals(listOf("read_file", "grep"), provider.requests[1].tools.map { it.name })
    }

    @Test fun subAgentEventsStayUnderTheParentSession() {
        val child = listOf(
            EngineEvent.RunStarted("child"),
            EngineEvent.Text("child", "je lis"),
            EngineEvent.ToolStarted("child", ToolCall("x", "grep", "{}"), "grep foo"),
            EngineEvent.RunEnded("child", RunEnd.DONE),
            EngineEvent.RunEnded("child", RunEnd.FAILED, "boom", ProviderErrorKind.NETWORK),
        )
        val rt = child.flatMap { EngineEventMapping.toRuntime(EngineEvent.SubAgent("parent", "child", "EXPLORER", it)) }
        assertTrue(rt.all { it.sessionId == "parent" })
        assertTrue(rt.none { it is RuntimeEvent.SessionStarted || it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed })
        assertTrue(rt.none { it is RuntimeEvent.AssistantDelta })
        assertEquals("EXPLORER·grep", (rt.first() as RuntimeEvent.ToolProgress).toolName)
    }

    @Test fun retryPolicyBacksOffWithBoundedJitterAndHonoursRetryAfter() {
        val exact = RetryPolicy(jitterRatio = 0.0)
        assertEquals(2_000L, exact.delayFor(0, null))
        assertEquals(16_000L, exact.delayFor(3, null))
        assertEquals(120_000L, exact.delayFor(10, null))
        assertEquals(120_000L, exact.delayFor(0, 600_000))
        assertEquals(5_000L, exact.delayFor(4, 5_000))
        val jittered = RetryPolicy(jitterRatio = 0.2)
        val rnd = Random(42)
        repeat(50) {
            val d = jittered.delayFor(3, null, rnd)
            assertTrue("$d in [12800, 16000]", d in 12_800L..16_000L)
        }
        assertEquals("Retry-After is never jittered", 5_000L, jittered.delayFor(1, 5_000, rnd))
        assertTrue(exact.parks(ProviderError(ProviderErrorKind.QUOTA, "quota")))
        assertTrue(exact.parks(ProviderError(ProviderErrorKind.RATE_LIMIT, "429", retryAfterMs = 3_600_000)))
        assertFalse(exact.parks(ProviderError(ProviderErrorKind.RATE_LIMIT, "429", retryAfterMs = 10_000)))
        assertFalse(exact.parks(ProviderError(ProviderErrorKind.AUTH, "401")))
    }
}
