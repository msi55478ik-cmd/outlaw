package com.jarves.mh.session

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.runtime.RuntimeBridge
import com.jarves.mh.runtime.StoppableStart
import com.jarves.mh.ui.AppUiState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * v21 — STOP critic R2: M1, agy answers the Stop itself (the usual case), so the turn ends through the engine while
 * agy's start (its whole run) is still unwinding; the next start, in any chat, must wait for it. S2, a stopped run's late
 * words never land in the next turn's run journal. N2, the abandoned ids are bounded. RED on 4df7677d (M1, S2, N2).
 */
class V21StopR2Test {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    /** Like agy: the first start holds the run; the bridge's own stop kills it, and its body unwinds [unwindMs] later. */
    private class AgyAnswersStop(private val unwindMs: Long) : RuntimeBridge {
        val starts = AtomicInteger(0)
        val bodyEnded = AtomicBoolean(false)
        @Volatile var bodyEndedAtSecondStart: Boolean? = null
        private val killed = AtomicBoolean(false)
        override val events: Flow<RuntimeEvent> = emptyFlow()
        override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String {
            val n = starts.incrementAndGet()
            if (n > 1) { bodyEndedAtSecondStart = bodyEnded.get(); return "s$n" }
            return StoppableStart.io(onStop = { killed.set(true) }) {
                try {
                    while (!killed.get()) delay(5)
                    delay(unwindMs) // process.waitFor(), the failure classification, the cleanup
                    "s1"
                } finally { bodyEnded.set(true) }
            }
        }
        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
        override suspend fun stopSession(sessionId: String) { killed.set(true) }
        override suspend fun stopActiveSession() { killed.set(true) }
    }

    /** A first run that ends normally ([finish]) and whose body then runs a [tailMs] cleanup (changedFiles, park…). */
    private class TailRuntime(private val tailMs: Long) : RuntimeBridge {
        val starts = AtomicInteger(0)
        val finish = AtomicBoolean(false)
        val bodyEnded = AtomicBoolean(false)
        @Volatile var bodyEndedAtSecondStart: Boolean? = null
        override val events: Flow<RuntimeEvent> = emptyFlow()
        override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String {
            val n = starts.incrementAndGet()
            if (n > 1) { bodyEndedAtSecondStart = bodyEnded.get(); return "s$n" }
            return StoppableStart.io(onStop = {}) {
                try {
                    while (!finish.get()) delay(5)
                    delay(tailMs)
                    "s1"
                } finally { bodyEnded.set(true) }
            }
        }
        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
        override suspend fun stopSession(sessionId: String) {}
        override suspend fun stopActiveSession() {}
    }

    private class Journal : RunTracker {
        private var n = 0
        val events: MutableMap<String, MutableList<RuntimeEvent>> = java.util.concurrent.ConcurrentHashMap()
        override fun turnStarted(session: ChatSession): String = "r${++n}".also { events[it] = java.util.Collections.synchronizedList(mutableListOf()) }
        override fun event(runId: String, event: RuntimeEvent) { events.getValue(runId) += event }
    }

    private class Host(val inner: FakeSessionHost, val rt: RuntimeBridge) : ChatSessionHost by inner, SessionManagerHooks by inner {
        override fun runtime(): RuntimeBridge = rt
    }

    private fun setup(rt: RuntimeBridge, runs: RunTracker = RunTracker.NONE): Triple<FakeSessionHost, ChatSessionManager, ChatSession> {
        val inner = FakeSessionHost(tmp.root)
        inner.app = AppUiState(agentKind = AgentKind.ANTIGRAVITY)
        val host = Host(inner, rt)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope, runs = runs, sessionFactory = { p, chatId, messages ->
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 }, stopGraceMs = 50L)
        })
        inner.manager = manager
        return Triple(inner, manager, manager.open(project, "c1", emptyList()))
    }

    private fun waitUntil(ms: Long, what: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(10)
        return what()
    }

    @Test fun agyAnswersTheStopItself_theNextStartInAnotherChatWaitsForTheStoppedBody() {
        val rt = AgyAnswersStop(unwindMs = 400)
        val (_, manager, chatA) = setup(rt)
        chatA.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts.get() == 1 })
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        assertTrue(chatA.stop())
        // agy's stopSession emits « Stopped by user » at once: the turn ends through the engine, not the grace.
        manager.dispatch(RuntimeEvent.SessionFailed("s1", "Stopped by user", StopReason.USER))
        assertFalse(chatA.state.value.isRunning)
        assertFalse("the stopped body is still unwinding", rt.bodyEnded.get())
        val chatB = manager.open(project, "c2", emptyList())
        chatB.startPrompt("deux", emptyList())
        assertTrue(waitUntil(3_000) { rt.starts.get() == 2 })
        assertEquals("the next engine start came only after the stopped run had unwound", true, rt.bodyEndedAtSecondStart)
        assertTrue(chatB.state.value.isRunning)
    }

    @Test fun aStoppedRunsLateWordsAreNotJournaledIntoTheNextRun() {
        val rt = AgyAnswersStop(unwindMs = 0)
        val journal = Journal()
        val (_, manager, chatA) = setup(rt, journal)
        chatA.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts.get() == 1 })
        // The engine never answered the Stop: the grace ends the turn here and « s1 » is abandoned (known id, or the
        // first announcement after the stop when its start never returned).
        assertTrue(chatA.stop())
        assertTrue(waitUntil(2_000) { !chatA.state.value.isRunning && rt.bodyEnded.get() })
        val chatB = manager.open(project, "c2", emptyList())
        chatB.startPrompt("deux", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts.get() == 2 })
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        manager.dispatch(RuntimeEvent.AssistantDelta("s1", "trop tard"))
        manager.dispatch(RuntimeEvent.SessionStarted("s2"))
        manager.dispatch(RuntimeEvent.AssistantDelta("s2", "bonjour"))
        manager.dispatch(RuntimeEvent.SessionCompleted("s2"))
        val runB = journal.events.getValue("r2").toList()
        assertTrue("nothing of the stopped run in turn « deux »'s journal: $runB", runB.none { it.sessionId == "s1" })
        assertTrue(runB.any { it is RuntimeEvent.SessionStarted && it.sessionId == "s2" })
        assertFalse(chatB.state.value.isRunning)
    }

    @Test fun theAbandonedIdsAreBounded_oldestFirst() {
        val s = StoppedRuns()
        repeat(StoppedRuns.ABANDONED_MAX + 6) { s.abandoned += "id$it" }
        assertEquals(StoppedRuns.ABANDONED_MAX, s.abandoned.size)
        assertFalse("id0" in s.abandoned)
        assertTrue("id${StoppedRuns.ABANDONED_MAX + 5}" in s.abandoned)
    }

    // STOP critic R3 M1: a Stop of a turn still waiting on an earlier run must not drop that run. RED on 83df5add.
    @Test fun aStopDuringTheWait_theNextStartStillWaitsForTheEarlierRun() {
        val rt = AgyAnswersStop(unwindMs = 1_500)
        val (_, manager, chatA) = setup(rt)
        chatA.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts.get() == 1 })
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        assertTrue(chatA.stop())
        manager.dispatch(RuntimeEvent.SessionFailed("s1", "Stopped by user", StopReason.USER))
        assertFalse(chatA.state.value.isRunning)
        val chatB = manager.open(project, "c2", emptyList())
        chatB.startPrompt("deux", emptyList())
        assertTrue(chatB.state.value.isRunning)
        // « ça ne s'arrête pas »: Stop while « deux » still waits for « un » to unwind.
        assertTrue(chatB.stop())
        assertTrue(waitUntil(2_000) { !chatB.state.value.isRunning })
        assertFalse("« un » is still unwinding", rt.bodyEnded.get())
        chatB.startPrompt("trois", emptyList())
        assertTrue(waitUntil(6_000) { rt.starts.get() == 2 })
        assertEquals("« trois » started its engine only after « un » had unwound", true, rt.bodyEndedAtSecondStart)
    }

    // STOP critic R3 S4(b): no Stop at all — a run that ended normally but whose body still cleans up is waited for too.
    @Test fun aNormalEnd_theNextStartWaitsForTheBodysTail() {
        val rt = TailRuntime(tailMs = 400)
        val (_, manager, chatA) = setup(rt)
        chatA.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts.get() == 1 })
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        rt.finish.set(true)
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertFalse(chatA.state.value.isRunning)
        assertFalse(rt.bodyEnded.get())
        chatA.startPrompt("deux", emptyList())
        assertTrue(waitUntil(3_000) { rt.starts.get() == 2 })
        assertEquals(true, rt.bodyEndedAtSecondStart)
    }

    // STOP critic R3 S4(c): the stopped run never told its id; it announces itself while the next turn waits for it.
    @Test fun aStoppedRunWithNoKnownId_itsAnnouncementIsNotJournaledIntoTheNextRun() {
        val rt = AgyAnswersStop(unwindMs = 600)
        val journal = Journal()
        val (_, manager, chatA) = setup(rt, journal)
        chatA.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts.get() == 1 })
        assertTrue(chatA.stop()) // no SessionStarted yet: after the grace, the run's id is unknown
        assertTrue(waitUntil(2_000) { !chatA.state.value.isRunning })
        val chatB = manager.open(project, "c2", emptyList())
        chatB.startPrompt("deux", emptyList())
        assertEquals("« deux » waits for « un »", 1, rt.starts.get())
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        manager.dispatch(RuntimeEvent.AssistantDelta("s1", "trop tard"))
        assertTrue(waitUntil(3_000) { rt.starts.get() == 2 })
        manager.dispatch(RuntimeEvent.SessionStarted("s2"))
        manager.dispatch(RuntimeEvent.SessionCompleted("s2"))
        val runB = journal.events.getValue("r2").toList()
        assertTrue("nothing of « un » in « deux »'s journal: $runB", runB.none { it.sessionId == "s1" })
        assertTrue(runB.any { it is RuntimeEvent.SessionStarted && it.sessionId == "s2" })
    }
}
