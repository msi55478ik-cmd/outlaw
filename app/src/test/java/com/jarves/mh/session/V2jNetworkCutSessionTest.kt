package com.jarves.mh.session

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.Project
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.runtime.antigravityFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * v2j (Guest 2026-10-25): through the real [ChatSession] and [ChatSessionManager].
 * - A turn whose connection the phone cuts once (ECONNABORTED) is retried on a NEW connection: the engine's connections
 *   are evicted first (for agy: its whole process tree, [com.jarves.mh.runtime.AgyProcessReaper]) and only then does
 *   the retry open one.
 * - A turn agy closed with SUCCESS is never resumed by itself, even when its last step was a tool (10:16:59 → 10:17:01).
 */
class V2jNetworkCutSessionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    /**
     * A fake transport over the session host: every turn start opens a connection from the current pool generation;
     * an eviction (« fresh: ») starts a new generation, so a connection opened after it is a new one.
     */
    private class FakeTransport(private val order: List<String>) {
        /** The pool generation each connection was opened in, in order. */
        fun connections(): List<Int> {
            var generation = 1
            val opened = mutableListOf<Int>()
            order.toList().forEach { step ->
                when {
                    step.startsWith("fresh:") -> generation++
                    step == "start" -> opened += generation
                }
            }
            return opened
        }
        fun evictions(): List<String> = order.toList().filter { it.startsWith("fresh:") }
    }

    private fun agyChat(): Pair<FakeSessionHost, ChatSession> {
        val host = FakeSessionHost(tmp.root)
        host.app = host.app.copy(agentKind = AgentKind.ANTIGRAVITY)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val m = ChatSessionManager(host, host, scope) { project, chatId, messages ->
            ChatSession(project, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }.also { host.manager = it }
        val chat = m.open(project, "c1", emptyList())
        chat.update { it.copy(agentKind = AgentKind.ANTIGRAVITY) }
        return host to chat
    }

    @Test fun aConnectionCutOnce_evictsThePool_andTheRetryOpensANewConnection() {
        val (host, chat) = agyChat()
        val transport = FakeTransport(host.runtime.order)
        chat.startPrompt("Ajoute le panier", emptyList())
        assertEquals(1, host.runtime.awaitPrompts(1).size)
        val raw = "write tcp 10.137.241.64:60060->172.217.115.4:443: write: software caused connection abort"
        val failure = antigravityFailure(raw)
        assertEquals(StopReason.PHONE_NETWORK, failure.reason)
        host.manager.dispatch(RuntimeEvent.SessionFailed("s1", failure.message, failure.reason, failure.raw))
        // First automatic retry: 2 s, then a validated network (the fake host is online), then evict, then the retry.
        val prompts = host.runtime.awaitPrompts(2)
        assertEquals("one automatic retry", 2, prompts.size)
        assertEquals(listOf("start", "fresh:network retry", "start"), host.runtime.order.toList())
        assertEquals("the pool was evicted exactly once, before the retry", listOf("fresh:network retry"), transport.evictions())
        val conns = transport.connections()
        assertEquals(2, conns.size)
        assertNotEquals("the retry never reuses the cut connection", conns[0], conns[1])
        assertTrue("the retry is running", chat.state.value.isRunning)
    }

    @Test fun successThenNoResume_evenWhenTheLastStepWasATool() {
        val (host, chat) = agyChat()
        chat.startPrompt("Ajoute le panier", emptyList())
        host.runtime.awaitPrompts(1)
        host.manager.dispatch(RuntimeEvent.ToolStarted("s1", "Write", "app/panier/page.tsx"))
        host.manager.dispatch(RuntimeEvent.ToolCompleted("s1", "Write", "ok"))
        host.manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        // The old automatic resume fired 1.5 s after the turn ([AgyDropRecovery.AUTO_RESUME_DELAY_MS]); wait well past it.
        Thread.sleep(AgyDropRecovery.AUTO_RESUME_DELAY_MS + 1_500L)
        assertEquals("no automatic resume after SUCCESS", 1, host.runtime.prompts.size)
        assertEquals(listOf("start"), host.runtime.order.toList())
        assertEquals("the turn ended completed", listOf("c1" to true), host.ended.toList())
        assertTrue("« Reprendre » is still offered", AgyDropRecovery.canOfferResume(chat.state.value.messages, isRunning = false, agent = AgentKind.ANTIGRAVITY))
    }

    /** v2j: Stop during the wait before an automatic resume (backoff / validated network) cancels it; nothing starts. */
    @Test fun stopDuringTheResumeWait_cancelsTheResume() {
        val (host, chat) = agyChat()
        chat.startPrompt("Ajoute le panier", emptyList())
        host.runtime.awaitPrompts(1)
        val failure = antigravityFailure("read tcp 10.0.2.15:43120->142.250.184.170:443: read: connection reset by peer")
        host.manager.dispatch(RuntimeEvent.SessionFailed("s1", failure.message, failure.reason, failure.raw))
        val until = System.currentTimeMillis() + 1_500L
        while (!chat.state.value.networkResuming && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue("waiting to resume", chat.state.value.networkResuming)
        assertTrue(chat.stop())
        Thread.sleep(AgyDropRecovery.networkRetryDelayMs(0) + 1_000L)
        assertEquals("no resume after Stop", 1, host.runtime.prompts.size)
        assertEquals(listOf("start"), host.runtime.order.toList())
        assertTrue(!chat.state.value.networkResuming && !chat.state.value.isRunning)
    }
}
