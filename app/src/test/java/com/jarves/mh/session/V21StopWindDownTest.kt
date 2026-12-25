package com.jarves.mh.session

import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * v21 — STOP critic R1 S5: the Stop tests with a start built on the real [StoppableStart] (like agy: the start holds the
 * whole run, its job stays active until the shielded body unwinds, and the cancel fires onStop, which kills the process),
 * the 5 s wind-down cap, and v2j's automatic resume after a LOCAL stop.
 */
class V21StopWindDownTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    /** The first start runs until stopped (then, when [lingerMs] > 0, ignores the kill that long); later starts return. */
    private class StoppableRuntime(private val lingerMs: Long) : RuntimeBridge {
        val starts = AtomicInteger(0)
        val onStops = AtomicInteger(0)
        val bodyEnded = AtomicBoolean(false)
        override val events: Flow<RuntimeEvent> = emptyFlow()
        override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String {
            val n = starts.incrementAndGet()
            if (n > 1) return "s$n"
            val killed = AtomicBoolean(false)
            return StoppableStart.io(onStop = { onStops.incrementAndGet(); killed.set(true) }) {
                try {
                    while (!killed.get()) delay(5)
                    if (lingerMs > 0) delay(lingerMs)
                    "s1"
                } finally { bodyEnded.set(true) }
            }
        }
        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
        override suspend fun stopSession(sessionId: String) {}
        override suspend fun stopActiveSession() {}
    }

    private class Host(val inner: FakeSessionHost, val rt: RuntimeBridge) : ChatSessionHost by inner, SessionManagerHooks by inner {
        override fun runtime(): RuntimeBridge = rt
    }

    private fun setup(rt: RuntimeBridge, kind: AgentKind = AgentKind.CLAUDE_CODE): Triple<FakeSessionHost, ChatSessionManager, ChatSession> {
        val inner = FakeSessionHost(tmp.root)
        inner.app = AppUiState(agentKind = kind)
        val host = Host(inner, rt)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { p, chatId, messages ->
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 }, stopGraceMs = GRACE)
        }
        inner.manager = manager
        return Triple(inner, manager, manager.open(project, "c1", emptyList()))
    }

    private fun waitUntil(ms: Long, what: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(10)
        return what()
    }

    @Test fun aLocalStopFiresTheStartsOnStop_andTheNextTurnStartsOnceTheBodyUnwound() {
        val rt = StoppableRuntime(lingerMs = 0)
        val (_, manager, chat) = setup(rt)
        chat.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts.get() == 1 })
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        assertTrue(chat.stop())
        assertTrue("the turn ends locally after the grace", waitUntil(2_000) { !chat.state.value.isRunning })
        assertTrue("the cancel reached the start: onStop killed the process", waitUntil(2_000) { rt.onStops.get() == 1 && rt.bodyEnded.get() })
        chat.startPrompt("deux", emptyList())
        assertTrue("the next engine start runs", waitUntil(2_000) { rt.starts.get() == 2 })
        assertTrue(chat.state.value.isRunning)
    }

    @Test fun aStoppedStartStillRunningPastTheCap_refusesTheNextTurn_neverASecondEngine() {
        val rt = StoppableRuntime(lingerMs = ChatSession.STOPPED_START_WIND_DOWN_MS + 4_000)
        val (_, manager, chat) = setup(rt)
        chat.startPrompt("un", emptyList())
        assertTrue(waitUntil(2_000) { rt.starts.get() == 1 })
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        assertTrue(chat.stop())
        assertTrue(waitUntil(2_000) { !chat.state.value.isRunning && rt.onStops.get() == 1 })
        assertFalse("the body still lingers (it ignores the kill)", rt.bodyEnded.get())
        chat.startPrompt("deux", emptyList())
        assertTrue("past the cap the turn ends, refused", waitUntil(ChatSession.STOPPED_START_WIND_DOWN_MS + 3_000) { !chat.state.value.isRunning })
        assertEquals("no second engine was started", 1, rt.starts.get())
        assertTrue("the refusal says why", chat.state.value.messages.toString().contains("str:${R.string.v21_stop_still_winding_down}"))
        assertTrue(waitUntil(6_000) { rt.bodyEnded.get() })
        chat.startPrompt("trois", emptyList())
        assertTrue("once the stopped run is gone, turns start again", waitUntil(2_000) { rt.starts.get() == 2 })
    }

    // hf2 critic S7b: a LOCAL stop is the person's, never a drop: v2j's automatic resume must not restart the turn.
    @Test fun aLocalStopOfAnAgyTurnIsNeverAutoResumed() {
        val rt = Hf2RecordingRuntime()
        val (inner, manager, chat) = setup(rt, AgentKind.ANTIGRAVITY)
        chat.startPrompt("salut", emptyList())
        assertEquals(1, rt.await(1).size)
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        assertTrue(chat.stop())
        assertTrue(waitUntil(2_000) { !chat.state.value.isRunning })
        assertNull("the stop card is the person's (USER), not a drop", AgyDropRecovery.dropOf(chat.state.value.messages))
        assertFalse(AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, chat.state.value.messages, succeeded = false))
        Thread.sleep(AgyDropRecovery.AUTO_RESUME_DELAY_MS + 700)
        assertEquals("no automatic resume after a local stop", 1, rt.calls.size)
        assertFalse(chat.state.value.isRunning)
        assertEquals(listOf("c1" to false), inner.ended)
    }

    private companion object { const val GRACE = 50L }
}
