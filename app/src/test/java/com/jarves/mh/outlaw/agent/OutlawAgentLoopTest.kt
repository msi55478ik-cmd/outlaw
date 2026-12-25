package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.EngineEventMapping
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RetryPolicy
import com.jarves.mh.outlaw.testing.FakeModelProfiles
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.testing.PassthroughContext
import com.jarves.mh.outlaw.testing.RecordingCheckpointer
import com.jarves.mh.outlaw.testing.ScriptedGoalCheck
import com.jarves.mh.outlaw.testing.ScriptedVerifiedGate
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * H1 loop tests (NATIVE_HARNESS.md §4): scripted multi-step turns with FakeProvider/FakeTool, through the real ToolGate.
 * Pure JVM, no Android, no network, no keys.
 */
class OutlawAgentLoopTest {
    private val ctx = ToolContext("run-1", "p1", "demo", File("unused-host-dir"), "/root/projects/demo")
    private val readArgs = """{"path":"src/Main.kt"}"""
    private val writeArgs = """{"path":"src/Main.kt","content":"fun main() {}"}"""

    private class Port(private val answer: suspend (ApprovalAsk) -> ApprovalVerdict) : ApprovalPort {
        val asks: MutableList<ApprovalAsk> = Collections.synchronizedList(mutableListOf())
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks += ask; return answer(ask) }
    }

    private val allow = Port { ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }

    private fun readTool(name: String = "read_file") = FakeTool(name, ToolAccess.READ) { ToolOutcome("contenu de ${it.argumentsJson}", "lu") }
    private fun writeTool() = FakeTool("write_file", ToolAccess.WRITE, ApprovalKind.FILE_EDIT) {
        ToolOutcome("wrote", "src/Main.kt", changedPaths = listOf("src/Main.kt"))
    }

    private class H(
        val provider: ModelProvider,
        tools: List<Tool>,
        port: ApprovalPort,
        liveMode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
        gateTimeoutMs: Long = 5_000,
        val context: PassthroughContext = PassthroughContext(),
        val checkpoints: RecordingCheckpointer = RecordingCheckpointer(),
        verified: VerifiedGate? = null,
        options: LoopOptions = LoopOptions(),
    ) {
        val sleeps = mutableListOf<Long>()
        val events: MutableList<EngineEvent> = Collections.synchronizedList(mutableListOf())
        val loop = OutlawAgentLoop(
            provider, ToolRegistry(tools), ToolGate(port, gateTimeoutMs), { liveMode }, context, checkpoints, verified,
            RetryPolicy(maxAttempts = 3, jitterRatio = 0.0), options = options.copy(sleep = { sleeps += it }),
        )
        fun runtime(): List<RuntimeEvent> = events.toList().flatMap(EngineEventMapping::toRuntime)
        inline fun <reified T : EngineEvent> of(): List<T> = events.toList().filterIsInstance<T>()
    }

    private fun input(mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER, limits: LoopLimits = LoopLimits(), role: AgentRole = AgentRole.MAIN, prompt: String = "Crée Main.kt") =
        RunInput("run-1", ctx, mode, ProviderConfig(ProviderId.GEMINI, "gemini-flash", "k1"), prompt, limits = limits, role = role)

    private fun turn() = FakeProvider.turn()

    @Test fun scriptedMultiStepTurnReadsWritesVerifiesAndEndsVerified() = runBlocking {
        val read = readTool(); val write = writeTool()
        val provider = FakeProvider(listOf(
            turn().thinking("je regarde").toolCall("c1", "read_file", readArgs).finish(FinishReason.TOOL_USE),
            turn().text("J'écris.").toolCall("c2", "write_file", writeArgs, fragments = 4).usage(100, 20).finish(FinishReason.TOOL_USE),
            turn().text("Fini.").finish(FinishReason.END_TURN),
        ))
        val gate = ScriptedVerifiedGate(VerifyVerdict.Passed("./gradlew test", "12 tests OK"))
        val h = H(provider, listOf(read, write), allow, verified = gate)
        val r = h.loop.run(input()) { h.events += it }

        assertEquals(RunEnd.VERIFIED, r.end)
        assertEquals(3, r.steps)
        assertEquals("only the write asked", 1, allow.asks.size)
        assertEquals(writeArgs, write.ran.single().argumentsJson)
        assertEquals(listOf("Avant write_file"), h.checkpoints.labels)
        assertEquals(1, gate.calls)
        val replies = r.transcript.filterIsInstance<ModelMessage.ToolReply>()
        assertEquals(listOf("c1", "c2"), replies.map { it.callId })
        assertTrue(replies.none { it.isError })
        assertEquals(listOf("src/Main.kt"), h.of<EngineEvent.FilesChanged>().single().paths)
        assertEquals(100L, h.of<EngineEvent.UsageReport>().single().inputTokens)
        val rt = h.runtime().map { it::class.simpleName }
        assertEquals("SessionStarted", rt.first()); assertEquals("SessionCompleted", rt.last())
        assertTrue(h.runtime().none { it is RuntimeEvent.ToolRequested })
        assertTrue(rt.contains("ThinkingDelta"))
    }

    @Test fun writeWithoutAnyCheckEndsUnverifiedNeverDone() = runBlocking {
        val provider = FakeProvider(listOf(
            turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("ok").finish(FinishReason.END_TURN),
        ))
        val h = H(provider, listOf(writeTool()), allow)
        assertEquals(RunEnd.UNVERIFIED, h.loop.run(input()) { h.events += it }.end)
        val h2 = H(FakeProvider(listOf(
            turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("ok").finish(FinishReason.END_TURN),
        )), listOf(writeTool()), allow, verified = ScriptedVerifiedGate(VerifyVerdict.NoCheck))
        val r2 = h2.loop.run(input()) { h2.events += it }
        assertEquals(RunEnd.UNVERIFIED, r2.end)
        assertTrue(r2.detail.contains("aucune commande"))
    }

    @Test fun deniedIsRefusedTheToolNeverRunsAndTheLoopContinues() = runBlocking {
        val write = writeTool()
        val port = Port { ApprovalVerdict.Refused(RefusalReason.DENIED) }
        val provider = FakeProvider(listOf(
            turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("D'accord, je n'écris pas.").finish(FinishReason.END_TURN),
        ))
        val h = H(provider, listOf(write), port)
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.DONE, r.end)
        assertTrue(write.ran.isEmpty())
        val reply = provider.requests[1].messages.last() as ModelMessage.ToolReply
        assertTrue(reply.isError)
        assertTrue(reply.content, reply.content.startsWith("refused: DENIED") && "did not happen" in reply.content)
        assertTrue(h.runtime().any { it is RuntimeEvent.ToolRejected })
        assertTrue("no checkpoint for a refused call", h.checkpoints.labels.isEmpty())
    }

    @Test fun approvalTimeoutAndPortErrorAreRefusals() = runBlocking {
        for (port in listOf(Port { awaitCancellation() }, Port { error("broker down") })) {
            val write = writeTool()
            val provider = FakeProvider(listOf(
                turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
                turn().text("ok").finish(FinishReason.END_TURN),
            ))
            val h = H(provider, listOf(write), port, gateTimeoutMs = 50)
            val r = h.loop.run(input()) { h.events += it }
            assertEquals(RunEnd.DONE, r.end)
            assertTrue(write.ran.isEmpty())
            val reply = r.transcript.filterIsInstance<ModelMessage.ToolReply>().single()
            assertTrue(reply.content, reply.isError && (reply.content.startsWith("refused: TIMEOUT") || reply.content.startsWith("refused: ERROR")))
        }
    }

    @Test fun planModeRefusesWritesWithoutAskingAndLiveModeNeverLoosens() = runBlocking {
        val port = Port { ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }
        val write = writeTool()
        val h = H(FakeProvider(listOf(
            turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("plan").finish(FinishReason.END_TURN),
        )), listOf(write), port, liveMode = ProjectApprovalMode.AUTO)
        val r = h.loop.run(input(mode = ProjectApprovalMode.PLAN)) { h.events += it }
        assertTrue(write.ran.isEmpty()); assertTrue(port.asks.isEmpty())
        assertTrue(r.transcript.filterIsInstance<ModelMessage.ToolReply>().single().content.startsWith("refused: PLAN_MODE"))

        // Started in Auto, the project switched to Demander mid-run: the write must ask.
        val port2 = Port { ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }
        val h2 = H(FakeProvider(listOf(
            turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("ok").finish(FinishReason.END_TURN),
        )), listOf(writeTool()), port2, liveMode = ProjectApprovalMode.DEMANDER)
        h2.loop.run(input(mode = ProjectApprovalMode.AUTO)) { h2.events += it }
        assertEquals(1, port2.asks.size)
    }

    @Test fun unknownToolAndTooManyCallsAreAnsweredNeverExecuted() = runBlocking {
        val read = readTool()
        val t = turn().toolCall("x", "rm_rf", "{}")
        repeat(3) { t.toolCall("r$it", "read_file", """{"path":"f$it"}""") }
        val h = H(FakeProvider(listOf(t.finish(FinishReason.TOOL_USE), turn().text("ok").finish(FinishReason.END_TURN))),
            listOf(read), allow)
        val r = h.loop.run(input(limits = LoopLimits(maxToolCallsPerStep = 3))) { h.events += it }
        val replies = r.transcript.filterIsInstance<ModelMessage.ToolReply>()
        assertEquals(listOf("x", "r0", "r1", "r2"), replies.map { it.callId })
        assertTrue(replies[0].content.startsWith("error: unknown tool"))
        assertTrue(replies[3].content.startsWith("skipped: too many calls"))
        assertEquals(2, read.ran.size)
    }

    @Test fun parallelReadCallsRunTogetherOnlyWhenTheProfileAllows() = runBlocking {
        for (parallel in listOf(true, false)) {
            val gateA = CompletableDeferred<Unit>(); val gateB = CompletableDeferred<Unit>()
            val order = Collections.synchronizedList(mutableListOf<String>())
            fun barrier(name: String, mine: CompletableDeferred<Unit>, other: CompletableDeferred<Unit>) = object : Tool {
                override val spec = ToolSpec(name, name, "{}", ToolAccess.READ)
                override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, name, name)
                override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
                    order += "start $name"; mine.complete(Unit)
                    if (parallel) other.await()
                    order += "end $name"
                    return ToolOutcome("ok $name", name)
                }
            }
            val provider = FakeProvider(listOf(
                turn().toolCall("a", "grep", "{}").toolCall("b", "glob", "{}").finish(FinishReason.TOOL_USE),
                turn().text("ok").finish(FinishReason.END_TURN),
            ))
            val profiles = FakeModelProfiles(listOf(FakeModelProfiles.profile("gem", ProviderId.GEMINI, listOf(""), parallel = parallel)))
            val h = H(provider, listOf(barrier("grep", gateA, gateB), barrier("glob", gateB, gateA)), allow, options = LoopOptions(profiles = profiles))
            val r = withTimeout(5_000) { h.loop.run(input()) { h.events += it } }
            assertEquals(RunEnd.DONE, r.end)
            assertEquals("replies keep call order", listOf("a", "b"), r.transcript.filterIsInstance<ModelMessage.ToolReply>().map { it.callId })
            if (!parallel) assertEquals(listOf("start grep", "end grep", "start glob", "end glob"), order)
            else assertEquals(setOf("start grep", "start glob"), order.take(2).toSet())
        }
    }

    @Test fun cancelMidStreamEndsCancelledAndMapsToUserStop() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val hanging = object : ModelProvider {
            override val config = ProviderConfig(ProviderId.GEMINI, "gemini-flash", "k1")
            override fun stream(request: ModelRequest): Flow<ModelEvent> = flow {
                emit(ModelEvent.TextDelta("Je commen"))
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val h = H(hanging, listOf(readTool()), allow)
        var result: RunResult? = null
        val job = launch { result = h.loop.run(input()) { h.events += it } }
        started.await()
        job.cancel(); job.join()
        assertEquals(RunEnd.CANCELLED, result?.end)
        val failed = h.runtime().last() as RuntimeEvent.SessionFailed
        assertEquals(StopReason.USER, failed.kind)
    }

    @Test fun cancelDuringAToolAnswersTheCallSoTheTranscriptStaysValid() = runBlocking {
        val running = CompletableDeferred<Unit>()
        val slow = object : Tool {
            override val spec = ToolSpec("shell", "shell", "{}", ToolAccess.EXEC)
            override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.COMMAND, "sh", "sleep")
            override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome { running.complete(Unit); awaitCancellation() }
        }
        val h = H(FakeProvider(listOf(turn().toolCall("s1", "shell", """{"command":"sleep 99"}""").finish(FinishReason.TOOL_USE))), listOf(slow), allow)
        var result: RunResult? = null
        val job = launch { result = h.loop.run(input()) { h.events += it } }
        running.await(); job.cancel(); job.join()
        val r = assertNotNullResult(result)
        assertEquals(RunEnd.CANCELLED, r.end)
        val reply = r.transcript.last() as ModelMessage.ToolReply
        assertEquals("s1", reply.callId); assertTrue(reply.isError)
    }

    private fun assertNotNullResult(r: RunResult?): RunResult { assertNotNull(r); return r!! }

    @Test fun stepLimitLandsWithAToolLessSummaryThenEndsStepLimit() = runBlocking {
        val provider = FakeProvider(List(2) { i -> turn().toolCall("c$i", "read_file", """{"path":"f$i"}""").finish(FinishReason.TOOL_USE) } +
            listOf(turn().text("Fait : lecture. Pas fait : écriture. Suite : écrire Main.kt.").finish(FinishReason.END_TURN)))
        val h = H(provider, listOf(readTool()), allow)
        val r = h.loop.run(input(limits = LoopLimits(maxSteps = 2))) { h.events += it }
        assertEquals(RunEnd.STEP_LIMIT, r.end); assertEquals(3, r.steps); assertEquals(0, provider.remaining)
        assertTrue("the landing call keeps the tool specs (Anthropic needs them beside tool blocks)", provider.requests[2].tools.isNotEmpty())
        assertTrue((provider.requests[2].messages.last() as ModelMessage.User).text.contains("Do not call tools"))
        assertTrue((r.transcript.last() as ModelMessage.Assistant).text.startsWith("Fait"))
        assertEquals(StopReason.TIME_LIMIT, (h.runtime().last() as RuntimeEvent.SessionFailed).kind)
        // Without the landing: a hard stop after exactly maxSteps calls.
        val p2 = FakeProvider(List(2) { i -> turn().toolCall("c$i", "read_file", """{"path":"f$i"}""").finish(FinishReason.TOOL_USE) })
        val h2 = H(p2, listOf(readTool()), allow, options = LoopOptions(landOnStepLimit = false))
        assertEquals(2, h2.loop.run(input(limits = LoopLimits(maxSteps = 2))) { h2.events += it }.steps)
    }

    @Test fun anEmptyAnswerIsAskedAgainOnce() = runBlocking {
        val p = FakeProvider(listOf(turn().finish(FinishReason.END_TURN), turn().text("Bonjour").finish(FinishReason.END_TURN)))
        val h = H(p, listOf(readTool()), allow)
        val r = h.loop.run(input(prompt = "salut")) { h.events += it }
        assertEquals(RunEnd.DONE, r.end); assertEquals(0, p.remaining)
        assertEquals("Bonjour", (r.transcript.last() as ModelMessage.Assistant).text)
    }

    @Test fun steeringIsAppliedAtTheNextToolBoundaryWithoutStoppingTheRun() = runBlocking {
        val controls = RunControls()
        val read = FakeTool("read_file", ToolAccess.READ) {
            controls["run-1"]!!.steer("utilise plutôt Kotlin")   // the person types while the tool runs
            ToolOutcome("contenu", "lu")
        }
        val provider = FakeProvider(listOf(
            turn().toolCall("c1", "read_file", readArgs).finish(FinishReason.TOOL_USE),
            turn().text("Compris, en Kotlin.").finish(FinishReason.END_TURN),
        ))
        val h = H(provider, listOf(read), allow, options = LoopOptions(controls = controls))
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.DONE, r.end)
        val second = provider.requests[1].messages
        assertTrue("tool reply first, then the steer", second[second.size - 2] is ModelMessage.ToolReply)
        val steer = second.last() as ModelMessage.User
        assertTrue(steer.text.contains("utilise plutôt Kotlin"))
        assertTrue(h.of<EngineEvent.Note>().any { it.title == "Message pris en compte" })
        assertEquals("controls are released at the end", null, controls["run-1"])
    }

    @Test fun softStopAndAndonEndCancelledAtTheBoundaryAfterTheCurrentTool() = runBlocking {
        for (useAndon in listOf(false, true)) {
            val controls = RunControls(); val andon = Andon()
            val read = FakeTool("read_file", ToolAccess.READ) {
                if (useAndon) andon.pull() else controls["run-1"]!!.requestStop()
                ToolOutcome("contenu", "lu")
            }
            val t = turn().toolCall("c1", "read_file", readArgs).toolCall("c2", "read_file", """{"path":"b"}""")
            val h = H(FakeProvider(listOf(t.finish(FinishReason.TOOL_USE))), listOf(read), allow,
                options = LoopOptions(controls = controls, andon = andon, profiles = FakeModelProfiles(listOf(FakeModelProfiles.profile("g", ProviderId.GEMINI, listOf(""), parallel = false)))))
            val r = h.loop.run(input()) { h.events += it }
            assertEquals(RunEnd.CANCELLED, r.end)
            assertEquals("the current tool finished, the next one never ran", 1, read.ran.size)
            val replies = r.transcript.filterIsInstance<ModelMessage.ToolReply>()
            assertEquals(listOf("c1", "c2"), replies.map { it.callId })
            assertTrue(replies[1].content.startsWith("skipped: the run was stopped"))
            if (useAndon) assertTrue(r.detail.contains("Arrêt d’urgence"))
        }
    }

    @Test fun goalModeKeepsGoingUntilTheCheckPassesThenStops() = runBlocking {
        val provider = FakeProvider(listOf(
            turn().text("J'ai fini ?").finish(FinishReason.END_TURN),
            turn().text("Maintenant oui.").finish(FinishReason.END_TURN),
        ))
        val check = ScriptedGoalCheck(GoalVerdict.NotMet("2 tests échouent"), GoalVerdict.Met("12/12 tests OK"))
        val h = H(provider, listOf(readTool()), allow, options = LoopOptions(goalFor = { GoalSpec("les tests passent", 3) }, goalCheck = check))
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.VERIFIED, r.end)
        assertEquals(2, check.calls); assertEquals(2, r.steps)
        assertTrue((provider.requests[0].messages.first() as ModelMessage.User).text.contains("[Objectif] les tests passent"))
        assertTrue((provider.requests[1].messages.last() as ModelMessage.User).text.contains("2 tests échouent"))
    }

    @Test fun goalModeEndsUnverifiedWhenItsBudgetEnds() = runBlocking {
        val provider = FakeProvider(List(3) { turn().text("essai").finish(FinishReason.END_TURN) })
        val check = ScriptedGoalCheck(GoalVerdict.NotMet("toujours rouge"))
        val h = H(provider, listOf(readTool()), allow, options = LoopOptions(goalFor = { GoalSpec("vert", maxRounds = 2) }, goalCheck = check))
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.UNVERIFIED, r.end); assertEquals(3, r.steps); assertEquals(0, provider.remaining)
        assertTrue(r.detail.contains("Objectif non prouvé"))
    }

    @Test fun failedVerificationGetsBoundedFixRounds() = runBlocking {
        val fail = VerifyVerdict.Failed("./gradlew test", "FAILED MainTest")
        // Fixed on the first round.
        val g1 = ScriptedVerifiedGate(fail, VerifyVerdict.Passed("./gradlew test", "OK"))
        val p1 = FakeProvider(listOf(
            turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("fait").finish(FinishReason.END_TURN),
            turn().text("corrigé").finish(FinishReason.END_TURN),
        ))
        val h1 = H(p1, listOf(writeTool()), allow, verified = g1)
        assertEquals(RunEnd.VERIFIED, h1.loop.run(input()) { h1.events += it }.end)
        assertTrue((p1.requests[2].messages.last() as ModelMessage.User).text.contains("FAILED MainTest"))
        // Never fixed: 2 rounds then UNVERIFIED.
        val g2 = ScriptedVerifiedGate(fail)
        val p2 = FakeProvider(listOf(turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE)) + List(3) { turn().text("x").finish(FinishReason.END_TURN) })
        val h2 = H(p2, listOf(writeTool()), allow, verified = g2)
        val r2 = h2.loop.run(input()) { h2.events += it }
        assertEquals(RunEnd.UNVERIFIED, r2.end); assertEquals(3, g2.calls); assertEquals(0, p2.remaining)
    }

    @Test fun retryableFailureIsRetriedWithBackoffAndAuthFailsTyped() = runBlocking {
        val p = FakeProvider(listOf(
            turn().text("Je com").fail(ProviderError(ProviderErrorKind.NETWORK, "reset")),
            turn().fail(ProviderError(ProviderErrorKind.RATE_LIMIT, "429", retryAfterMs = 7_000)),
            turn().text("Bonjour").finish(FinishReason.END_TURN),
        ))
        val h = H(p, listOf(readTool()), allow)
        val r = h.loop.run(input(prompt = "salut")) { h.events += it }
        assertEquals(RunEnd.DONE, r.end); assertEquals(1, r.steps)
        assertEquals(listOf(2_000L, 7_000L), h.sleeps)
        assertEquals("Bonjour", (r.transcript.last() as ModelMessage.Assistant).text)
        assertEquals(2, h.of<EngineEvent.Note>().count { it.title.startsWith("Réseau perdu") })

        val pa = FakeProvider(listOf(turn().fail(ProviderError(ProviderErrorKind.AUTH, "bad key"))))
        val ha = H(pa, listOf(readTool()), allow)
        val ra = ha.loop.run(input()) { ha.events += it }
        assertEquals(RunEnd.FAILED, ra.end); assertTrue(ra.detail.startsWith("AUTH:")); assertTrue(ha.sleeps.isEmpty())
        assertEquals(ProviderErrorKind.AUTH, ra.error)
        assertEquals(StopReason.AUTH, (ha.runtime().last() as RuntimeEvent.SessionFailed).kind)

        val pn = FakeProvider(List(3) { turn().fail(ProviderError(ProviderErrorKind.SERVER, "503")) })
        val hn = H(pn, listOf(readTool()), allow)
        val rn = hn.loop.run(input()) { hn.events += it }
        assertEquals(RunEnd.FAILED, rn.end); assertEquals("3 attempts in all", 2, hn.sleeps.size)
    }

    @Test fun providerExceptionAndTruncatedStreamAreNetworkFailuresNeverThrows() = runBlocking {
        var calls = 0
        val flaky = object : ModelProvider {
            override val config = ProviderConfig(ProviderId.GEMINI, "gemini-flash", "k1")
            override fun stream(request: ModelRequest): Flow<ModelEvent> = flow {
                calls++
                when (calls) {
                    1 -> throw java.io.IOException("socket closed")
                    2 -> emit(ModelEvent.TextDelta("sans fin"))
                    else -> { emit(ModelEvent.TextDelta("ok")); emit(ModelEvent.Finished(FinishReason.END_TURN)) }
                }
            }
        }
        val h = H(flaky, listOf(readTool()), allow)
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.DONE, r.end); assertEquals(3, calls)
    }

    @Test fun longToolOutputIsClippedHeadAndTail() = runBlocking {
        val big = "A".repeat(5_000) + "B".repeat(5_000)
        val read = FakeTool("read_file", ToolAccess.READ) { ToolOutcome(big, "lu") }
        val h = H(FakeProvider(listOf(turn().toolCall("c1", "read_file", readArgs).finish(FinishReason.TOOL_USE), turn().text("ok").finish(FinishReason.END_TURN))),
            listOf(read), allow)
        val r = h.loop.run(input(limits = LoopLimits(maxToolOutputChars = 1_000))) { h.events += it }
        val c = r.transcript.filterIsInstance<ModelMessage.ToolReply>().single().content
        assertTrue(c.length <= 1_000); assertTrue(c.startsWith("AAA")); assertTrue(c.endsWith("BBB")); assertTrue("chars cut" in c)
    }

    @Test fun readOnlyRolesSeeAndRunOnlyReadTools() = runBlocking {
        val write = writeTool()
        val p = FakeProvider(listOf(turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE), turn().text("ok").finish(FinishReason.END_TURN)))
        val h = H(p, listOf(readTool(), write), allow, liveMode = ProjectApprovalMode.AUTO)
        val r = h.loop.run(input(mode = ProjectApprovalMode.AUTO, role = AgentRole.CRITIC)) { h.events += it }
        assertEquals(listOf("read_file"), p.requests[0].tools.map { it.name })
        assertTrue(write.ran.isEmpty())
        assertTrue(r.transcript.filterIsInstance<ModelMessage.ToolReply>().single().content.startsWith("error: unknown tool"))
        assertTrue(p.requests[0].system.contains("# Role: critic"))
    }

    @Test fun profileShapesEveryStepWithAByteStablePrefixAndWireToolNames() = runBlocking {
        val profiles = FakeModelProfiles(listOf(FakeModelProfiles.profile("claude", ProviderId.GEMINI, listOf(""),
            edit = com.jarves.mh.outlaw.provider.EditStyle.STR_REPLACE, cache = com.jarves.mh.outlaw.provider.CacheStrategy.EXPLICIT_BREAKPOINTS)))
        val edit = FakeTool("edit_file", ToolAccess.WRITE, ApprovalKind.FILE_EDIT) { ToolOutcome("edited", "f", changedPaths = listOf("f")) }
        val p = FakeProvider(listOf(
            turn().toolCall("c1", "read_file", readArgs).finish(FinishReason.TOOL_USE),
            turn().toolCall("c2", "str_replace_based_edit_tool", """{"path":"f"}""").finish(FinishReason.TOOL_USE),
            turn().text("ok").finish(FinishReason.END_TURN),
        ))
        val h = H(p, listOf(readTool(), edit), allow, verified = ScriptedVerifiedGate(VerifyVerdict.Passed("t", "ok")),
            options = LoopOptions(profiles = profiles))
        val r = h.loop.run(input(prompt = "corrige le crash au démarrage")) { h.events += it }
        assertEquals("events=${h.events.map { it::class.simpleName + (if (it is EngineEvent.Note) ":" + it.title + "/" + it.detail else if (it is EngineEvent.ToolFinished) ":" + it.summary else "") }} replies=${r.transcript.filterIsInstance<ModelMessage.ToolReply>().map { it.content.take(80) }}",
            RunEnd.VERIFIED, r.end)
        assertEquals("the wire name resolves to the neutral tool", 1, edit.ran.size)
        assertTrue(p.requests[0].tools.any { it.name == "str_replace_based_edit_tool" })
        val systems = p.requests.map { it.system }.toSet()
        assertEquals("system prompt byte-identical across steps", 1, systems.size)
        assertTrue(systems.single().startsWith("Tu es claude v1.")); assertTrue("# Approvals" in systems.single()); assertTrue("OUTLAW.md" in systems.single())
        assertEquals("outlaw:p1:claude", p.requests[0].shape.cacheKey)
        assertEquals("a crash → DEBUG → high", "high", p.requests[0].effort)
        assertEquals("claude@1", p.requests[0].shape.profileId)
    }

    @Test fun repeatedIdenticalCallsAreFlaggedThenStopTheRun() = runBlocking {
        val p = FakeProvider(List(5) { i -> turn().toolCall("c$i", "read_file", readArgs).finish(FinishReason.TOOL_USE) })
        val h = H(p, listOf(readTool()), allow)
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.FAILED, r.end); assertTrue(r.detail.startsWith("LOOP")); assertEquals(5, r.steps)
        assertTrue(r.transcript.filterIsInstance<ModelMessage.ToolReply>()[2].content.contains("[Outlaw]"))
    }

    @Test fun maxTokensWithoutCallsAsksToContinueAndCompactionReplacesTheTranscript() = runBlocking {
        val p = FakeProvider(listOf(
            turn().text("début").finish(FinishReason.MAX_TOKENS),
            turn().text(" suite").finish(FinishReason.END_TURN),
        ))
        val h = H(p, listOf(readTool()), allow, context = PassthroughContext(compactAt = 3))
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.DONE, r.end); assertEquals(2, r.steps)
        assertTrue(h.of<EngineEvent.Note>().any { it.title == "Contexte résumé" })
        assertTrue((r.transcript.first() as ModelMessage.User).text.startsWith("[résumé]"))
    }

    @Test fun timeSpentWaitingForApprovalIsNotCountedInTheRunBudget() = runBlocking {
        var now = 0L
        val port = Port { now += 60_000; ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }   // the person takes a minute
        val p = FakeProvider(listOf(turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE), turn().text("ok").finish(FinishReason.END_TURN)))
        val loop = OutlawAgentLoop(p, ToolRegistry(listOf(writeTool())), ToolGate(port), { ProjectApprovalMode.DEMANDER }, PassthroughContext(),
            clock = { now })
        val r = loop.run(input(limits = LoopLimits(maxRunMillis = 30_000))) { }
        assertEquals(RunEnd.UNVERIFIED, r.end)
    }

    @Test fun opaqueProviderStateAndCallSignaturesRoundTripIntoTheNextRequest() = runBlocking {
        val p = FakeProvider(listOf(
            turn().opaque("thinking", "sig-abc").toolCall("c1", "read_file", readArgs, signature = "ts-1").finish(FinishReason.TOOL_USE),
            turn().text("ok").finish(FinishReason.END_TURN),
        ))
        val h = H(p, listOf(readTool()), allow)
        h.loop.run(input()) { h.events += it }
        val a = p.requests[1].messages.filterIsInstance<ModelMessage.Assistant>().single()
        assertEquals("sig-abc", a.opaque.single().payload)
        assertEquals("ts-1", a.toolCalls.single().signature)
    }

    @Test fun aCallLeftOpenByMaxTokensIsAnsweredAsAnErrorAndNeverRuns() = runBlocking {
        val write = writeTool(); val read = readTool()
        val cut = listOf(
            ModelEvent.ToolCallStart("c1", "read_file"), ModelEvent.ToolCallArgs("c1", readArgs), ModelEvent.ToolCallEnd("c1"),
            ModelEvent.ToolCallStart("c2", "write_file"), ModelEvent.ToolCallArgs("c2", """{"path":"src/Ma"""),
            ModelEvent.Finished(FinishReason.MAX_TOKENS),
        )
        val p = FakeProvider(listOf(cut, turn().text("je renvoie plus petit").finish(FinishReason.END_TURN)))
        val h = H(p, listOf(read, write), allow)
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(1, read.ran.size); assertTrue(write.ran.isEmpty()); assertTrue(allow.asks.isEmpty())
        val replies = r.transcript.filterIsInstance<ModelMessage.ToolReply>()
        assertEquals(listOf("c1", "c2"), replies.map { it.callId })
        assertFalse(replies[0].isError)
        assertTrue(replies[1].isError && replies[1].content.startsWith("error: your answer was cut"))
    }

    @Test fun contextTooLongCompactsHarderAndRetriesOnceThenFailsTyped() = runBlocking {
        val ctxMgr = PassthroughContext(compactBelowWindow = 100_000)
        val p = FakeProvider(listOf(
            turn().fail(ProviderError(ProviderErrorKind.CONTEXT_TOO_LONG, "prompt is too long")),
            turn().text("ok").finish(FinishReason.END_TURN),
        ))
        val h = H(p, listOf(readTool()), allow, context = ctxMgr)
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.DONE, r.end); assertTrue(h.sleeps.isEmpty())
        assertEquals("the context retry does not consume a step", 1, r.steps)
        assertEquals(listOf(128_000, 64_000), ctxMgr.budgets.map { it.windowTokens })
        assertTrue(h.of<EngineEvent.Note>().any { it.title == "Contexte trop long" })

        val p2 = FakeProvider(List(2) { turn().fail(ProviderError(ProviderErrorKind.CONTEXT_TOO_LONG, "too long")) })
        val h2 = H(p2, listOf(readTool()), allow)
        val r2 = h2.loop.run(input()) { h2.events += it }
        assertEquals(RunEnd.FAILED, r2.end); assertEquals(ProviderErrorKind.CONTEXT_TOO_LONG, r2.error)
        assertEquals(ProviderErrorKind.CONTEXT_TOO_LONG, h2.of<EngineEvent.RunEnded>().single().error)
    }

    @Test fun anExhaustedQuotaParksTheRunInsteadOfFailingIt() = runBlocking {
        val p = FakeProvider(listOf(turn().fail(ProviderError(ProviderErrorKind.QUOTA, "quota"))))
        val h = H(p, listOf(readTool()), allow)
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.PARKED, r.end); assertEquals(ProviderErrorKind.QUOTA, r.error); assertTrue(h.sleeps.isEmpty())
        val rt = h.runtime()
        assertTrue(rt.none { it is RuntimeEvent.SessionCompleted })
        assertTrue(rt.any { it is RuntimeEvent.RuntimeLog && it.title == EngineEventMapping.PARKED_TITLE })
    }

    @Test fun inputSteeringImagesAndUsageTotalsFlowThroughTheRun() = runBlocking {
        var inbox = listOf("  ajoute un test  ")
        val read = FakeTool("read_file", ToolAccess.READ) { ToolOutcome("capture", "lu", imagePaths = listOf("/tmp/shot.png")) }
        val p = FakeProvider(listOf(
            turn().toolCall("c1", "read_file", readArgs).usage(1_000, 50, cachedInput = 800, cacheWrite = 200, reasoning = 30).finish(FinishReason.TOOL_USE),
            turn().text("ok").usage(1_200, 20, cachedInput = 1_000).finish(FinishReason.END_TURN),
        ))
        val h = H(p, listOf(read), allow)
        val inp = RunInput("run-1", ctx, ProjectApprovalMode.DEMANDER, ProviderConfig(ProviderId.GEMINI, "gemini-flash", "k1"), "Regarde l'écran",
            imagePaths = listOf("/tmp/bug.png"), steering = { val out = inbox; inbox = emptyList(); out })
        val r = h.loop.run(inp) { h.events += it }
        val first = p.requests[0].messages
        assertEquals(listOf("/tmp/bug.png"), (first.first { it is ModelMessage.User && "Regarde" in it.text } as ModelMessage.User).imagePaths)
        assertTrue("queued inbox text reaches the first call", first.any { it is ModelMessage.User && "ajoute un test" in it.text })
        assertEquals(listOf("/tmp/shot.png"), r.transcript.filterIsInstance<ModelMessage.ToolReply>().single().imagePaths)
        assertEquals(2_200L, r.usage.inputTokens); assertEquals(1_800L, r.usage.cachedInputTokens)
        assertEquals(200L, r.usage.cacheWriteTokens); assertEquals(30L, r.usage.reasoningTokens)
        assertEquals(800L, h.of<EngineEvent.UsageReport>().first().cachedInputTokens)
    }

    @Test fun aPausedTurnIsSentBackAsIsAndResumes() = runBlocking {
        val p = FakeProvider(listOf(turn().text("partie 1").finish(FinishReason.PAUSE), turn().text(" partie 2").finish(FinishReason.END_TURN)))
        val h = H(p, listOf(readTool()), allow)
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.DONE, r.end); assertEquals(2, r.steps)
        assertTrue("no user turn is invented after a pause", p.requests[1].messages.last() is ModelMessage.Assistant)
    }

    // ---------------------------------------------------------------- H1c (RV-H1 MUST 1-2, SHOULDs)

    @Test fun aRetryAfterPartialStreamingNeverShowsTheSameWordsTwice() = runBlocking {
        val p = FakeProvider(listOf(
            turn().thinking("je réfléchis").text("Je com").fail(ProviderError(ProviderErrorKind.NETWORK, "reset")),
            turn().thinking("je réfléchis").text("mence.").finish(FinishReason.END_TURN),
        ))
        val h = H(p, listOf(readTool()), allow)
        val r = h.loop.run(input(prompt = "salut")) { h.events += it }
        assertEquals(RunEnd.DONE, r.end); assertEquals(1, r.steps); assertEquals(0, p.remaining)
        // What the chat shows (the runtime stream): each word exactly once, the retry continuing the cut text.
        val shown = h.runtime().filterIsInstance<RuntimeEvent.AssistantDelta>().joinToString("") { it.text }
        assertEquals("Je commence.", shown)
        assertEquals("thinking shown once", "je réfléchis", h.runtime().filterIsInstance<RuntimeEvent.ThinkingDelta>().joinToString("") { it.text })
        // The retry asks the model to continue from the text already shown.
        val retried = p.requests[1].messages
        assertEquals("Je com", (retried[retried.size - 2] as ModelMessage.Assistant).text)
        assertEquals(OutlawAgentLoop.CONTINUE_AFTER_CUT, (retried.last() as ModelMessage.User).text)
        val answers = r.transcript.filterIsInstance<ModelMessage.Assistant>().map { it.text }
        assertEquals(listOf("Je com", "mence."), answers)
    }

    @Test fun aCutBeforeAnyTextIsRetriedFromScratchAndAnEmptyRetryDoesNotRepeatThinking() = runBlocking {
        val p = FakeProvider(listOf(
            turn().fail(ProviderError(ProviderErrorKind.SERVER, "503")),
            turn().thinking("hmm").finish(FinishReason.END_TURN),
            turn().thinking("hmm").text("Bonjour").finish(FinishReason.END_TURN),
        ))
        val h = H(p, listOf(readTool()), allow)
        val r = h.loop.run(input(prompt = "salut")) { h.events += it }
        assertEquals(RunEnd.DONE, r.end); assertEquals(0, p.remaining)
        assertEquals("no partial kept when nothing was shown", p.requests[0].messages, p.requests[1].messages)
        assertEquals("Bonjour", h.runtime().filterIsInstance<RuntimeEvent.AssistantDelta>().joinToString("") { it.text })
        assertEquals(1, h.runtime().filterIsInstance<RuntimeEvent.ThinkingDelta>().size)
    }

    @Test fun anInnerTimeoutInACodecIsANetworkFailureNotAStop() = runBlocking {
        var calls = 0
        val slow = object : ModelProvider {
            override val config = ProviderConfig(ProviderId.GEMINI, "gemini-flash", "k1")
            override fun stream(request: ModelRequest): Flow<ModelEvent> = flow {
                calls++
                if (calls == 1) withTimeout(1) { kotlinx.coroutines.delay(1_000) }
                emit(ModelEvent.TextDelta("ok")); emit(ModelEvent.Finished(FinishReason.END_TURN))
            }
        }
        val h = H(slow, listOf(readTool()), allow)
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.DONE, r.end); assertEquals(2, calls)
        assertTrue(h.of<EngineEvent.Note>().any { it.title.startsWith("Réseau perdu") })
    }

    @Test fun aSteerTypedDuringTheVerifiedCheckReachesTheModel() = runBlocking {
        val controls = RunControls()
        var gateCalls = 0
        val slowGate = object : VerifiedGate {
            override suspend fun verify(context: ToolContext): VerifyVerdict {
                gateCalls++
                if (gateCalls == 1) controls["run-1"]!!.steer("ajoute aussi un README") // typed while the tests run
                return VerifyVerdict.Passed("./gradlew test", "OK")
            }
        }
        val provider = FakeProvider(listOf(
            turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("Fini.").finish(FinishReason.END_TURN),
            turn().text("README ajouté.").finish(FinishReason.END_TURN),
        ))
        val h = H(provider, listOf(writeTool()), allow, verified = slowGate, options = LoopOptions(controls = controls))
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.VERIFIED, r.end); assertEquals(0, provider.remaining); assertEquals(2, gateCalls)
        val third = provider.requests[2].messages.last() as ModelMessage.User
        assertTrue(third.text.contains("ajoute aussi un README"))
        assertTrue(h.of<EngineEvent.Note>().any { it.title == "Message reçu pendant la vérification" })
        assertEquals("README ajouté.", (r.transcript.last() as ModelMessage.Assistant).text)
        assertEquals(null, controls["run-1"])
    }

    @Test fun aSteerFromTheInboxDuringTheGoalCheckReachesTheModelAndALateSteerIsRefused() = runBlocking {
        val controls = RunControls()
        val inbox = Collections.synchronizedList(mutableListOf<String>())
        var held: RunControl? = null
        val check = GoalCheck { _, _ ->
            held = controls["run-1"]
            if (checks++ == 0) inbox += "et teste en Kotlin 2" // typed while the goal check runs
            GoalVerdict.Met("tests OK")
        }
        val provider = FakeProvider(listOf(
            turn().text("Fait.").finish(FinishReason.END_TURN),
            turn().text("Fait aussi.").finish(FinishReason.END_TURN),
        ))
        val h = H(provider, listOf(readTool()), allow, options = LoopOptions(
            controls = controls, goalFor = { GoalSpec("les tests passent") }, goalCheck = check,
        ))
        val base = input()
        val r = h.loop.run(base.copy(steering = { val out = inbox.toList(); inbox.clear(); out })) { h.events += it }
        assertEquals(RunEnd.VERIFIED, r.end); assertEquals(0, provider.remaining)
        assertTrue((provider.requests[1].messages.last() as ModelMessage.User).text.contains("et teste en Kotlin 2"))
        // After the run's last look, a steer is refused (the composer sends it as a new message) instead of being lost.
        assertTrue(held!!.isClosed)
        assertFalse(held!!.steer("trop tard"))
    }
    private var checks = 0

    @Test fun theLandingAnswersAnyCallMadeAnywayWithoutRunningIt() = runBlocking {
        val read = readTool()
        val provider = FakeProvider(listOf(
            turn().toolCall("c0", "read_file", """{"path":"f0"}""").finish(FinishReason.TOOL_USE),
            turn().text("Résumé.").toolCall("c9", "read_file", """{"path":"f9"}""").finish(FinishReason.TOOL_USE),
        ))
        val h = H(provider, listOf(read), allow)
        val r = h.loop.run(input(limits = LoopLimits(maxSteps = 1))) { h.events += it }
        assertEquals(RunEnd.STEP_LIMIT, r.end)
        assertEquals("only the first call ran", 1, read.ran.size)
        val last = r.transcript.last() as ModelMessage.ToolReply
        assertEquals("c9", last.callId); assertTrue(last.isError); assertTrue(last.content.contains("did not happen"))
    }

    // ---------------------------------------------------------------- H1d: an accepted steer is never lost (RV-H1b MUST)

    /** Runs [onRequest] with the request number (1-based) before each scripted turn is played. */
    private class Hooked(private val inner: FakeProvider, private val onRequest: (Int) -> Unit) : ModelProvider {
        override val config = inner.config
        override fun stream(request: ModelRequest): Flow<ModelEvent> = flow {
            onRequest(inner.requests.size + 1)
            emitAll(inner.stream(request))
        }
    }

    private fun unread(events: List<EngineEvent>): List<String> =
        events.filterIsInstance<EngineEvent.Note>().filter { it.title == OutlawAgentLoop.UNREAD_STEERING_TITLE }.map { it.detail }

    @Test fun aSteerDuringTheLandingCallIsNotLost() = runBlocking {
        val controls = RunControls()
        var held: RunControl? = null
        val inner = FakeProvider(listOf(
            turn().toolCall("c0", "read_file", """{"path":"f0"}""").finish(FinishReason.TOOL_USE),
            turn().text("Fait : lecture.").finish(FinishReason.END_TURN),
        ))
        val provider = Hooked(inner) { n -> if (n == 2) { held = controls["run-1"]; assertTrue(held!!.steer("et ajoute un test")) } }
        val h = H(provider, listOf(readTool()), allow, options = LoopOptions(controls = controls))
        val r = h.loop.run(input(limits = LoopLimits(maxSteps = 1))) { h.events += it }
        assertEquals(RunEnd.STEP_LIMIT, r.end); assertEquals(0, inner.remaining)
        assertEquals(listOf("et ajoute un test"), unread(h.events))
        // Handed back before the turn closes, and the control is closed: a later steer is refused, never queued for nobody.
        val idx = h.events.indexOfFirst { it is EngineEvent.Note && it.title == OutlawAgentLoop.UNREAD_STEERING_TITLE }
        assertTrue(idx < h.events.indexOfFirst { it is EngineEvent.RunEnded })
        assertTrue(held!!.isClosed); assertFalse(held!!.steer("trop tard"))
        assertTrue(h.runtime().any { it is RuntimeEvent.RuntimeLog && it.title == OutlawAgentLoop.UNREAD_STEERING_TITLE && it.detail == "et ajoute un test" })
    }

    @Test fun aLateSteerPastTheTimeLimitIsSurfacedNotDropped() = runBlocking {
        val controls = RunControls()
        var now = 0L
        val slowGate = object : VerifiedGate {
            override suspend fun verify(context: ToolContext): VerifyVerdict {
                now += 120_000                                       // the « Vérifié » gate takes two minutes on the phone
                controls["run-1"]!!.steer("ajoute aussi un README")  // typed meanwhile
                return VerifyVerdict.Passed("./gradlew test", "OK")
            }
        }
        val p = FakeProvider(listOf(
            turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("Fini.").finish(FinishReason.END_TURN),
        ))
        val events = Collections.synchronizedList(mutableListOf<EngineEvent>())
        val loop = OutlawAgentLoop(p, ToolRegistry(listOf(writeTool())), ToolGate(allow), { ProjectApprovalMode.DEMANDER }, PassthroughContext(),
            verifiedGate = slowGate, clock = { now }, options = LoopOptions(controls = controls))
        val r = loop.run(input(limits = LoopLimits(maxRunMillis = 60_000))) { events += it }
        assertEquals("the check passed; the run ends on it, not TIME_LIMIT after a false « reprend »", RunEnd.VERIFIED, r.end)
        assertEquals(0, p.remaining)
        assertTrue(events.filterIsInstance<EngineEvent.Note>().none { it.title == "Message reçu pendant la vérification" })
        assertEquals(listOf("ajoute aussi un README"), unread(events))
        assertEquals(null, controls["run-1"])
    }

    @Test fun aSteerHeldWhenTheTimeLimitHitsIsSurfaced() = runBlocking {
        val controls = RunControls()
        var now = 0L
        val inner = FakeProvider(listOf(turn().text("Fini.").finish(FinishReason.END_TURN)))
        // Typed while the model answers; the answer itself took past the run's budget.
        val provider = Hooked(inner) { controls["run-1"]!!.steer("et le README"); now += 120_000 }
        val events = Collections.synchronizedList(mutableListOf<EngineEvent>())
        val loop = OutlawAgentLoop(provider, ToolRegistry(listOf(readTool())), ToolGate(allow), { ProjectApprovalMode.DEMANDER }, PassthroughContext(),
            clock = { now }, options = LoopOptions(controls = controls))
        val r = loop.run(input(limits = LoopLimits(maxRunMillis = 60_000))) { events += it }
        assertEquals(RunEnd.TIME_LIMIT, r.end)
        assertEquals(listOf("et le README"), unread(events))
    }

    @Test fun aSteerDuringRetryBackoffSurvivesAParkAndIsHandedBackOnAFailure() = runBlocking {
        for (last in listOf(ProviderErrorKind.QUOTA, ProviderErrorKind.AUTH)) {
            val controls = RunControls()
            val p = FakeProvider(listOf(
                turn().fail(ProviderError(ProviderErrorKind.NETWORK, "reset")),
                turn().fail(ProviderError(last, "no")),
            ))
            val events = Collections.synchronizedList(mutableListOf<EngineEvent>())
            val loop = OutlawAgentLoop(p, ToolRegistry(listOf(readTool())), ToolGate(allow), { ProjectApprovalMode.DEMANDER }, PassthroughContext(),
                retry = RetryPolicy(maxAttempts = 3, jitterRatio = 0.0),
                options = LoopOptions(controls = controls, sleep = { controls["run-1"]!!.steer("utilise plutôt Ktor") }))
            val r = loop.run(input()) { events += it }
            if (last == ProviderErrorKind.QUOTA) {
                assertEquals(RunEnd.PARKED, r.end)
                val lastUser = r.transcript.last { it is ModelMessage.User } as ModelMessage.User
                assertTrue("the resume reads the words", lastUser.text.contains("utilise plutôt Ktor"))
                assertTrue(events.filterIsInstance<EngineEvent.Note>().any { it.title == OutlawAgentLoop.STEERING_KEPT_TITLE })
                assertTrue(unread(events).isEmpty())
            } else {
                assertEquals(RunEnd.FAILED, r.end)
                assertEquals(listOf("utilise plutôt Ktor"), unread(events))
            }
            assertEquals(null, controls["run-1"])
        }
    }

    @Test fun aStopRefusesLaterSteersAndHandsBackTheOnesAlreadyQueued() = runBlocking {
        for (useAndon in listOf(false, true)) {
            val controls = RunControls(); val andon = Andon()
            var refusedAfterStop: Boolean? = null
            val read = FakeTool("read_file", ToolAccess.READ) {
                val c = controls["run-1"]!!
                assertTrue(c.steer("avant l'arrêt"))
                if (useAndon) { andon.pull(); controls.all().forEach { it.requestStop() } } else c.requestStop()
                refusedAfterStop = !c.steer("après l'arrêt")
                ToolOutcome("contenu", "lu")
            }
            val h = H(FakeProvider(listOf(turn().toolCall("c1", "read_file", readArgs).finish(FinishReason.TOOL_USE))), listOf(read), allow,
                options = LoopOptions(controls = controls, andon = andon))
            val r = h.loop.run(input()) { h.events += it }
            assertEquals(RunEnd.CANCELLED, r.end)
            assertEquals("a steer after the stop is refused (the composer sends it as a new message)", true, refusedAfterStop)
            assertEquals(listOf("avant l'arrêt"), unread(h.events))
        }
    }

    @Test fun aSteerQueuedBeforeAHardCancelIsHandedBack() = runBlocking {
        val controls = RunControls()
        val running = CompletableDeferred<Unit>()
        val slow = object : Tool {
            override val spec = ToolSpec("shell", "shell", "{}", ToolAccess.EXEC)
            override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.COMMAND, "sh", "sleep")
            override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
                controls["run-1"]!!.steer("arrête-toi après")
                running.complete(Unit); awaitCancellation()
            }
        }
        val h = H(FakeProvider(listOf(turn().toolCall("s1", "shell", """{"command":"sleep 99"}""").finish(FinishReason.TOOL_USE))), listOf(slow), allow,
            options = LoopOptions(controls = controls))
        var result: RunResult? = null
        val job = launch { result = h.loop.run(input()) { h.events += it } }
        running.await(); job.cancel(); job.join()
        assertEquals(RunEnd.CANCELLED, result?.end)
        assertEquals(listOf("arrête-toi après"), unread(h.events))
        assertEquals(1, h.of<EngineEvent.RunEnded>().size)
    }

    // ---------------------------------------------------------------- H1d: RV-H1b SHOULDs

    @Test fun aToolsInnerTimeoutIsAToolErrorAndItsTextIsScrubbed() = runBlocking {
        val timing = object : Tool {
            override val spec = ToolSpec("read_file", "read", "{}", ToolAccess.READ)
            override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "read", "")
            override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
                withTimeout(1) { kotlinx.coroutines.delay(1_000) }   // a tool's own inner timeout escaping as TimeoutCancellationException
                return ToolOutcome("jamais", "x")
            }
        }
        val leaky = FakeTool("web_fetch", ToolAccess.READ) { throw IllegalStateException("GET https://api.x.io/v1?key=SECRET123 failed, token=abcd") }
        val p = FakeProvider(listOf(
            turn().toolCall("c1", "read_file", readArgs).toolCall("c2", "web_fetch", """{"url":"u"}""").finish(FinishReason.TOOL_USE),
            turn().text("ok").finish(FinishReason.END_TURN),
        ))
        val h = H(p, listOf(timing, leaky), allow)
        val r = h.loop.run(input(prompt = "lis")) { h.events += it }
        assertEquals("the run goes on after a tool's own timeout", RunEnd.DONE, r.end); assertEquals(0, p.remaining)
        val replies = r.transcript.filterIsInstance<ModelMessage.ToolReply>()
        assertTrue(replies[0].isError); assertTrue(replies[0].content.contains("timed out"))
        assertTrue(replies[1].isError)
        val shown = replies[1].content + h.of<EngineEvent.ToolFinished>().joinToString { it.summary }
        assertFalse(shown.contains("SECRET123")); assertFalse(shown.contains("abcd"))
    }

    @Test fun aRetryRebuildKeepsTheStepsTaskKind() = runBlocking {
        val p = FakeProvider(listOf(
            turn().toolCall("c1", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("Fini.").finish(FinishReason.END_TURN),
            turn().text("Je cor").fail(ProviderError(ProviderErrorKind.NETWORK, "reset")),   // the fix step, cut mid-text
            turn().text("rige.").finish(FinishReason.END_TURN),
        ))
        val gate = ScriptedVerifiedGate(VerifyVerdict.Failed("./gradlew test", "1 failed"), VerifyVerdict.Passed("./gradlew test", "OK"))
        val h = H(p, listOf(writeTool()), allow, verified = gate)
        val r = h.loop.run(input()) { h.events += it }
        assertEquals(RunEnd.VERIFIED, r.end); assertEquals(0, p.remaining)
        assertEquals("after a failed check the step is DEBUG", "high", p.requests[2].effort)
        assertEquals("the rebuild after the cut keeps the same kind (same thinking, same cache prefix)", p.requests[2].effort, p.requests[3].effort)
        assertEquals(p.requests[2].system, p.requests[3].system)
    }

    @Test fun aFailedLandingIsRemovedEvenAfterCompactionReplacedTheTranscript() = runBlocking {
        val p = FakeProvider(listOf(
            turn().toolCall("c0", "read_file", """{"path":"f0"}""").finish(FinishReason.TOOL_USE),
            turn().fail(ProviderError(ProviderErrorKind.AUTH, "401")),
        ))
        val h = H(p, listOf(readTool()), allow, context = PassthroughContext(compactAt = 4))
        val r = h.loop.run(input(limits = LoopLimits(maxSteps = 1))) { h.events += it }
        assertEquals(RunEnd.STEP_LIMIT, r.end)
        assertTrue(r.transcript.filterIsInstance<ModelMessage.User>().none { it.text.contains("step limit is reached") })
    }

    @Test fun aStopDuringAFailingStreamsBackoffEndsCancelledNotNetwork() = runBlocking {
        val controls = RunControls()
        val p = FakeProvider(listOf(turn().fail(ProviderError(ProviderErrorKind.NETWORK, "reset"))))
        val loop = OutlawAgentLoop(p, ToolRegistry(listOf(readTool())), ToolGate(allow), { ProjectApprovalMode.DEMANDER }, PassthroughContext(),
            retry = RetryPolicy(maxAttempts = 3, jitterRatio = 0.0),
            options = LoopOptions(controls = controls, sleep = { controls["run-1"]!!.requestStop() }))
        val events = Collections.synchronizedList(mutableListOf<EngineEvent>())
        val r = loop.run(input()) { events += it }
        assertEquals(RunEnd.CANCELLED, r.end)
        assertEquals(StopReason.USER, (events.flatMap(EngineEventMapping::toRuntime).last() as RuntimeEvent.SessionFailed).kind)
    }

    @Test fun exceptionTextIsScrubbedOfUrlsQueriesAndKeys() {
        val raw = "POST https://generativelanguage.googleapis.com/v1/models:stream?key=AIzaSyA1234567890abcdefghijk failed; " +
            "Authorization: Bearer abc.def.ghi api_key=secret123 sk-ant-0123456789abcdef"
        val s = ErrorText.scrub(raw)
        listOf("AIzaSyA1234567890abcdefghijk", "abc.def.ghi", "secret123", "0123456789abcdef").forEach { assertFalse(it, s.contains(it)) }
        assertTrue(s.contains("https://generativelanguage.googleapis.com/v1/models:stream"))
    }

    // ---- beta3 (Guest 2026-10-24 15:54 PDT): 2a per-call isolation, 3b smart clip, 3c doom-loop note ----

    @Test fun beta3_anApprovalErrorOrTimeoutOnOneCall_answersThatCallOnly_andTheOthersRun() = runBlocking {
        val write = writeTool()
        val port = Port { ask ->
            when (ask.call.id) {
                "a" -> throw IllegalStateException("approval channel broke")
                "t" -> awaitCancellation()
                else -> ApprovalVerdict.Allowed(AllowSource.CARD_TAP)
            }
        }
        val h = H(FakeProvider(listOf(
            turn().toolCall("a", "write_file", writeArgs).toolCall("t", "write_file", writeArgs).toolCall("b", "write_file", writeArgs).finish(FinishReason.TOOL_USE),
            turn().text("ok").finish(FinishReason.END_TURN),
        )), listOf(write), port, gateTimeoutMs = 300)
        val r = withTimeout(10_000) { h.loop.run(input()) { h.events += it } }
        assertTrue("the run goes on (not failed, not cancelled): ${r.end}", r.end != RunEnd.FAILED && r.end != RunEnd.CANCELLED)
        val replies = r.transcript.filterIsInstance<ModelMessage.ToolReply>().associateBy { it.callId }
        assertTrue(replies.getValue("a").isError)
        assertTrue("timeout = refused for that call: ${replies.getValue("t").content}", replies.getValue("t").isError)
        assertFalse("the allowed sibling ran", replies.getValue("b").isError)
        assertEquals(1, write.ran.size)
    }

    @Test fun beta3_longToolOutput_keepsHeadErrorsAndTail_byLines() = runBlocking {
        val log = (1..1_000).joinToString("\n") { i -> if (i == 500) "e: file:///app/Main.kt:12:5 Unresolved reference: foo" else "> Task :app:step$i UP-TO-DATE" }
        val read = FakeTool("read_file", ToolAccess.READ) { ToolOutcome(log, "lu") }
        val h = H(FakeProvider(listOf(turn().toolCall("c1", "read_file", readArgs).finish(FinishReason.TOOL_USE), turn().text("ok").finish(FinishReason.END_TURN))),
            listOf(read), allow)
        val r = h.loop.run(input(limits = LoopLimits(maxToolOutputChars = 4_000))) { h.events += it }
        val c = r.transcript.filterIsInstance<ModelMessage.ToolReply>().single().content
        assertTrue(c.startsWith("> Task :app:step1 UP-TO-DATE\n"))
        assertTrue("the error line from the middle is kept", "e: file:///app/Main.kt:12:5 Unresolved reference: foo" in c)
        assertTrue(c.trimEnd().endsWith("> Task :app:step1000 UP-TO-DATE"))
        assertTrue("gaps are marked: $c", "lignes omises" in c)
        assertFalse("step 300 was omitted", "step300 " in c)
    }

    @Test fun beta3_theSameFailingEditThreeTimes_getsANoteToReReadAndChangeApproach() = runBlocking {
        var n = 0
        val failing = FakeTool("write_file", ToolAccess.WRITE, ApprovalKind.FILE_EDIT) {
            ToolOutcome("error: old_string not found in src/Main.kt", "échec", isError = true)
        }
        val t = turn()
        repeat(3) { t.toolCall("w$it", "write_file", """{"path":"src/Main.kt","content":"v${n++}"}""") }
        val h = H(FakeProvider(listOf(t.finish(FinishReason.TOOL_USE), turn().text("ok").finish(FinishReason.END_TURN))), listOf(failing), allow,
            liveMode = ProjectApprovalMode.AUTO)
        val r = h.loop.run(input(mode = ProjectApprovalMode.AUTO)) { h.events += it }
        val replies = r.transcript.filterIsInstance<ModelMessage.ToolReply>()
        assertFalse("twice is not a loop yet", "Same failure" in replies[1].content)
        assertTrue(replies[2].content, "Same failure 3 times" in replies[2].content && "Re-read src/Main.kt" in replies[2].content)
        assertTrue(h.of<EngineEvent.Note>().any { it.title == OutlawAgentLoop.DOOM_LOOP_TITLE })
    }

    // ---- beta3 chantier 4: immutable prefix across the turns of one session ----

    private class VaryingContext(private val systems: ArrayDeque<String>) : com.jarves.mh.outlaw.context.ContextManager {
        private var current = systems.removeFirst()
        fun next() { current = systems.removeFirst() }
        override suspend fun prepare(context: ToolContext, transcript: List<ModelMessage>, budget: com.jarves.mh.outlaw.context.ContextBudget) =
            com.jarves.mh.outlaw.context.PreparedContext(current, transcript, 100, false)
    }

    @Test fun beta3_thePrefixIsByteIdenticalAcrossTurns_andChangesAreTailInjected() = runBlocking {
        val key = "p1:chat-" + System.nanoTime()
        val ctxMgr = VaryingContext(ArrayDeque(listOf("# Project map\n- src/Main.kt", "# Project map\n- src/Main.kt\n- src/Panier.kt\n# Vaccins\n- Never run gradle clean.")))
        val provider = FakeProvider(listOf(
            turn().toolCall("c1", "read_file", readArgs).finish(FinishReason.TOOL_USE),
            turn().text("tour 1").finish(FinishReason.END_TURN),
            turn().text("tour 2").finish(FinishReason.END_TURN),
        ))
        val loop = OutlawAgentLoop(provider, ToolRegistry(listOf(readTool())), ToolGate(allow, 5_000), { ProjectApprovalMode.DEMANDER }, ctxMgr, RecordingCheckpointer(), null,
            RetryPolicy(maxAttempts = 1, jitterRatio = 0.0), options = LoopOptions(sleep = {}))
        val r1 = loop.run(input().copy(sessionKey = key)) {}
        ctxMgr.next()
        loop.run(input(prompt = "Ajoute le panier").copy(runId = "run-2", history = r1.transcript, sessionKey = key)) {}
        val systems = provider.requests.map { it.system }
        assertEquals("three requests, one prefix", 1, systems.toSet().size)
        assertTrue(systems.first().contains("- src/Main.kt")); assertFalse(systems.last().contains("Panier.kt"))
        val lastUser = provider.requests.last().messages.filterIsInstance<ModelMessage.User>().last().text
        assertTrue("the change rides at the end of the new turn: $lastUser", lastUser.startsWith("Ajoute le panier") && "[Outlaw · état actuel]" in lastUser &&
            "- src/Panier.kt" in lastUser && "- Never run gradle clean." in lastUser)
        com.jarves.mh.outlaw.agent.SessionPrefix.forget(key)
    }

    @Test fun beta3_withoutASessionKey_thePromptIsPerRunAsBefore() = runBlocking {
        val ctxMgr = VaryingContext(ArrayDeque(listOf("A", "B")))
        val provider = FakeProvider(listOf(turn().text("1").finish(FinishReason.END_TURN), turn().text("2").finish(FinishReason.END_TURN)))
        val loop = OutlawAgentLoop(provider, ToolRegistry(listOf(readTool())), ToolGate(allow, 5_000), { ProjectApprovalMode.DEMANDER }, ctxMgr, RecordingCheckpointer(), null,
            RetryPolicy(maxAttempts = 1, jitterRatio = 0.0), options = LoopOptions(sleep = {}))
        loop.run(input()) {}
        ctxMgr.next()
        loop.run(input().copy(runId = "run-2")) {}
        assertEquals(2, provider.requests.map { it.system }.toSet().size)
    }
}
