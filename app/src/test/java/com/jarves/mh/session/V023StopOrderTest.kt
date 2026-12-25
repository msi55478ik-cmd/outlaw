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
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 0.2.3 — the race behind the flaky V21StopNoZombieTest (1 failure in 4 runs, HANDOFF-022-FINAL): a local stop ended the
 * turn (isRunning = false, visible to every observer) BEFORE it marked the stopped run as abandoned. In that window a late
 * « SessionStarted » from the stopped run was taken for the next turn's engine, and its later failure ended that turn.
 * The mark must be in place the moment anyone can see the turn has ended.
 */
class V023StopOrderTest {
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
        /** Called synchronously while the chat ends a turn (it saves the transcript, tells the list): the exact moment
         *  the end becomes visible to the rest of the app. */
        var probe: () -> Unit = {}
        override fun saveTranscript(projectId: String, chatId: String, messages: List<ChatMessage>) { probe(); inner.saveTranscript(projectId, chatId, messages) }
        override fun sessionsChanged() { probe(); inner.sessionsChanged() }
    }

    private var lastHost: Host? = null

    private fun setup(rt: RuntimeBridge, kind: AgentKind): Pair<ChatSessionManager, ChatSession> {
        val inner = FakeSessionHost(tmp.root)
        inner.app = AppUiState(agentKind = kind)
        val host = Host(inner, rt)
        lastHost = host
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { p, chatId, messages ->
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 }, stopGraceMs = GRACE)
        }
        inner.manager = manager
        return manager to manager.open(project, "c1", emptyList())
    }

    @Test fun whenTheTurnIsSeenEndedTheStoppedRunIsAlreadyMarked() {
        val rt = AgyLikeRuntime(firstBlocks = true)
        val (_, chat) = setup(rt, AgentKind.CLAUDE_CODE)
        val seen = java.util.concurrent.atomic.AtomicBoolean(false)
        val marked = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        lastHost!!.probe = {
            val s = chat.state.value
            if (s.isRunning) seen.set(true)
            else if (seen.get() && marked.get() == null) marked.set(chat.dropsAsStopped(RuntimeEvent.SessionStarted("late")))
        }
        chat.startPrompt("un", emptyList())
        val until = System.currentTimeMillis() + 2_000
        while (rt.starts < 1 && System.currentTimeMillis() < until) Thread.sleep(5)
        seen.set(chat.state.value.isRunning)
        assertTrue(chat.stop())
        val until2 = System.currentTimeMillis() + 3_000
        while (marked.get() == null && System.currentTimeMillis() < until2) Thread.sleep(5)
        assertEquals("a late announcement of the stopped run is dropped as soon as the turn is seen ended", true, marked.get())
    }

    private companion object { const val GRACE = 50L }
}
