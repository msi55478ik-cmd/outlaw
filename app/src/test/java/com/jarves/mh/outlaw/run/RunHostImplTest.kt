package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * H6a RunHost: submit/queue/slots, sequenced journal + replay, PARKED and the 600 s refusal, and process death
 * (a second host on the same journal = the next process): RUNNING resumes without re-sending an acknowledged prompt,
 * PARKED asks again (the old ask is refused, never allowed), QUEUED stays queued.
 */
class RunHostImplTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }

    /** A scripted engine: records starts/resumes/stops; the test drives its events through [emits]. */
    private class FakeEngine(override val id: EngineId = EngineId.OUTLAW) : EngineAdapter {
        val starts = CopyOnWriteArrayList<String>()
        val resumes = CopyOnWriteArrayList<Pair<String, String>>()
        val stops = CopyOnWriteArrayList<String>()
        val emits = java.util.concurrent.ConcurrentHashMap<String, suspend (RuntimeEvent) -> Unit>()
        override suspend fun start(spec: RunSpec, emit: suspend (RuntimeEvent) -> Unit): String {
            starts += spec.runId; emits[spec.runId] = emit; return "sess-" + spec.runId
        }
        override suspend fun resume(runId: String, engineSessionId: String, emit: suspend (RuntimeEvent) -> Unit): Boolean {
            resumes += runId to engineSessionId; emits[runId] = emit; return true
        }
        override suspend fun stop(runId: String) { stops += runId; emits[runId]?.invoke(RuntimeEvent.SessionFailed(runId, "Arrêté", com.jarves.mh.model.StopReason.USER)) }
        suspend fun emit(runId: String, e: RuntimeEvent) = emits.getValue(runId).invoke(e)
    }

    private fun spec(id: String, chat: String = "c-$id") = RunSpec(id, EngineId.OUTLAW, "p", chat, "Ajoute un test", ProjectApprovalMode.DEMANDER)

    private fun waitUntil(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(5)
        assertTrue("timed out", what())
    }

    private fun host(refused: MutableList<String> = mutableListOf(), parkMs: Long = 600_000, max: Int = 2) =
        RunHostImpl(FileRunJournal(tmp.root), scope(), maxLive = max, parkTimeoutMs = parkMs, refuseApproval = { refused += it })

    @Test fun aRunIsJournaledInOrder_endsDone_andReplaysExactlyOnceFromAnySeq() = runBlocking {
        val h = host(); val e = FakeEngine(); h.register(e)
        h.submit(spec("r1"))
        waitUntil { e.starts.size == 1 && h.status("r1")?.state == RunState.RUNNING }
        e.emit("r1", RuntimeEvent.SessionStarted("s"))
        e.emit("r1", RuntimeEvent.ToolStarted("s", "read_file", "a.kt"))
        e.emit("r1", RuntimeEvent.AssistantDelta("s", "fini"))
        e.emit("r1", RuntimeEvent.SessionCompleted("s"))
        assertEquals(RunState.DONE, h.status("r1")!!.state)
        assertEquals(4L, h.status("r1")!!.lastSeq)
        assertEquals(1, h.status("r1")!!.step)
        val all = withTimeout(5_000) { h.events("r1").toList() }
        assertEquals(listOf(1L, 2L, 3L, 4L), all.map { it.seq })
        assertEquals(listOf(3L, 4L), withTimeout(5_000) { h.events("r1", afterSeq = 2).toList() }.map { it.seq })
        assertFalse(h.hasLiveWork)
    }

    @Test fun aLiveReader_getsReplayThenLive_withNoGapAndNoDuplicate() = runBlocking {
        val h = host(); val e = FakeEngine(); h.register(e)
        h.submit(spec("r1"))
        waitUntil { e.starts.size == 1 }
        e.emit("r1", RuntimeEvent.SessionStarted("s"))
        val got = CompletableDeferred<List<SequencedEvent>>()
        val reader = scope().launch { got.complete(h.events("r1").toList()) }
        Thread.sleep(50)
        e.emit("r1", RuntimeEvent.AssistantDelta("s", "a"))
        e.emit("r1", RuntimeEvent.SessionCompleted("s"))
        assertEquals(listOf(1L, 2L, 3L), withTimeout(5_000) { got.await() }.map { it.seq })
        reader.cancel()
    }

    @Test fun atMostMaxLiveRunsAtOnce_theRestQueueAndStartWhenOneEnds() = runBlocking {
        val h = host(max = 2); val e = FakeEngine(); h.register(e)
        h.submit(spec("a")); h.submit(spec("b")); h.submit(spec("c"))
        waitUntil { e.starts.size == 2 }
        assertEquals(RunState.QUEUED, h.status("c")!!.state)
        e.emit("a", RuntimeEvent.SessionCompleted("s"))
        waitUntil { e.starts.size == 3 }
        assertEquals(listOf("a", "b", "c"), e.starts.toList())
    }

    @Test fun cancellingAQueuedRun_neverStartsIt() = runBlocking {
        val h = host(max = 1); val e = FakeEngine(); h.register(e)
        h.submit(spec("a")); h.submit(spec("b"))
        waitUntil { e.starts.size == 1 }
        h.cancel("b")
        assertEquals(RunState.CANCELLED, h.status("b")!!.state)
        e.emit("a", RuntimeEvent.SessionCompleted("s"))
        Thread.sleep(100)
        assertEquals(listOf("a"), e.starts.toList())
    }

    @Test fun anApprovalParksTheRun_andWithoutAnAnswerItIsRefusedAfterTheTimeout_neverAllowed() = runBlocking {
        val refused = CopyOnWriteArrayList<String>()
        val h = host(refused, parkMs = 150); val e = FakeEngine(); h.register(e)
        h.submit(spec("r1"))
        waitUntil { e.starts.size == 1 }
        e.emit("r1", RuntimeEvent.SessionStarted("s"))
        e.emit("r1", RuntimeEvent.ToolRequested("s", ToolRequest("ask-1", "s", "shell", "rm", risk = RiskLevel.HIGH)))
        assertEquals(RunState.PARKED, h.status("r1")!!.state)
        assertTrue("keeps its slot", h.liveRuns().any { it.spec.runId == "r1" })
        waitUntil { refused.isNotEmpty() }
        assertEquals(listOf("ask-1"), refused.toList())
        waitUntil { h.status("r1")!!.state == RunState.RUNNING }
    }

    @Test fun anAnswerBeforeTheTimeout_cancelsTheRefusal() = runBlocking {
        val refused = CopyOnWriteArrayList<String>()
        val h = host(refused, parkMs = 150); val e = FakeEngine(); h.register(e)
        h.submit(spec("r1"))
        waitUntil { e.starts.size == 1 }
        h.setParked("r1", listOf("ask-1"))
        assertEquals(RunState.PARKED, h.status("r1")!!.state)
        h.setParked("r1", emptyList())
        Thread.sleep(400)
        assertTrue(refused.isEmpty())
        assertEquals(RunState.RUNNING, h.status("r1")!!.state)
    }

    @Test fun processDeath_runningRunResumes_withoutResendingTheAcknowledgedPrompt_andSeqGoesOn() = runBlocking {
        val h1 = host(); val e1 = FakeEngine(); h1.register(e1)
        h1.submit(spec("r1"))
        waitUntil { e1.starts.size == 1 && h1.status("r1")?.state == RunState.RUNNING }
        e1.emit("r1", RuntimeEvent.SessionStarted("s"))
        e1.emit("r1", RuntimeEvent.AssistantDelta("s", "je lis"))
        scopes.first().cancel() // the process dies

        val h2 = host(); val e2 = FakeEngine(); h2.register(e2)
        val plan = h2.loadOnStart()
        assertEquals(listOf(RecoveryAction.RESUME), plan.map { it.action })
        h2.applyRecovery(plan)
        waitUntil { e2.resumes.size == 1 }
        assertEquals("r1" to "sess-r1", e2.resumes.single())
        assertTrue("the prompt is never sent again", e2.starts.isEmpty())
        e2.emit("r1", RuntimeEvent.SessionCompleted("s"))
        assertEquals(RunState.DONE, h2.status("r1")!!.state)
        assertEquals(listOf(1L, 2L, 3L), h2.journal.eventsAfterNow("r1", 0).map { it.seq })
    }

    @Test fun processDeath_beforeTheEngineAcknowledged_sendsThePromptOnce() = runBlocking {
        val h1 = host(); val e1 = FakeEngine(); h1.register(e1)
        h1.submit(spec("r1"))
        waitUntil { e1.starts.size == 1 }
        scopes.first().cancel()
        val h2 = host(); val e2 = FakeEngine(); h2.register(e2)
        h2.applyRecovery(h2.loadOnStart())
        waitUntil { e2.starts.size == 1 }
        assertTrue(e2.resumes.isEmpty())
    }

    @Test fun processDeath_parkedRunAsksAgain_theOldAskIsRefused_neverAllowed() = runBlocking {
        val h1 = host(); val e1 = FakeEngine(); h1.register(e1)
        h1.submit(spec("r1"))
        waitUntil { e1.starts.size == 1 && h1.status("r1")?.state == RunState.RUNNING }
        e1.emit("r1", RuntimeEvent.SessionStarted("s"))
        e1.emit("r1", RuntimeEvent.ToolRequested("s", ToolRequest("ask-old", "s", "write_file", "w", risk = RiskLevel.REVIEW)))
        assertEquals(RunState.PARKED, h1.status("r1")!!.state)
        scopes.first().cancel()

        val refused = CopyOnWriteArrayList<String>()
        val h2 = host(refused); val e2 = FakeEngine(); h2.register(e2)
        val plan = h2.loadOnStart()
        assertEquals(RecoveryAction.REASK, plan.single().action)
        h2.applyRecovery(plan)
        waitUntil { e2.resumes.size == 1 }
        assertTrue("old ask refused (deny only)", "ask-old" in refused)
        assertEquals(RunState.RUNNING, h2.status("r1")!!.state)
        assertTrue(h2.engineRecord("r1").parkedApprovalIds.isEmpty())
    }

    @Test fun processDeath_queuedStaysQueued_untilItsEngineIsThere() = runBlocking {
        val h1 = host(max = 1); val e1 = FakeEngine(); h1.register(e1)
        h1.submit(spec("a")); h1.submit(spec("b"))
        waitUntil { e1.starts.size == 1 }
        e1.emit("a", RuntimeEvent.SessionStarted("s"))
        scopes.first().cancel()
        val h2 = host(max = 1)
        val plan = h2.loadOnStart()
        assertEquals(mapOf("a" to RecoveryAction.RESUME, "b" to RecoveryAction.KEEP_QUEUED), plan.associate { it.status.spec.runId to it.action })
        assertEquals(RunState.QUEUED, h2.status("b")!!.state)
        val e2 = FakeEngine()
        h2.register(e2)
        h2.applyRecovery(plan)
        waitUntil { e2.resumes.size == 1 }
        assertTrue("b waits for the slot", e2.starts.isEmpty())
        e2.emit("a", RuntimeEvent.SessionCompleted("s"))
        waitUntil { e2.starts == listOf("b") }
    }

    @Test fun aChatTurn_isTracked_andAfterProcessDeathTheResumedTurnIsTheSameRun() = runBlocking {
        val h1 = host()
        val id = h1.track(spec("", chat = "chat-1").copy(engine = EngineId.CLAUDE_CODE))
        h1.record(id, RuntimeEvent.SessionStarted("claude-sess"))
        h1.record(id, RuntimeEvent.AssistantDelta("claude-sess", "npm test…"))
        assertEquals(RunState.RUNNING, h1.status(id)!!.state)
        scopes.first().cancel()

        val h2 = host()
        val plan = h2.loadOnStart()
        assertEquals(RecoveryAction.RESUME, plan.single().action)
        assertTrue(plan.single().engine.promptAcknowledged)
        h2.applyRecovery(plan) { true } // the chat layer queued the resume turn
        val resumed = h2.track(spec("", chat = "chat-1").copy(engine = EngineId.CLAUDE_CODE))
        assertEquals(id, resumed)
        h2.record(resumed, RuntimeEvent.SessionCompleted("claude-sess"))
        h2.finishTracked(resumed, completed = true)
        assertEquals(RunState.DONE, h2.status(id)!!.state)
        assertEquals(listOf(1L, 2L, 3L), h2.journal.eventsAfterNow(id, 0).map { it.seq })
    }

    @Test fun aStoppedChatTurnEndsCancelled_andIsNeverResumed() = runBlocking {
        val h1 = host()
        val id = h1.track(spec("", chat = "c").copy(engine = EngineId.ANTIGRAVITY))
        h1.record(id, RuntimeEvent.SessionFailed("s", "Arrêté", com.jarves.mh.model.StopReason.USER))
        assertEquals(RunState.CANCELLED, h1.status(id)!!.state)
        scopes.first().cancel()
        assertTrue(host().loadOnStart().isEmpty())
    }

    // ---- RV-H6a MUST 1: recovery routed by origin; nothing unclaimed stays QUEUED ------------------------------------

    @Test fun rvH6aMust1_aNativeChatTurn_isRecoveredAsAChatTurn_notAsANativeSubmittedRun() = runBlocking {
        val h1 = host()
        val id = h1.track(spec("", chat = "chat-n")) // engine OUTLAW: h1b's « Outlaw » chat turn
        h1.record(id, RuntimeEvent.SessionStarted("n"))
        scopes.first().cancel()
        val plan = host().loadOnStart()
        assertTrue("the persisted marker says chat turn", plan.single().engine.chatTurn)
        assertEquals(EngineId.OUTLAW, plan.single().status.spec.engine)
    }

    @Test fun rvH6aMust1_aChatTurnTheChatCannotTake_endsFailedPersisted_andIsNeverRecoveredAgain() = runBlocking {
        val h1 = host()
        val refusedOld = mutableListOf<String>()
        val id = h1.track(spec("", chat = "chat-x").copy(engine = EngineId.CLAUDE_CODE))
        h1.record(id, RuntimeEvent.SessionStarted("s"))
        h1.record(id, RuntimeEvent.ToolRequested("s", ToolRequest("ask-1", "s", "write_file", "w", risk = RiskLevel.REVIEW)))
        scopes.first().cancel()

        val h2 = host(refusedOld)
        val plan = h2.loadOnStart()
        assertTrue(h2.hasLiveWork)
        h2.applyRecovery(plan) { false } // project gone / nothing to resend
        assertEquals(RunState.FAILED, h2.status(id)!!.state)
        assertEquals(RunTexts().interruptedByRestart, h2.status(id)!!.detail)
        assertFalse("nothing pins the foreground service", h2.hasLiveWork)
        assertTrue("the old ask is refused, never allowed", "ask-1" in refusedOld)
        assertEquals(RunState.FAILED, FileRunJournal(tmp.root).loadNow().single { it.spec.runId == id }.state)
        assertTrue("never recovered again", host().loadOnStart().isEmpty())
    }

    @Test fun rvH6aMust1_aSubmittedRunWhoseEngineNeverRegisters_endsFailedAfterTheClaimWindow() = runBlocking {
        val h1 = host(); val e1 = FakeEngine(); h1.register(e1)
        h1.submit(spec("r1"))
        waitUntil { e1.starts.size == 1 }
        e1.emit("r1", RuntimeEvent.SessionStarted("s"))
        scopes.first().cancel()

        val h2 = RunHostImpl(FileRunJournal(tmp.root), scope(), recoveryClaimMs = 300)
        assertFalse("no chat turn to hand over", h2.recover())
        assertEquals("no adapter yet: it waits for one", RunState.QUEUED, h2.status("r1")!!.state)
        assertTrue(h2.hasLiveWork)
        waitUntil { h2.status("r1")!!.state == RunState.FAILED }
        assertEquals(RunTexts().interruptedByRestart, h2.status("r1")!!.detail)
        assertFalse(h2.hasLiveWork)
        waitUntil { FileRunJournal(tmp.root).loadNow().single { it.spec.runId == "r1" }.state == RunState.FAILED }
        assertTrue("never recovered again", host().loadOnStart().isEmpty())
    }

    @Test fun rvH6aMust1_aChatTurnNoViewModelEverTakes_endsFailedAfterTheClaimWindow() = runBlocking {
        val h1 = host()
        val id = h1.track(spec("", chat = "chat-v")) // a native « Outlaw » chat turn
        h1.record(id, RuntimeEvent.SessionStarted("n"))
        scopes.first().cancel()

        val h2 = RunHostImpl(FileRunJournal(tmp.root), scope(), recoveryClaimMs = 300)
        assertTrue("offered to the chat layer, whatever the engine", h2.recover())
        waitUntil { h2.status(id)!!.state == RunState.FAILED }
        assertFalse(h2.hasLiveWork)
        assertTrue("a late chat layer finds nothing to take", RunHostImpl.takeChatRecoveries().none { it.status.spec.runId == id })
        // end() publishes FAILED in memory just before it persists it: wait for the disk before reading it as the next process.
        waitUntil { FileRunJournal(tmp.root).loadNow().single { it.spec.runId == id }.state == RunState.FAILED }
        assertTrue(host().loadOnStart().isEmpty())
    }

    @Test fun rvH6aMust1_aSubmittedRunWhoseEngineRegistersInTime_resumes() = runBlocking {
        val h1 = host(); val e1 = FakeEngine(); h1.register(e1)
        h1.submit(spec("r1"))
        waitUntil { e1.starts.size == 1 }
        e1.emit("r1", RuntimeEvent.SessionStarted("s"))
        scopes.first().cancel()
        val h2 = host()
        h2.applyRecovery(h2.loadOnStart())
        val e2 = FakeEngine()
        h2.registerAndRecover(e2)
        waitUntil { e2.resumes.size == 1 }
        assertEquals(RunState.RUNNING, h2.status("r1")!!.state)
    }

    // ---- RV-H6a SHOULD 6 -----------------------------------------------------------------------------------------

    @Test fun rvH6aShould6_stopAll_endsARecoveredChatTurnWaitingInTheQueue_andDropsItsResumeTurn() = runBlocking {
        val h1 = host()
        val id = h1.track(spec("", chat = "chat-q").copy(engine = EngineId.ANTIGRAVITY))
        h1.record(id, RuntimeEvent.SessionStarted("s"))
        scopes.first().cancel()
        val h2 = host()
        val dropped = mutableListOf<String>()
        h2.onRecoveredChatCancelled = { dropped += it }
        h2.applyRecovery(h2.loadOnStart()) { true } // queued « En file » in its chat, not started yet
        assertTrue(h2.hasLiveWork)
        h2.cancelAll()
        assertEquals(RunState.CANCELLED, h2.status(id)!!.state)
        assertEquals(listOf("chat-q"), dropped)
        assertFalse(h2.hasLiveWork)
    }

    // ---- RV-H6a2 MUST 1: pump() never starts a recovering run; the deadline ends an untaken chat recovery ----------

    /** A native « Outlaw » chat turn cut by process death, recovered by a fresh host on the same journal. */
    private fun recoveredNativeChatTurn(chat: String, claimMs: Long = 600_000): Pair<RunHostImpl, String> {
        val h1 = host()
        val id = h1.track(spec("", chat = chat))
        h1.record(id, RuntimeEvent.SessionStarted("n"))
        scopes.first().cancel()
        val h2 = RunHostImpl(FileRunJournal(tmp.root), scope(), recoveryClaimMs = claimMs)
        assertTrue("offered to the chat layer", h2.recover())
        return h2 to id
    }

    @Test fun rvH6a2Must1_aRecoveredNativeChatTurn_isNotStartedWhenItsAdapterRegisters_andWaitsForItsChat() = runBlocking {
        val (h2, id) = recoveredNativeChatTurn("chat-a")
        val e = FakeEngine(EngineId.OUTLAW)
        h2.registerAndRecover(e) // W1 registers OutlawEngineAdapter this way
        assertEquals("still waiting for its chat", RunState.QUEUED, h2.status(id)!!.state)
        Thread.sleep(150)
        assertTrue("never started by the adapter (original prompt, no history)", e.starts.isEmpty())
        assertTrue(e.resumes.isEmpty())
        h2.applyRecovery(RunHostImpl.takeChatRecoveries().filter { it.status.spec.runId == id }) { true }
        assertEquals("taken by its chat, still « En file »", RunState.QUEUED, h2.status(id)!!.state)
        assertEquals("the chat's resumed turn IS the recovered run", id, h2.track(spec("", chat = "chat-a")))
        assertEquals(RunState.STARTING, h2.status(id)!!.state)
        assertTrue(e.starts.isEmpty())
    }

    @Test fun rvH6a2Must1_aRecoveredNativeChatTurn_isNotStartedWhenAnotherRunEnds() = runBlocking {
        val (h2, id) = recoveredNativeChatTurn("chat-b")
        val e = FakeEngine(EngineId.OUTLAW)
        h2.register(e)
        h2.submit(spec("r2"))
        waitUntil { e.starts.contains("r2") }
        h2.cancel("r2") // end() -> pump()
        waitUntil { h2.status("r2")!!.state.terminal }
        h2.pump()
        Thread.sleep(150)
        assertEquals(RunState.QUEUED, h2.status(id)!!.state)
        assertEquals("only the submitted run was started", listOf("r2"), e.starts.toList())
        assertTrue(e.resumes.isEmpty())
    }

    @Test fun rvH6a2Must1_anUntakenChatRecovery_endsFailedAfterTheClaimWindow_evenWithItsAdapterRegistered() = runBlocking {
        val (h2, id) = recoveredNativeChatTurn("chat-c", claimMs = 300)
        val e = FakeEngine(EngineId.OUTLAW)
        h2.registerAndRecover(e) // no chat layer ever takes it
        waitUntil { h2.status(id)!!.state == RunState.FAILED }
        assertEquals(RunTexts().interruptedByRestart, h2.status(id)!!.detail)
        assertTrue(e.starts.isEmpty())
        assertFalse("nothing pins the foreground service", h2.hasLiveWork)
        waitUntil { FileRunJournal(tmp.root).loadNow().single { it.spec.runId == id }.state == RunState.FAILED }
        assertTrue("never recovered again", host().loadOnStart().isEmpty())
    }

    @Test fun rvH6a2Must1_aRecoveredSubmittedRun_isNeverStartedFreshByPump_onlyResumed() = runBlocking {
        val h1 = host(); val e1 = FakeEngine(); h1.register(e1)
        h1.submit(spec("r1"))
        waitUntil { e1.starts.size == 1 }
        e1.emit("r1", RuntimeEvent.SessionStarted("s"))
        scopes.first().cancel()
        val h2 = host()
        h2.applyRecovery(h2.loadOnStart()) // no adapter yet: it waits
        val e2 = FakeEngine()
        h2.register(e2) // plain register: no recovery drain
        h2.pump()
        assertEquals("not started with resume=false", RunState.QUEUED, h2.status("r1")!!.state)
        Thread.sleep(150)
        assertTrue("the acknowledged prompt is never re-sent", e2.starts.isEmpty())
        h2.registerAndRecover(e2)
        waitUntil { e2.resumes.size == 1 }
        assertEquals(listOf("r1" to "sess-r1"), e2.resumes.toList())
        assertTrue(e2.starts.isEmpty())
        assertEquals(RunState.RUNNING, h2.status("r1")!!.state)
    }
}
