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

/**
 * v21 — the beta2.1 hf2 critic's two MUSTs on Stop (CRITIC_hf2.md): M1, a local Stop left the engine's start running
 * (a zombie agy that also blocked v2j's fresh-connection restart); M2, a stopped run's late terminal event could end the
 * NEXT turn when its session id was not known yet. RED on 9efe27a7 (the cross-chat case: RED on 54958da2).
 */
class V21StopNoZombieTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    /** Like the agy bridge: the first start holds the whole run until cancelled (StoppableStart); later starts return. */
    private class AgyLikeRuntime(private val firstBlocks: Boolean) : RuntimeBridge {
        @Volatile var starts = 0
        @Volatile var firstCancelled = false
        val stopped: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        override val events: Flow<RuntimeEvent> = emptyFlow()
        override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String {
            val n = ++starts
            if (n == 1 && firstBlocks) {
                try { awaitCancellation() } finally { firstCancelled = true }
            }
            return "s$n"
        }
        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
        override suspend fun stopSession(sessionId: String) { stopped += sessionId }
        /** The bridge has no session registered for this turn: asked to stop, it says nothing. */
        override suspend fun stopActiveSession() {}
    }

    private class Host(val inner: FakeSessionHost, val rt: RuntimeBridge) : ChatSessionHost by inner, SessionManagerHooks by inner {
        override fun runtime(): RuntimeBridge = rt
    }

    private fun setup(rt: RuntimeBridge, kind: AgentKind): Pair<ChatSessionManager, ChatSession> {
        val inner = FakeSessionHost(tmp.root)
        inner.app = AppUiState(agentKind = kind)
        val host = Host(inner, rt)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { p, chatId, messages ->
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 }, stopGraceMs = GRACE)
        }
        inner.manager = manager
        return manager to manager.open(project, "c1", emptyList())
    }

    private fun waitUntil(ms: Long, what: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(10)
        return what()
    }

    @Test fun aLocalStopCancelsTheEnginesStart_noZombieRun() {
        val rt = AgyLikeRuntime(firstBlocks = true)
        val (manager, chat) = setup(rt, AgentKind.CLAUDE_CODE)
        chat.startPrompt("salut", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts == 1 })
        manager.dispatch(RuntimeEvent.SessionStarted("agy-1"))
        assertTrue(chat.stop())
        assertTrue("the turn ends locally", waitUntil(2_000) { !chat.state.value.isRunning })
        assertTrue("the engine's start (the whole agy run) is cancelled, so its process is killed", waitUntil(2_000) { rt.firstCancelled })
        assertEquals("only this run's session is stopped by id", listOf("agy-1"), rt.stopped.toList())
    }

    @Test fun aStoppedRunsLateEndNeverEndsTheNextTurn_whenItsIdCameOnlyFromTheStart() {
        val rt = AgyLikeRuntime(firstBlocks = false)
        val (manager, chat) = setup(rt, AgentKind.CLAUDE_CODE)
        chat.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts == 1 })
        // The engine never got to announce « s1 » (no SessionStarted processed) before the person pressed Stop.
        assertTrue(chat.stop())
        assertTrue(waitUntil(2_000) { !chat.state.value.isRunning })
        chat.startPrompt("deux", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts == 2 })
        // 0.2.3: the start of « deux » may resume on another thread; wait until it has returned and been recorded, so the
        // events below never race the chat's own bookkeeping (the flaky 1-in-4 failure at the last assertion).
        assertTrue(waitUntil(2_000) { chat.startedSessionId == "s2" })
        assertTrue(chat.state.value.isRunning)
        // The stopped run finally speaks: its end must not end turn « deux ».
        manager.dispatch(RuntimeEvent.SessionFailed("s1", "Stopped by user", StopReason.USER))
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertTrue("turn « deux » is still running", chat.state.value.isRunning)
        manager.dispatch(RuntimeEvent.SessionStarted("s2"))
        manager.dispatch(RuntimeEvent.SessionCompleted("s2"))
        assertFalse(chat.state.value.isRunning)
    }

    @Test fun aStoppedRunWithNoKnownIdIsAbandonedWhenItAnnouncesItself() {
        val rt = AgyLikeRuntime(firstBlocks = true)
        val (manager, chat) = setup(rt, AgentKind.CLAUDE_CODE)
        chat.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts == 1 })
        assertTrue(chat.stop())
        assertTrue(waitUntil(2_000) { !chat.state.value.isRunning })
        // The cancelled run announces itself late, before the next engine start.
        manager.dispatch(RuntimeEvent.SessionStarted("late"))
        chat.startPrompt("deux", emptyList())
        assertTrue(waitUntil(6_000) { rt.starts == 2 })
        manager.dispatch(RuntimeEvent.SessionFailed("late", "Stopped by user", StopReason.USER))
        assertTrue("turn « deux » is still running", chat.state.value.isRunning)
    }

    // STOP critic R1 M1: the next turn may be in ANOTHER chat (the queue drains at once after a local end).
    @Test fun aStoppedRunsLateWordsNeverReachAnotherChatsTurn() {
        val rt = AgyLikeRuntime(firstBlocks = false)
        val (manager, chatA) = setup(rt, AgentKind.CLAUDE_CODE)
        chatA.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts == 1 })
        assertTrue(chatA.stop())
        assertTrue(waitUntil(2_000) { !chatA.state.value.isRunning })
        val chatB = manager.open(project, "c2", emptyList())
        chatB.startPrompt("deux", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts == 2 })
        assertTrue(chatB.state.value.isRunning)
        // Chat A's stopped run speaks late; the events go to the turn owner, chat B.
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        manager.dispatch(RuntimeEvent.SessionFailed("s1", "Stopped by user", StopReason.USER))
        assertTrue("chat B's turn is untouched", chatB.state.value.isRunning)
        manager.dispatch(RuntimeEvent.SessionStarted("s2"))
        manager.dispatch(RuntimeEvent.SessionCompleted("s2"))
        assertFalse("chat B ends on its own session", chatB.state.value.isRunning)
    }

    private companion object { const val GRACE = 50L }
}
