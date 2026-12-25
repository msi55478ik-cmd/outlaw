package com.jarves.mh.session

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.runtime.RuntimeBridge
import com.jarves.mh.ui.AppUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** hf2: an engine that records what it was given (prompt and history) and never answers on its own. */
internal class Hf2RecordingRuntime : RuntimeBridge {
    data class Call(val prompt: String, val history: List<ChatMessage>)
    val calls: MutableList<Call> = java.util.Collections.synchronizedList(mutableListOf())
    @Volatile var stopRequests = 0
    override val events: Flow<RuntimeEvent> = emptyFlow()
    override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String {
        calls += Call(prompt, conversationHistory.toList())
        return "s${calls.size}"
    }
    override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
    override suspend fun stopSession(sessionId: String) {}
    /** Like the agy bridge with no session registered for the turn: asked to stop, says nothing. */
    override suspend fun stopActiveSession() { stopRequests++ }
    fun await(n: Int): List<Call> {
        val until = System.currentTimeMillis() + 5_000
        while (calls.size < n && System.currentTimeMillis() < until) Thread.sleep(10)
        return calls.toList()
    }
}

/** hf2: the shared in-memory host, with this test's engine, and (optionally) a pre-start step that never returns. */
internal class Hf2Host(val inner: FakeSessionHost, val rt: Hf2RecordingRuntime, private val preStartHangs: Boolean) :
    ChatSessionHost by inner, SessionManagerHooks by inner {
    @Volatile var preStartEntered = false
    override fun runtime(): RuntimeBridge = rt
    override suspend fun approvalGuardProblem(project: Project): String? {
        preStartEntered = true
        if (preStartHangs) awaitCancellation()
        return null
    }
}

/**
 * hf2 — Guest 15:42Z « Ça ne s'arrête pas »: his agent turn stayed on « Réflexion » and Stop did nothing. Stop only asked
 * the engine, which had no session for that turn. Red on 2.0.0-beta2 (470b64d5).
 */
class Hf2StopAlwaysEndsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private fun setup(preStartHangs: Boolean, kind: AgentKind): Triple<Hf2Host, ChatSessionManager, ChatSession> {
        val inner = FakeSessionHost(tmp.root)
        inner.app = AppUiState(agentKind = kind)
        val host = Hf2Host(inner, Hf2RecordingRuntime(), preStartHangs)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { p, chatId, messages ->
            // STOP critic R1 S5: a short injected grace instead of the real 4 s polled by wall clock (flaky on a loaded box).
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 }, stopGraceMs = ChatSessionStopGrace)
        }
        inner.manager = manager
        return Triple(host, manager, manager.open(project, "c1", emptyList()))
    }

    private fun waitUntil(ms: Long, what: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(20)
        return what()
    }

    @Test fun stopWhileTheTurnHasNotReachedTheEngine_endsTheTurn_andTheEngineNeverStarts() {
        val (host, manager, chat) = setup(preStartHangs = true, kind = AgentKind.ANTIGRAVITY)
        chat.startPrompt("salut", emptyList())
        assertTrue(waitUntil(2_000) { host.preStartEntered })
        assertTrue(chat.state.value.isRunning)
        assertTrue("Stop is taken", chat.stop())
        assertTrue("the turn ends at once, not on « Réflexion » forever", waitUntil(1_000) { !chat.state.value.isRunning })
        assertEquals(null, manager.running.value)
        Thread.sleep(300)
        assertEquals("the engine is never launched after the Stop", 0, host.rt.calls.size)
        assertEquals(listOf("c1" to false), host.inner.ended)
    }

    @Test fun stopThatTheEngineDoesNotAnswer_endsTheTurnWithinTheGrace() {
        val (host, manager, chat) = setup(preStartHangs = false, kind = AgentKind.CLAUDE_CODE)
        chat.startPrompt("salut", emptyList())
        host.rt.await(1)
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        assertTrue(chat.state.value.isRunning)
        assertTrue(chat.stop())
        assertEquals("the production grace stays 4 s", 4_000L, ChatSession.STOP_GRACE_MS)
        assertTrue("the engine was asked first", waitUntil(1_000) { host.rt.stopRequests >= 1 })
        assertTrue("the turn ends, never infinite", waitUntil(ChatSessionStopGrace + 2_000) { !chat.state.value.isRunning })
        assertEquals(null, manager.running.value)
        // A late word from the engine's ended session changes nothing.
        manager.dispatch(RuntimeEvent.AssistantDelta("s1", "trop tard"))
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertFalse(chat.state.value.isRunning)
        assertTrue(chat.state.value.messages.none { it.text.contains("trop tard") })
    }

    @Test fun stopThatTheEngineAnswers_isUnchanged() {
        val (host, manager, chat) = setup(preStartHangs = false, kind = AgentKind.CLAUDE_CODE)
        chat.startPrompt("salut", emptyList())
        host.rt.await(1)
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        assertTrue(chat.stop())
        assertTrue(waitUntil(1_000) { host.rt.stopRequests >= 1 })
        manager.dispatch(RuntimeEvent.SessionFailed("s1", "Stopped by user", com.jarves.mh.model.StopReason.USER))
        assertFalse(chat.state.value.isRunning)
        assertEquals(listOf("c1" to false), host.inner.ended)
        Thread.sleep(ChatSessionStopGrace + 500)
        assertEquals("ended once", listOf("c1" to false), host.inner.ended)
    }

    private companion object { const val ChatSessionStopGrace = 300L }
}
