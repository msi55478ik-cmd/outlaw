package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** H6b (R2) wired into RunHostImpl: the queue's admission, the 4G resume, the offline queue, the emergency stop. */
class H6bRunHostTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }

    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private class FakeAdapter : EngineAdapter, SteerableEngine {
        override val id = EngineId.OUTLAW
        val starts = CopyOnWriteArrayList<String>()
        val resumes = CopyOnWriteArrayList<String>()
        val stops = CopyOnWriteArrayList<String>()
        val steers = CopyOnWriteArrayList<String>()
        @Volatile var onStart: suspend (RunSpec, suspend (RuntimeEvent) -> Unit) -> Unit = { _, _ -> }
        @Volatile var onResume: suspend (String, suspend (RuntimeEvent) -> Unit) -> Unit = { _, _ -> }
        override suspend fun start(spec: RunSpec, emit: suspend (RuntimeEvent) -> Unit): String { starts += spec.runId; onStart(spec, emit); return "sess-" + spec.runId }
        override suspend fun resume(runId: String, engineSessionId: String, emit: suspend (RuntimeEvent) -> Unit): Boolean { resumes += runId; onResume(runId, emit); return true }
        override suspend fun stop(runId: String) { stops += runId }
        @Volatile var take = true
        val refused = CopyOnWriteArrayList<String>()
        override suspend fun steer(runId: String, text: String): Boolean { if (!take) { refused += text; return false }; steers += text; return true }
    }

    private fun spec(id: String, conds: Set<RunCondition> = setOf(RunCondition.NETWORK)) =
        RunSpec(id, EngineId.OUTLAW, "p", "c-$id", "prompt $id", ProjectApprovalMode.DEMANDER, conds)

    private suspend fun waitUntil(what: String = "", f: () -> Boolean) {
        withTimeout(5_000) { while (!f()) delay(10) }
        assertTrue(what, f())
    }

    private fun host(adapter: FakeAdapter, root: File = tmp.newFolder()) =
        RunHostImpl(FileRunJournal(root), scope()).also { it.register(adapter) }

    @Test fun aQueuedTask_waitsForWifi_withItsReasonShown_thenStartsWhenConditionsChange() = runBlocking {
        val a = FakeAdapter()
        val root = tmp.newFolder()
        val h = host(a, root)
        var c = DeviceConditions(unmetered = false)
        val q = TaskQueue({ c })
        h.admission = q::admit
        h.submit(spec("r1", setOf(RunCondition.NETWORK, RunCondition.UNMETERED)))
        assertEquals(RunState.QUEUED, h.status("r1")!!.state)
        assertEquals("En file · attend le Wi-Fi", h.status("r1")!!.detail)
        assertTrue(a.starts.isEmpty())
        // The detail survives a restart (persisted).
        assertEquals("En file · attend le Wi-Fi", FileRunJournal(root).loadNow().first { it.spec.runId == "r1" }.detail)
        c = DeviceConditions(unmetered = true)
        h.pump()
        waitUntil("started on Wi-Fi") { a.starts == listOf("r1") }
        assertEquals("", h.status("r1")!!.detail)
    }

    @Test fun afterPreviousPassed_runsAfterASuccess_andIsCancelledAfterAFailure() = runBlocking {
        val a = FakeAdapter()
        val h = host(a)
        h.admission = TaskQueue({ DeviceConditions() })::admit
        h.submit(spec("first"))
        h.submit(spec("second", setOf(RunCondition.NETWORK, RunCondition.AFTER_PREVIOUS_PASSED)))
        waitUntil { a.starts.contains("first") }
        assertEquals(listOf("first"), a.starts.toList())
        assertEquals("En file · attend la tâche précédente", h.status("second")!!.detail)
        h.record("first", RuntimeEvent.SessionFailed("first", "boom", StopReason.CRASH))
        waitUntil("cancelled") { h.status("second")!!.state == RunState.CANCELLED }
        assertEquals("Annulé : la tâche précédente n’a pas réussi", h.status("second")!!.detail)
        assertEquals(listOf("first"), a.starts.toList())
    }

    @Test fun aNetworkDrop_waitsForTheNetwork_thenResumesTheSession_neverResendsThePrompt() = runBlocking {
        val a = FakeAdapter()
        val h = host(a)
        h.resumePolicy = ResumePolicy(baseMs = 20, maxMs = 40)
        a.onStart = { s, emit -> emit(RuntimeEvent.SessionStarted(s.runId)); emit(RuntimeEvent.SessionFailed(s.runId, "connexion perdue", StopReason.NETWORK)) }
        h.submit(spec("r"))
        waitUntil("waiting") { h.status("r")!!.state == RunState.WAITING_NETWORK }
        assertEquals("En attente du réseau", h.status("r")!!.detail)
        waitUntil("resumed") { a.resumes.isNotEmpty() }
        assertEquals("the acknowledged prompt is sent once", listOf("r"), a.starts.toList())
        assertEquals(RunState.RUNNING, h.status("r")!!.state)
    }

    @Test fun tenTriesOffline_thenPausedNetwork_andTheNetworkComingBack_resumes() = runBlocking {
        val a = FakeAdapter()
        val h = host(a)
        var online = false
        h.online = { online }
        h.resumePolicy = ResumePolicy(maxTries = 10, baseMs = 1, maxMs = 2)
        a.onStart = { s, emit -> emit(RuntimeEvent.SessionStarted(s.runId)); emit(RuntimeEvent.SessionFailed(s.runId, "x", StopReason.UNREACHABLE)) }
        h.submit(spec("r"))
        waitUntil("paused") { h.status("r")!!.detail == "En pause · réseau" }
        assertEquals(RunState.WAITING_NETWORK, h.status("r")!!.state)
        assertTrue(a.resumes.isEmpty())
        online = true
        h.onNetworkChanged(true)
        waitUntil("resumed on reconnect") { a.resumes == listOf("r") }
    }

    @Test fun aNetworkResume_neverReplaysAnApproval_theOldAskIsRefused() = runBlocking {
        val a = FakeAdapter()
        val h = host(a)
        val refused = CopyOnWriteArrayList<String>()
        h.refuseApproval = { refused += it }
        h.resumePolicy = ResumePolicy(baseMs = 20, maxMs = 20)
        a.onStart = { s, emit -> emit(RuntimeEvent.SessionStarted(s.runId)) }
        h.submit(spec("r"))
        waitUntil { h.engineRecord("r").promptAcknowledged }
        h.setParked("r", listOf("ap-1"))
        h.record("r", RuntimeEvent.SessionFailed("r", "x", StopReason.NETWORK))
        waitUntil("resumed") { a.resumes.isNotEmpty() }
        assertEquals(listOf("ap-1"), refused.toList())
    }

    @Test fun withoutAPolicy_aNetworkDropStillEndsTheRun_R1Behaviour() = runBlocking {
        val a = FakeAdapter()
        val h = host(a)
        a.onStart = { s, emit -> emit(RuntimeEvent.SessionFailed(s.runId, "x", StopReason.NETWORK)) }
        h.submit(spec("r"))
        waitUntil { h.status("r")!!.state == RunState.FAILED }
    }

    @Test fun wordsTypedWhileWaitingForTheNetwork_waitInTheOfflineQueue_andGoOutOnReconnect() = runBlocking {
        val a = FakeAdapter()
        val h = host(a)
        val q = OfflineQueue(File(tmp.root, "offline.json"))
        h.offlineQueue = q
        h.resumePolicy = ResumePolicy(baseMs = 60_000, maxMs = 60_000)
        a.onStart = { s, emit -> emit(RuntimeEvent.SessionStarted(s.runId)); emit(RuntimeEvent.SessionFailed(s.runId, "x", StopReason.NETWORK)) }
        h.submit(spec("r"))
        waitUntil { h.status("r")!!.state == RunState.WAITING_NETWORK }
        h.steer("r", "ajoute aussi un test")
        assertTrue(a.steers.isEmpty())
        assertEquals(listOf("ajoute aussi un test"), q.items.value.map { it.text })
        h.onNetworkChanged(true)
        waitUntil("delivered") { a.steers == listOf("ajoute aussi un test") }
        waitUntil { q.items.value.isEmpty() }
    }

    @Test fun stopAll_endsEveryRun_theQueue_chatTurns_andKillsTheirProcesses() = runBlocking {
        val a = FakeAdapter()
        val h = RunHostImpl(FileRunJournal(tmp.newFolder()), scope(), maxLive = 1).also { it.register(a) }
        var chatStops = 0
        var killed = 0
        h.onStopChatTurns = { chatStops++ }
        h.addProcessKiller { killed++; 3 }
        h.resumePolicy = ResumePolicy(baseMs = 60_000, maxMs = 60_000)
        h.submit(spec("live"))
        h.submit(spec("queued"))
        waitUntil { a.starts.contains("live") }
        val chat = h.track(spec("chat").copy(engine = EngineId.CLAUDE_CODE))
        val n = h.stopAll()
        assertEquals(3, n)
        listOf("live", "queued", chat).forEach {
            assertEquals(it, RunState.CANCELLED, h.status(it)!!.state)
            assertEquals("Arrêt d’urgence", h.status(it)!!.detail)
        }
        assertEquals(listOf("live"), a.stops.toList())
        assertEquals(1, chatStops); assertEquals(1, killed)
        assertTrue(!h.hasLiveWork)
        assertEquals(listOf("live"), a.starts.toList())
    }

    /** PB2-5 (RV-H6b2 S2): words typed while older ones still wait for the same run go behind them, never ahead. */
    @Test fun aSteerWhileOlderWordsWait_goesBehindThem() = runBlocking {
        val a = FakeAdapter()
        val h = host(a)
        val q = OfflineQueue(File(tmp.root, "offline-order.json"))
        h.offlineQueue = q
        h.resumePolicy = ResumePolicy(baseMs = 60_000, maxMs = 60_000)
        a.onStart = { s, emit -> emit(RuntimeEvent.SessionStarted(s.runId)); emit(RuntimeEvent.SessionFailed(s.runId, "x", StopReason.NETWORK)) }
        h.submit(spec("r"))
        waitUntil { h.status("r")!!.state == RunState.WAITING_NETWORK }
        // PB2b: the engine refuses the first flush, so « premier » is still queued while the run is RUNNING when
        // « deuxième » is typed — a direct steer would overtake it (and nothing would ever deliver « premier »).
        a.take = false
        h.steer("r", "premier")
        h.onNetworkChanged(true)
        waitUntil("running again") { h.status("r")!!.state == RunState.RUNNING }
        waitUntil("the flush was tried and refused") { a.refused.isNotEmpty() }
        assertEquals(listOf("premier"), q.forRun("r").map { it.text })
        a.take = true
        h.steer("r", "deuxième")
        waitUntil("both delivered") { a.steers.size == 2 }
        assertEquals(listOf("premier", "deuxième"), a.steers.toList())
        waitUntil { q.items.value.isEmpty() }
    }
}
