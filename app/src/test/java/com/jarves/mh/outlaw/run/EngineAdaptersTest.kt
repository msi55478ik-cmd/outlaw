package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.agent.AgentLoop
import com.jarves.mh.outlaw.agent.NativeRun
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.agent.RunResult
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.run.adapters.CliEngineAdapter
import com.jarves.mh.outlaw.run.adapters.CliLauncher
import com.jarves.mh.outlaw.run.adapters.OutlawEngineAdapter
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.runtime.RuntimeBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * H6a adapters: the native engine's transcript is saved at step boundaries and a resume after process death reads it —
 * the prompt is never sent again and a call that waited for approval comes back "not done" (asked again, never replayed);
 * a CLI engine's resume continues its session with the resume prompt, never the original one.
 */
class EngineAdaptersTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()
    @After fun tearDown() { scopes.forEach { it.cancel() } }
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }

    private val spec = RunSpec("r1", EngineId.OUTLAW, "p", "c", "Ajoute un test", ProjectApprovalMode.DEMANDER)

    private fun waitUntil(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(5)
        assertTrue("timed out", what())
    }

    /** Step 1 reads a file; step 2 asks to write one and waits for the person (forever: the process dies there). */
    private class ParkingLoop : AgentLoop {
        val inputs = CopyOnWriteArrayList<RunInput>()
        val parked = CompletableDeferred<Unit>()
        override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
            inputs += input
            val read = ToolCall("c1", "read_file", "{\"path\":\"a.kt\"}")
            val write = ToolCall("c2", "write_file", "{\"path\":\"a.kt\"}")
            emit(EngineEvent.RunStarted(input.runId))
            emit(EngineEvent.StepStarted(input.runId, 1))
            emit(EngineEvent.Text(input.runId, "Je lis a.kt."))
            emit(EngineEvent.ToolStarted(input.runId, read, "a.kt"))
            emit(EngineEvent.ToolFinished(input.runId, read, "12 lignes", failed = false))
            emit(EngineEvent.StepStarted(input.runId, 2))
            emit(EngineEvent.Text(input.runId, "J'écris le test."))
            emit(EngineEvent.AwaitingApproval(input.runId, write, "écrire a.kt"))
            parked.complete(Unit)
            awaitCancellation()
        }
    }

    private fun nativeRun(loop: AgentLoop) = NativeRun(
        loop = loop,
        context = ToolContext("r1", "p", "p", tmp.root, "/home/p"),
        startMode = ProjectApprovalMode.DEMANDER,
        config = ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "gemini"),
    )

    @Test fun native_processDeathWhileParked_resumesFromTheJournalTranscript_neverResendsThePrompt_neverReplaysTheApproval() = runBlocking {
        val journal = FileRunJournal(tmp.root)
        val loop1 = ParkingLoop()
        val s1 = scope()
        val a1 = OutlawEngineAdapter(s1, journal, { nativeRun(loop1) }, { spec })
        val events1 = CopyOnWriteArrayList<RuntimeEvent>()
        a1.start(spec) { events1 += it }
        withTimeout(5_000) { loop1.parked.await() }
        // At the step-2 boundary the transcript holds step 1 exactly.
        val atBoundary = FileRunJournal(tmp.root).loadTranscript("r1")
        assertEquals(ModelMessage.User("Ajoute un test"), atBoundary.first())
        assertTrue(atBoundary.any { it is ModelMessage.ToolReply && it.callId == "c1" && it.content == "12 lignes" })
        val boundary = java.io.File(tmp.root, "r1/transcript.jsonl").readText()
        s1.cancel() // the run is torn down while parked
        waitUntil { events1.any { it is RuntimeEvent.SessionFailed } }

        val loop2 = ParkingLoop()
        val a2 = OutlawEngineAdapter(scope(), FileRunJournal(tmp.root), { nativeRun(loop2) }, { spec })
        assertTrue(a2.resume("r1", "r1") { })
        waitUntil { loop2.inputs.isNotEmpty() }
        val input = loop2.inputs.single()
        assertEquals(CliEngineAdapter.RESUME_PROMPT, input.prompt)
        assertEquals("the acknowledged prompt is in the history once, never sent again", 1,
            input.history.count { it is ModelMessage.User && it.text == "Ajoute un test" })
        val reply = input.history.filterIsInstance<ModelMessage.ToolReply>().single { it.callId == "c2" }
        assertTrue("the waiting call is not done (asked again, not replayed)", reply.isError && reply.content == OutlawEngineAdapter.NOT_DONE)
        assertTrue(input.history.filterIsInstance<ModelMessage.Assistant>().any { a -> a.toolCalls.any { it.id == "c2" } })

        // A hard kill (no finally ran): the journal holds the step boundary only; the resume starts from there.
        java.io.File(tmp.root, "r1/transcript.jsonl").writeText(boundary)
        val loop3 = ParkingLoop()
        val a3 = OutlawEngineAdapter(scope(), FileRunJournal(tmp.root), { nativeRun(loop3) }, { spec })
        assertTrue(a3.resume("r1", "r1") { })
        waitUntil { loop3.inputs.isNotEmpty() }
        val h = loop3.inputs.single().history
        assertEquals(1, h.count { it is ModelMessage.User && it.text == "Ajoute un test" })
        assertTrue("nothing approved, nothing replayed", h.none { it is ModelMessage.ToolReply && it.callId == "c2" && !it.isError })
    }

    /** ONE step: c1 (exec) ran and finished, c2 waits for the person; c3 had started and was cut (MUST 2, RV-H6a). */
    private class OneStepLoop(private val withCut: Boolean = false) : AgentLoop {
        val inputs = CopyOnWriteArrayList<RunInput>()
        val parked = CompletableDeferred<Unit>()
        override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
            inputs += input
            val exec = ToolCall("c1", "exec", "{\"cmd\":\"npm install left-pad\"}")
            val write = ToolCall("c2", "write_file", "{\"path\":\"a.kt\"}")
            val cut = ToolCall("c3", "exec", "{\"cmd\":\"npm test\"}")
            emit(EngineEvent.RunStarted(input.runId))
            emit(EngineEvent.StepStarted(input.runId, 1))
            emit(EngineEvent.Text(input.runId, "J'installe puis j'écris."))
            emit(EngineEvent.ToolStarted(input.runId, exec, "npm install"))
            emit(EngineEvent.ToolFinished(input.runId, exec, "1 paquet ajouté", failed = false))
            if (withCut) emit(EngineEvent.ToolStarted(input.runId, cut, "npm test"))
            emit(EngineEvent.AwaitingApproval(input.runId, write, "écrire a.kt"))
            parked.complete(Unit)
            awaitCancellation()
        }
    }

    @Test fun native_hardKillMidStep_aCallThatAlreadyRanIsInTheResumeHistoryOnce_neverReExecuted() = runBlocking {
        val loop1 = OneStepLoop(withCut = true)
        val s1 = scope()
        OutlawEngineAdapter(s1, FileRunJournal(tmp.root), { nativeRun(loop1) }, { spec }).start(spec) { }
        withTimeout(5_000) { loop1.parked.await() }
        // SIGKILL: no finally runs — the next process sees exactly what is on disk at this moment.
        val onDisk = java.io.File(tmp.root, "r1/transcript.jsonl").readText()
        // RV-H6a2 SHOULD 1: wait for the teardown (the adapter's NonCancellable finally) BEFORE restoring the SIGKILL snapshot.
        s1.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
        java.io.File(tmp.root, "r1/transcript.jsonl").writeText(onDisk)

        val loop2 = OneStepLoop()
        assertTrue(OutlawEngineAdapter(scope(), FileRunJournal(tmp.root), { nativeRun(loop2) }, { spec }).resume("r1", "r1") { })
        waitUntil { loop2.inputs.isNotEmpty() }
        val h = loop2.inputs.single().history
        val replies = h.filterIsInstance<ModelMessage.ToolReply>()
        val c1 = replies.filter { it.callId == "c1" }
        assertEquals("the call that ran is in the history exactly once, with its real reply: $h", 1, c1.size)
        assertTrue(!c1.single().isError && c1.single().content == "1 paquet ajouté")
        assertEquals(1, h.filterIsInstance<ModelMessage.Assistant>().count { a -> a.toolCalls.any { it.id == "c1" } })
        assertEquals("the waiting call is not done, never approved", OutlawEngineAdapter.NOT_DONE, replies.single { it.callId == "c2" }.content)
        assertEquals("a call cut while running may have partly run", OutlawEngineAdapter.NOT_DONE_STARTED, replies.single { it.callId == "c3" }.content)
        assertEquals(1, h.count { it is ModelMessage.User && it.text == "Ajoute un test" })
    }

    @Test fun native_steeringReachesTheLoopsInbox_andAStopEndsTheRunAsAUserStop() = runBlocking {
        val got = CompletableDeferred<List<String>>()
        val loop = object : AgentLoop {
            override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
                emit(EngineEvent.RunStarted(input.runId))
                while (true) {
                    val s = input.steering!!.invoke()
                    if (s.isNotEmpty()) { got.complete(s); break }
                    kotlinx.coroutines.delay(5)
                }
                awaitCancellation()
            }
        }
        val a = OutlawEngineAdapter(scope(), FileRunJournal(tmp.root), { nativeRun(loop) }, { spec })
        val events = CopyOnWriteArrayList<RuntimeEvent>()
        a.start(spec) { events += it }
        waitUntil { events.isNotEmpty() }
        assertTrue(a.steer("r1", "utilise JUnit 5"))
        assertEquals(listOf("utilise JUnit 5"), withTimeout(5_000) { got.await() })
        a.stop("r1")
        waitUntil { events.any { it is RuntimeEvent.SessionFailed } }
        assertEquals(com.jarves.mh.model.StopReason.USER, (events.last() as RuntimeEvent.SessionFailed).kind)
    }

    @Test fun native_aFinishedRunSavesTheLoopsExactTranscript() = runBlocking {
        val exact = listOf(ModelMessage.User("Ajoute un test"), ModelMessage.Assistant("Fait."))
        val loop = object : AgentLoop {
            override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
                emit(EngineEvent.RunStarted(input.runId))
                emit(EngineEvent.RunEnded(input.runId, RunEnd.DONE))
                return RunResult(RunEnd.DONE, exact, steps = 1)
            }
        }
        val events = CopyOnWriteArrayList<RuntimeEvent>()
        OutlawEngineAdapter(scope(), FileRunJournal(tmp.root), { nativeRun(loop) }, { spec }).start(spec) { events += it }
        waitUntil { FileRunJournal(tmp.root).loadTranscript("r1") == exact }
        assertTrue(events.last() is RuntimeEvent.SessionCompleted)
    }

    @Test fun closeOpenCalls_answersEveryUnansweredCall_keepingOrder() {
        val t = listOf(
            ModelMessage.User("x"),
            ModelMessage.Assistant("", listOf(ToolCall("a", "read_file", "{}"), ToolCall("b", "shell", "{}"))),
            ModelMessage.ToolReply("a", "read_file", "ok", false),
            ModelMessage.User("suite"),
        )
        val out = OutlawEngineAdapter.closeOpenCalls(t)
        assertEquals(listOf("x", "", "a", "b", "suite"), out.map {
            when (it) { is ModelMessage.User -> it.text; is ModelMessage.Assistant -> it.text; is ModelMessage.ToolReply -> it.callId }
        })
        assertEquals(OutlawEngineAdapter.NOT_DONE, (out[3] as ModelMessage.ToolReply).content)
    }

    private class Bridge : RuntimeBridge {
        val flow = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
        override val events = flow
        val prompts = CopyOnWriteArrayList<String>()
        val stopped = CopyOnWriteArrayList<String>()
        override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String {
            prompts += prompt; return "cli-" + prompts.size
        }
        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
        override suspend fun stopSession(sessionId: String) { stopped += sessionId }
        override suspend fun stopActiveSession() { stopped += "active" }
    }

    @Test fun cli_forwardsTheBridgesEvents_resumesWithTheResumePrompt_andStopsItsSession() = runBlocking {
        val bridge = Bridge()
        val launches = CopyOnWriteArrayList<Triple<String, Boolean, String?>>()
        val launcher = CliLauncher { b, s, prompt, resume, sessionId ->
            launches += Triple(prompt, resume, sessionId)
            b.startSession(s.projectId, "p", ProjectKind.PROJECT, prompt, emptyList(), ProviderProfile(com.jarves.mh.model.ProviderKind.entries.first()))
        }
        val a = CliEngineAdapter(EngineId.CLAUDE_CODE, bridge, scope(), launcher)
        a.specFor = { spec.copy(engine = EngineId.CLAUDE_CODE) }
        val got = CopyOnWriteArrayList<RuntimeEvent>()
        assertEquals("cli-1", a.start(spec.copy(engine = EngineId.CLAUDE_CODE)) { got += it })
        bridge.flow.emit(RuntimeEvent.SessionStarted("cli-1"))
        bridge.flow.emit(RuntimeEvent.AssistantDelta("cli-1", "ok"))
        a.stop("r1")
        assertEquals(listOf("cli-1"), bridge.stopped.toList())
        bridge.flow.emit(RuntimeEvent.SessionFailed("cli-1", "Arrêté", com.jarves.mh.model.StopReason.USER))
        waitUntil { got.size == 3 }
        bridge.flow.emit(RuntimeEvent.AssistantDelta("cli-1", "late"))
        Thread.sleep(50)
        assertEquals("nothing after the end", 3, got.size)

        assertTrue(a.resume("r1", "claude-conv-7") { got += it })
        assertEquals(Triple(CliEngineAdapter.RESUME_PROMPT, true, "claude-conv-7"), launches.last())
        assertEquals(listOf("Ajoute un test", CliEngineAdapter.RESUME_PROMPT), bridge.prompts.toList())
    }
}
