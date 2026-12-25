package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.run.adapters.CliEngineAdapter
import com.jarves.mh.outlaw.run.adapters.CliLauncher
import com.jarves.mh.runtime.RuntimeBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * F5 R3 (CRITIC_F5_R2 N-M1, S-R2-1): a CLI bridge a routine held is free again the moment that run ends.
 * - N-M1, red on cffdb3b7: the adapter handed the terminal event to the host while `active` was still set, so the host's
 *   end() → pump() started the next queued routine on a bridge that still looked taken and it FAILED with
 *   "claude-code runs one session at a time".
 * - S-R2-1, red on cffdb3b7: when the host ended the run itself (cancel, time cap, a CLI that never says it ended), the
 *   adapter never heard, `ownsBridge()` stayed true forever and the next routine failed the same way.
 */
class F5R3BridgeReleaseTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scopes = CopyOnWriteArrayList<CoroutineScope>()
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private class Bridge : RuntimeBridge {
        val flow = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
        override val events = flow
        val prompts = CopyOnWriteArrayList<String>()
        override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String {
            prompts += prompt; return "cli-" + prompts.size
        }
        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
        override suspend fun stopSession(sessionId: String) {}
        override suspend fun stopActiveSession() {}
    }

    private fun adapter(bridge: Bridge, released: MutableList<Long>? = null) =
        CliEngineAdapter(EngineId.CLAUDE_CODE, bridge, scope(), CliLauncher { b, s, prompt, _, _ ->
            b.startSession(s.projectId, "p", ProjectKind.PROJECT, prompt, emptyList(), ProviderProfile(ProviderKind.entries.first()))
        }).also { a -> if (released != null) a.onReleased = { released += System.currentTimeMillis() } }

    private fun spec(id: String, prompt: String = "tâche $id") =
        RunSpec(id, EngineId.CLAUDE_CODE, "p", "c-$id", prompt, ProjectApprovalMode.DEMANDER)

    private fun waitUntil(ms: Long = 5_000, what: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!what()) { check(System.currentTimeMillis() < end) { "timed out" }; Thread.sleep(10) }
    }

    /** N-M1, deterministic: whoever hears the end event may start the next run right away, on the same bridge. */
    @Test fun theBridgeIsFreeBeforeTheEndEventReachesTheHost() = runBlocking {
        val bridge = Bridge()
        val a = adapter(bridge)
        val second = CompletableDeferred<Result<String>>()
        val sid = a.start(spec("r1")) { e ->
            if (e is RuntimeEvent.SessionCompleted && !second.isCompleted) {
                second.complete(runCatching { a.start(spec("r2")) {} })
            }
        }
        bridge.flow.emit(RuntimeEvent.SessionCompleted(sid))
        val r = withTimeout(5_000) { second.await() }
        assertNull("the next routine starts, no « one session at a time »", r.exceptionOrNull()?.message)
        assertEquals(listOf("tâche r1", "tâche r2"), bridge.prompts.toList())
    }

    /** N-M1 through the real host: two routines queued on one CLI engine both reach the bridge, the second never FAILED. */
    @Test fun twoRoutinesInARowOnOneEngine_theSecondReachesTheBridge() = runBlocking {
        val host = RunHostImpl(FileRunJournal(File(tmp.root, "runs")), scope())
        val bridge = Bridge()
        val a = adapter(bridge)
        host.register(a)
        repeat(5) { round ->
            val r1 = "a$round"; val r2 = "b$round"
            host.submit(spec(r1)); host.submit(spec(r2)); host.pump()
            waitUntil { bridge.prompts.contains("tâche $r1") }
            bridge.flow.emit(RuntimeEvent.SessionCompleted("cli-" + bridge.prompts.size))
            waitUntil { bridge.prompts.contains("tâche $r2") || host.status(r2)?.state == RunState.FAILED }
            assertTrue("round $round: ${host.status(r2)?.detail}", host.status(r2)?.state != RunState.FAILED)
            assertTrue(bridge.prompts.contains("tâche $r2"))
            bridge.flow.emit(RuntimeEvent.SessionCompleted("cli-" + bridge.prompts.size))
            waitUntil { host.status(r2)?.state?.terminal == true }
        }
    }

    /** S-R2-1: the host ends the run (stop, time cap) and the bridge never said so; the bridge is still let go. */
    @Test fun aRunTheHostEndsLetsTheBridgeGo_evenWithoutTheBridgesWord() = runBlocking {
        val host = RunHostImpl(FileRunJournal(File(tmp.root, "runs")), scope())
        val bridge = Bridge()
        val released = CopyOnWriteArrayList<Long>()
        val a = adapter(bridge, released)
        host.register(a)
        host.submit(spec("r1")); host.pump()
        waitUntil { bridge.prompts.isNotEmpty() }
        assertTrue(a.ownsBridge())
        host.cancel("r1")
        waitUntil { host.status("r1")?.state?.terminal == true }
        waitUntil { released.isNotEmpty() }
        assertFalse("past the tail, the bridge is no longer held", a.ownsBridge(System.currentTimeMillis() + CliEngineAdapter.OWN_TAIL_MS + 1))
        host.submit(spec("r2")); host.pump()
        waitUntil { bridge.prompts.contains("tâche r2") || host.status("r2")?.state == RunState.FAILED }
        assertTrue("${host.status("r2")?.detail}", host.status("r2")?.state != RunState.FAILED)
    }

    /** CRITIC_F5_R3 NIT-R3-1: « holds a run » is the live run only — the event tail alone does not count. */
    @Test fun holdsRunIsTheLiveRunOnly() = runBlocking {
        val bridge = Bridge()
        val released = CopyOnWriteArrayList<Long>()
        val a = adapter(bridge, released)
        val sid = a.start(spec("r1")) {}
        assertTrue(a.holdsRun())
        bridge.flow.emit(RuntimeEvent.SessionCompleted(sid))
        waitUntil { released.isNotEmpty() }
        assertFalse("the run is over", a.holdsRun())
        assertTrue("its tail still owns the bridge's late events", a.ownsBridge())
    }
}
