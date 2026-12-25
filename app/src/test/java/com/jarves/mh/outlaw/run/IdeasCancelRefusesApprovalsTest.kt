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
 * IDEAS-1 (3): cancelling a run that waits on approvals REFUSES each of them (cancel = deny, never allow); a run that is
 * not parked refuses nothing; « Demander » never auto-approves (the host has no allow path at all).
 */
class IdeasCancelRefusesApprovalsTest {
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


    @Test fun cancellingAParkedRun_refusesEveryWaitingApproval() = runBlocking {
        val refused = java.util.Collections.synchronizedList(mutableListOf<String>())
        val h = host(refused); val e = FakeEngine(); h.register(e)
        h.submit(spec("r1"))
        waitUntil { h.status("r1")?.state == RunState.RUNNING }
        h.setParked("r1", listOf("a1", "a2"))
        assertEquals(RunState.PARKED, h.status("r1")!!.state)
        h.cancel("r1")
        waitUntil { h.status("r1")?.state?.terminal == true }
        waitUntil { refused.containsAll(listOf("a1", "a2")) }
        assertTrue(h.status("r1")!!.state != RunState.DONE)
    }

    @Test fun cancellingARunningRunWithNoAsk_refusesNothing() = runBlocking {
        val refused = java.util.Collections.synchronizedList(mutableListOf<String>())
        val h = host(refused); val e = FakeEngine(); h.register(e)
        h.submit(spec("r2"))
        waitUntil { h.status("r2")?.state == RunState.RUNNING }
        h.cancel("r2")
        waitUntil { h.status("r2")?.state?.terminal == true }
        assertTrue(refused.isEmpty())
    }
}
