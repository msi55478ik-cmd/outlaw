package com.jarves.mh.session

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.run.EngineId
import com.jarves.mh.outlaw.run.RunSpec
import com.jarves.mh.outlaw.run.adapters.CliEngineAdapter
import com.jarves.mh.outlaw.run.adapters.CliLauncher
import com.jarves.mh.runtime.RuntimeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger

/**
 * F5 S7, reverse guard: a chat started while a routine holds the same engine's CLI bridge never opens a second session on
 * it — the send queues (« En file · routine en cours ») and starts once the routine lets the bridge go.
 */
class F5S7ChatQueuesBehindRoutineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private fun manager(host: FakeSessionHost): ChatSessionManager {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        return ChatSessionManager(host, host, scope) { project, chatId, messages ->
            ChatSession(project, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }.also { host.manager = it }
    }

    @Test fun aChatSendQueuesWhileARoutineHoldsTheEngine_andStartsWhenItIsFree() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val chat = m.open(project, "c1", emptyList())
        var routine = true
        m.engineHeldByRoutine = { routine }
        assertTrue("the send gate sees the engine as busy", m.busyFor(chat))
        m.enqueue(chat, "Salut", emptyList(), null)
        m.drain()
        assertTrue("no second session on the routine's bridge", host.runtime.prompts.isEmpty())

        routine = false
        assertFalse(m.busyFor(chat))
        m.drain()
        assertEquals(listOf("Salut"), host.runtime.awaitPrompts(1))
    }

    @Test fun aFailingProbeNeverBlocksTheChat() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val chat = m.open(project, "c1", emptyList())
        m.engineHeldByRoutine = { error("boom") }
        assertFalse(m.busyFor(chat))
    }

    private class Bridge : RuntimeBridge {
        val flow = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
        override val events = flow
        override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String = "cli-1"
        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
        override suspend fun stopSession(sessionId: String) {}
        override suspend fun stopActiveSession() {}
    }

    @Test fun theAdapterOwnsTheBridgeDuringTheRoutine_andSaysWhenItLetsGo() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val bridge = Bridge()
            val a = CliEngineAdapter(EngineId.CLAUDE_CODE, bridge, scope, CliLauncher { b, s, prompt, _, _ ->
                b.startSession(s.projectId, "p", ProjectKind.PROJECT, prompt, emptyList(), ProviderProfile(com.jarves.mh.model.ProviderKind.entries.first()))
            })
            val released = AtomicInteger()
            a.onReleased = { released.incrementAndGet() }
            assertFalse(a.ownsBridge(now = 0L + CliEngineAdapter.OWN_TAIL_MS * 10))
            a.start(RunSpec("sched-1", EngineId.CLAUDE_CODE, "p1", "c", "routine", ProjectApprovalMode.DEMANDER)) {}
            assertTrue("held while the routine runs", a.ownsBridge())
            assertEquals(0, released.get())
            bridge.flow.emit(RuntimeEvent.SessionCompleted("cli-1"))
            val until = System.currentTimeMillis() + 5_000
            while (released.get() == 0 && System.currentTimeMillis() < until) Thread.sleep(10)
            assertEquals("told once when the bridge is free", 1, released.get())
            assertTrue("still held during the event tail", a.ownsBridge())
            assertFalse("free after the tail", a.ownsBridge(now = System.currentTimeMillis() + CliEngineAdapter.OWN_TAIL_MS + 1))
        } finally { scope.cancel() }
    }
}
