package com.jarves.mh.session

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.Project
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.ui.AppUiState
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * b4h1: between a dropped agy turn and its automatic resume the chat holds the app's foreground service (Android would
 * otherwise cut a background app's network), waits there for a validated network, and lets go once the resume started.
 */
class B4h1ResumeHoldTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private class Host(val inner: FakeSessionHost, val rt: Hf2RecordingRuntime, val network: CompletableDeferred<Boolean>) :
        ChatSessionHost by inner, SessionManagerHooks by inner {
        val log: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override fun runtime() = rt
        override suspend fun awaitNetwork(timeoutMs: Long): Boolean {
            log += "wait ${timeoutMs / 1000}s starts=${rt.calls.size}"
            return network.await()
        }
        override fun holdForResume(key: String, agent: AgentKind, waitingNetwork: Boolean) {
            log += "hold $key ${agent.name} network=$waitingNetwork starts=${rt.calls.size}"
        }
        override fun releaseResumeHold(key: String) { log += "release $key starts=${rt.calls.size}" }
    }

    private fun waitUntil(ms: Long, what: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(10)
        return what()
    }

    @Test fun aNetworkDropHoldsTheServiceWhileWaitingForTheNetwork_thenReleasesOnceResumed() {
        val inner = FakeSessionHost(tmp.root)
        inner.app = AppUiState(agentKind = AgentKind.ANTIGRAVITY)
        val rt = Hf2RecordingRuntime()
        val network = CompletableDeferred<Boolean>()
        val host = Host(inner, rt, network)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { p, chatId, messages ->
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 }, stopGraceMs = 50L)
        }
        inner.manager = manager
        val chat = manager.open(project, "c1", emptyList())
        chat.startPrompt("fais le panier", emptyList())
        assertEquals(1, rt.await(1).size)
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        val raw = "There was a network issue connecting to the server, please try again."
        manager.dispatch(RuntimeEvent.SessionFailed("s1", raw, StopReason.NETWORK, raw))
        assertTrue("waits for the network", waitUntil(8_000) { host.log.any { it.startsWith("wait") } })
        assertEquals("hold resume:c1 ANTIGRAVITY network=true starts=1", host.log.first())
        assertEquals("wait 600s starts=1", host.log[1])
        assertTrue("held, not released, while offline", host.log.none { it.startsWith("release") })
        network.complete(true)
        assertEquals("the resume started", 2, rt.await(2).size)
        assertTrue(waitUntil(3_000) { host.log.any { it.startsWith("release") } })
        // The release may land before the resumed turn's own start: the service keeps a grace for it
        // (B4h1KeepAliveServiceTest.aReleasedHoldWithNoTurnLetsGoAfterTheGrace).
        assertTrue(host.log.last(), host.log.last().startsWith("release resume:c1"))
        assertEquals("one hold, one release", 2, host.log.count { it.startsWith("hold") || it.startsWith("release") })
    }
}
