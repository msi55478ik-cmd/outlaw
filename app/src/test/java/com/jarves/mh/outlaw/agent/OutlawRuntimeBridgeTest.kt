package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.testing.PassthroughContext
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** H1: the RuntimeBridge face of the native engine, steering/andon, the system prompt and the task-kind picker. */
class OutlawRuntimeBridgeTest {
    private val ctx = ToolContext("r", "p1", "demo", File("unused-host-dir"), "/root/projects/demo")
    private val writeArgs = """{"path":"src/Main.kt","content":"x"}"""
    private val profile = ProviderProfile(ProviderKind.ANTHROPIC)

    private fun bridgeFor(
        scope: kotlinx.coroutines.CoroutineScope,
        provider: FakeProvider,
        tools: List<com.jarves.mh.outlaw.tool.Tool>,
        answers: MutableList<Pair<String, Boolean>> = mutableListOf(),
        mode: ProjectApprovalMode = ProjectApprovalMode.AUTO,
        usage: MutableList<Long> = mutableListOf(),
        active: MutableList<Boolean> = mutableListOf(),
        unavailable: Boolean = false,
    ): OutlawRuntimeBridge = OutlawRuntimeBridge(
        scope = scope,
        factory = { runId, _, _, _, _, controls, andon ->
            if (unavailable) throw NativeRunUnavailable("Ajoute une clé Gemini dans « Clés & moteurs »")
            val loop = OutlawAgentLoop(provider, ToolRegistry(tools), ToolGate({ ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }), { mode },
                PassthroughContext(), options = LoopOptions(controls = controls, andon = andon))
            NativeRun(loop, ctx.copy(runId = runId), mode, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "anthropic"))
        },
        answers = { id, ok -> answers += id to ok; true },
        onUsage = { _, t -> usage += t },
        onRunActive = { _, on -> active += on },
        newRunId = { "run-1" },
    )

    private suspend fun collectUntilEnd(bridge: OutlawRuntimeBridge, scope: kotlinx.coroutines.CoroutineScope, start: suspend () -> Unit): List<RuntimeEvent> {
        val got = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val done = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect { got += it; if (it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed) done.complete(Unit) }
        }
        start()
        withTimeout(5_000) { done.await() }
        collector.cancel()
        return got.toList()
    }

    @Test fun aNativeRunRendersAsTheSameRuntimeEventsAsCliEngines() = runBlocking {
        val provider = FakeProvider(listOf(
            FakeProvider.turn().text("J'écris.").toolCall("c1", "write_file", writeArgs).usage(321, 9).finish(FinishReason.TOOL_USE),
            FakeProvider.turn().text("Fini.").finish(FinishReason.END_TURN),
        ))
        val write = FakeTool("write_file", ToolAccess.WRITE, ApprovalKind.FILE_EDIT) { ToolOutcome("ok", "src/Main.kt", changedPaths = listOf("src/Main.kt")) }
        val usage = mutableListOf<Long>(); val active = mutableListOf<Boolean>()
        val bridge = bridgeFor(this, provider, listOf(write), usage = usage, active = active)
        val history = listOf(ChatMessage(fromUser = true, text = "avant"), ChatMessage(fromUser = false, text = "réponse"), ChatMessage(fromUser = true, text = "Crée Main.kt"))
        val events = collectUntilEnd(bridge, this) {
            assertEquals("run-1", bridge.startSession("p1", "demo", ProjectKind.entries.first(), "Crée Main.kt", history, profile))
        }
        val names = events.map { it::class.simpleName }
        assertEquals("SessionStarted", names.first()); assertEquals("SessionCompleted", names.last())
        assertTrue(names.containsAll(listOf("AssistantDelta", "ToolStarted", "ToolCompleted", "FilesChanged")))
        assertEquals(listOf("src/Main.kt"), events.filterIsInstance<RuntimeEvent.FilesChanged>().single().paths)
        assertEquals(listOf(321L), usage)
        val first = provider.requests[0].messages
        assertEquals("history without a duplicated prompt", 3, first.size)
        assertEquals("Crée Main.kt", (first.last() as ModelMessage.User).text)
        withTimeout(5_000) { while (bridge.liveRuns().isNotEmpty() || active.size < 2) kotlinx.coroutines.delay(10) }
        assertEquals(listOf(true, false), active)
        assertEquals(RunEnd.UNVERIFIED, bridge.resultOf("run-1")?.end)
    }

    @Test fun providerFailuresReachTheUiTyped() = runBlocking {
        val provider = FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(ProviderErrorKind.AUTH, "401 invalid key"))))
        val bridge = bridgeFor(this, provider, emptyList())
        val events = collectUntilEnd(bridge, this) { bridge.startSession("p1", "demo", ProjectKind.entries.first(), "salut", emptyList(), profile) }
        val failed = events.last() as RuntimeEvent.SessionFailed
        assertEquals(StopReason.AUTH, failed.kind)
        assertTrue(failed.reason.contains("Clés & moteurs"))
        assertEquals("401 invalid key stays in raw for diagnostics", true, failed.raw?.contains("401"))
        assertTrue(OutlawRuntimeBridge.humanFailure(ProviderErrorKind.CONTEXT_TOO_LONG, "x").contains("trop longue"))
        assertEquals("LOOP: x", OutlawRuntimeBridge.humanFailure(null, "LOOP: x"))
    }

    @Test fun aParkedRunLogsParkedThenClosesTheLegacyTurnWithTheReason() = runBlocking {
        val provider = FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(ProviderErrorKind.QUOTA, "quota exceeded"))))
        val bridge = bridgeFor(this, provider, emptyList())
        val events = collectUntilEnd(bridge, this) { bridge.startSession("p1", "demo", ProjectKind.entries.first(), "salut", emptyList(), profile) }
        assertTrue(events.any { it is RuntimeEvent.RuntimeLog && it.title == com.jarves.mh.outlaw.core.EngineEventMapping.PARKED_TITLE })
        assertTrue(events.none { it is RuntimeEvent.SessionCompleted })
        val failed = events.last() as RuntimeEvent.SessionFailed
        assertEquals(StopReason.QUOTA, failed.kind); assertTrue(failed.reason.startsWith("En pause"))
    }

    @Test fun aMissingKeyIsATypedFailureNotACrash() = runBlocking {
        val bridge = bridgeFor(this, FakeProvider(emptyList()), emptyList(), unavailable = true)
        val events = collectUntilEnd(bridge, this) { bridge.startSession("p1", "demo", ProjectKind.entries.first(), "salut", emptyList(), profile) }
        val failed = events.last() as RuntimeEvent.SessionFailed
        assertEquals(StopReason.AUTH, failed.kind); assertTrue(failed.reason.contains("clé"))
    }

    @Test fun stopSessionCancelsTheRunAndSteerReachesTheLiveRun() = runBlocking {
        val running = CompletableDeferred<Unit>()
        val shell = object : com.jarves.mh.outlaw.tool.Tool {
            override val spec = com.jarves.mh.outlaw.core.ToolSpec("shell", "shell", "{}", ToolAccess.EXEC)
            override suspend fun preview(call: com.jarves.mh.outlaw.core.ToolCall, context: ToolContext) =
                com.jarves.mh.outlaw.tool.ApprovalPreview(ApprovalKind.COMMAND, "sh", "sleep")
            override suspend fun run(call: com.jarves.mh.outlaw.core.ToolCall, context: ToolContext): ToolOutcome { running.complete(Unit); awaitCancellation() }
        }
        val provider = FakeProvider(listOf(FakeProvider.turn().toolCall("s1", "shell", "{}").finish(FinishReason.TOOL_USE)))
        val bridge = bridgeFor(this, provider, listOf(shell))
        val events = collectUntilEnd(bridge, this) {
            bridge.startSession("p1", "demo", ProjectKind.entries.first(), "lance le serveur", emptyList(), profile)
            running.await()
            assertTrue(bridge.steer("run-1", "et ajoute des logs"))
            assertFalse(bridge.steer("other", "x"))
            bridge.stopSession("run-1")
        }
        assertEquals(StopReason.USER, (events.last() as RuntimeEvent.SessionFailed).kind)
    }

    @Test fun emergencyStopEndsEveryRunAndIsResetForTheNextMission() = runBlocking {
        val running = CompletableDeferred<Unit>()
        val shell = object : com.jarves.mh.outlaw.tool.Tool {
            override val spec = com.jarves.mh.outlaw.core.ToolSpec("shell", "shell", "{}", ToolAccess.EXEC)
            override suspend fun preview(call: com.jarves.mh.outlaw.core.ToolCall, context: ToolContext) =
                com.jarves.mh.outlaw.tool.ApprovalPreview(ApprovalKind.COMMAND, "sh", "x")
            override suspend fun run(call: com.jarves.mh.outlaw.core.ToolCall, context: ToolContext): ToolOutcome { running.complete(Unit); awaitCancellation() }
        }
        val provider = FakeProvider(listOf(
            FakeProvider.turn().toolCall("s1", "shell", "{}").finish(FinishReason.TOOL_USE),
            FakeProvider.turn().text("re").finish(FinishReason.END_TURN),
        ))
        val bridge = bridgeFor(this, provider, listOf(shell))
        val events = collectUntilEnd(bridge, this) {
            bridge.startSession("p1", "demo", ProjectKind.entries.first(), "go", emptyList(), profile)
            running.await()
            bridge.emergencyStop()
        }
        val failed = events.last() as RuntimeEvent.SessionFailed
        assertEquals(StopReason.USER, failed.kind); assertTrue(failed.reason.contains("Arrêt d’urgence"))
        assertTrue(bridge.andon.isPulled)
        val next = collectUntilEnd(bridge, this) { bridge.startSession("p1", "demo", ProjectKind.entries.first(), "re", emptyList(), profile) }
        assertEquals("a new mission re-arms the cord", "SessionCompleted", next.last()::class.simpleName)
    }

    @Test fun respondToApprovalOnlyForwardsThePersonsTap() = runBlocking {
        val answers = mutableListOf<Pair<String, Boolean>>()
        val bridge = bridgeFor(this, FakeProvider(emptyList()), emptyList(), answers = answers)
        bridge.respondToApproval(ToolRequest(approvalId = "a1", sessionId = "run-1", toolName = "write_file", explanation = "", risk = RiskLevel.entries.first()), false)
        bridge.respondToApproval(ToolRequest(approvalId = "a2", sessionId = "run-1", toolName = "write_file", explanation = "", risk = RiskLevel.entries.first()), true)
        assertEquals(listOf("a1" to false, "a2" to true), answers)
    }

    @Test fun legacyProfilesMapToNativeConfigsOrNone() {
        assertEquals(ProviderId.ANTHROPIC, OutlawRuntimeBridge.configFor(ProviderProfile(ProviderKind.ANTHROPIC))?.id)
        assertEquals(ProviderId.OPENROUTER, OutlawRuntimeBridge.configFor(ProviderProfile(ProviderKind.LLM_ROUTER))?.id)
        assertEquals(ProviderId.DEEPSEEK, OutlawRuntimeBridge.configFor(ProviderProfile(ProviderKind.DEEPSEEK))?.id)
        assertEquals("a Claude subscription has no native API", null, OutlawRuntimeBridge.configFor(ProviderProfile(ProviderKind.CLAUDE)))
    }

    @Test fun steeringQueueDrainsInOrderIgnoresBlankAndStopsSoftly() {
        val c = RunControl("r")
        assertFalse(c.steer("   ")); assertTrue(c.steer("un")); assertTrue(c.steer(" deux "))
        assertEquals(2, c.pending.value)
        assertEquals(listOf("un", "deux"), c.drain()); assertEquals(0, c.pending.value); assertTrue(c.drain().isEmpty())
        assertFalse(c.stopRequested); c.requestStop(); assertTrue(c.stopRequested)
        assertTrue(SteeringText.forModel(listOf("a", "b")).endsWith("\na\nb"))
        val andon = Andon(); andon.pull("stop"); assertTrue(andon.isPulled); assertEquals("stop", andon.why); andon.reset(); assertFalse(andon.isPulled)
    }

    @Test fun systemPromptIsStableAndCarriesTheModeAndRole() {
        val a = SystemPrompt.full(null, SystemPrompt.projectPart(ctx, ProjectApprovalMode.DEMANDER, AgentRole.MAIN, "# Projet\nx"))
        val b = SystemPrompt.full(null, SystemPrompt.projectPart(ctx.copy(runId = "other"), ProjectApprovalMode.DEMANDER, AgentRole.MAIN, "# Projet\nx"))
        assertEquals("no run id, time or counter in the prefix", a, b)
        assertTrue(a.startsWith(SystemPrompt.OUTLAW_BASE)); assertTrue("/root/projects/demo" in a); assertTrue("« Demander »" in a)
        assertTrue(a.indexOf("# Approvals") < a.indexOf("# Projet"))
        val plan = SystemPrompt.projectPart(ctx, ProjectApprovalMode.PLAN, AgentRole.VERIFIER, "")
        assertTrue("« Plan »" in plan); assertTrue("# Role: verifier" in plan)
    }

    @Test fun taskKindPickerFollowsOverrideRoleModeFailureAndWords() {
        fun f(prompt: String, step: Int = 1, role: AgentRole = AgentRole.MAIN, mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
              first: TaskKind? = null, failed: Boolean = false, wrote: Boolean = false, override: TaskKind? = null) =
            TaskKindPicker.pick(TaskKindPicker.StepFacts(step, prompt, role, mode, first, failed, wrote, override))
        assertEquals(TaskKind.DEBUG, f("L'app plante au démarrage"))
        assertEquals(TaskKind.PLAN, f("Propose une architecture pour le cache"))
        assertEquals(TaskKind.EXPLORE, f("Explique-moi ce que fait ce module"))
        assertEquals(TaskKind.CHAT, f("salut, ça va ?"))
        assertEquals(TaskKind.EDIT, f("Ajoute un écran de réglages avec un bouton de déconnexion"))
        assertEquals(TaskKind.CRITIC, f("Ajoute x", role = AgentRole.CRITIC))
        assertEquals(TaskKind.PLAN, f("Ajoute x", mode = ProjectApprovalMode.PLAN))
        assertEquals(TaskKind.DEBUG, f("Ajoute x", step = 3, first = TaskKind.EDIT, failed = true))
        assertEquals(TaskKind.EDIT, f("Explique", step = 2, first = TaskKind.EXPLORE, wrote = true))
        assertEquals(TaskKind.SUMMARIZE, f("L'app plante", override = TaskKind.SUMMARIZE))
        assertEquals("high", TaskKindPicker.defaultThinking(TaskKind.DEBUG).effort)
        assertEquals(null, TaskKindPicker.defaultThinking(TaskKind.CHAT).effort)
    }

    @Test fun stoppingWhileTheEngineIsPreparedStillClosesTheTurn() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val bridge = OutlawRuntimeBridge(
            scope = this,
            factory = { _, _, _, _, _, _, _ -> entered.complete(Unit); awaitCancellation() },
            answers = { _, _ -> true },
            newRunId = { "run-1" },
        )
        val events = collectUntilEnd(bridge, this) {
            bridge.startSession("p1", "demo", ProjectKind.entries.first(), "salut", emptyList(), profile)
            withTimeout(5_000) { entered.await() }
            bridge.stopSession("run-1")
        }
        assertEquals("SessionStarted", events.first()::class.simpleName)
        assertEquals(StopReason.USER, (events.last() as RuntimeEvent.SessionFailed).kind)
    }

    @Test fun steeringTheRunNeverReadIsHandedBackToTheComposer() = runBlocking {
        val inner = FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(ProviderErrorKind.AUTH, "401"))))
        val offered = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        var controlsSeen: RunControls? = null
        val bridge = OutlawRuntimeBridge(
            scope = this,
            factory = { runId, _, _, _, _, controls, andon ->
                controlsSeen = controls
                val steering = object : com.jarves.mh.outlaw.provider.ModelProvider {
                    override val config = inner.config
                    override fun stream(request: com.jarves.mh.outlaw.core.ModelRequest): kotlinx.coroutines.flow.Flow<com.jarves.mh.outlaw.core.ModelEvent> = kotlinx.coroutines.flow.flow {
                        assertTrue(controls[runId]!!.steer("et ajoute un README"))   // typed while the model answers
                        emitAll(inner.stream(request))
                    }
                }
                val loop = OutlawAgentLoop(steering, ToolRegistry(emptyList()), ToolGate({ ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }),
                    { ProjectApprovalMode.AUTO }, PassthroughContext(), options = LoopOptions(controls = controls, andon = andon))
                NativeRun(loop, ctx.copy(runId = runId), ProjectApprovalMode.AUTO, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "anthropic"))
            },
            answers = { _, _ -> true },
            newRunId = { "run-1" },
            onUnreadSteering = { id, text -> offered += id to text },
        )
        val events = collectUntilEnd(bridge, this) { bridge.startSession("p1", "demo", ProjectKind.entries.first(), "salut", emptyList(), profile) }
        assertEquals(StopReason.AUTH, (events.last() as RuntimeEvent.SessionFailed).kind)
        assertEquals(listOf("run-1" to "et ajoute un README"), offered.toList())
        assertEquals("et ajoute un README", bridge.unreadSteering("run-1"))
        assertTrue(events.any { it is RuntimeEvent.RuntimeLog && it.title == OutlawAgentLoop.UNREAD_STEERING_TITLE })
        assertFalse("after the run, a steer is refused so the composer sends it as a new message", bridge.steer("run-1", "encore"))
        assertEquals(null, controlsSeen!!["run-1"])
    }

    @Test fun aStopBeforeTheRunIsDispatchedStillClosesTheTurn() = runBlocking {
        val provider = FakeProvider(listOf(FakeProvider.turn().text("jamais").finish(FinishReason.END_TURN)))
        val bridge = OutlawRuntimeBridge(
            scope = this,
            factory = { runId, _, _, _, _, controls, andon ->
                val loop = OutlawAgentLoop(provider, ToolRegistry(emptyList()), ToolGate({ ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }),
                    { ProjectApprovalMode.AUTO }, PassthroughContext(), options = LoopOptions(controls = controls, andon = andon))
                NativeRun(loop, ctx.copy(runId = runId), ProjectApprovalMode.AUTO, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "anthropic"))
            },
            answers = { _, _ -> true },
            newRunId = { "run-1" },
            // The run is dispatched on this test's own single thread: the stop below lands before its body ever starts.
            runContext = coroutineContext[kotlin.coroutines.ContinuationInterceptor]!!,
        )
        val events = collectUntilEnd(bridge, this) {
            bridge.startSession("p1", "demo", ProjectKind.entries.first(), "salut", emptyList(), profile)
            bridge.stopSession("run-1")
        }
        assertEquals("SessionStarted", events.first()::class.simpleName)
        assertEquals(StopReason.USER, (events.last() as RuntimeEvent.SessionFailed).kind)
    }
}
