package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList

/** H6d: the two MUSTs of RV-H6b (each test fails on h6b 08be22b). */
class H6dMustTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }

    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private class FakeAdapter : EngineAdapter, SteerableEngine {
        override val id = EngineId.OUTLAW
        val starts = CopyOnWriteArrayList<String>()
        val steers = CopyOnWriteArrayList<String>()
        @Volatile var take = true
        @Volatile var onStart: suspend (RunSpec, suspend (RuntimeEvent) -> Unit) -> Unit = { s, emit -> emit(RuntimeEvent.SessionStarted(s.runId)) }
        override suspend fun start(spec: RunSpec, emit: suspend (RuntimeEvent) -> Unit): String { starts += spec.runId; onStart(spec, emit); return "sess-" + spec.runId }
        override suspend fun resume(runId: String, engineSessionId: String, emit: suspend (RuntimeEvent) -> Unit): Boolean = true
        override suspend fun stop(runId: String) {}
        override suspend fun steer(runId: String, text: String): Boolean { if (!take) return false; steers += text; return true }
    }

    private fun spec(id: String, conds: Set<RunCondition> = setOf(RunCondition.NETWORK)) =
        RunSpec(id, EngineId.OUTLAW, "p", "c-$id", "prompt $id", ProjectApprovalMode.DEMANDER, conds)

    private suspend fun waitUntil(what: String = "", f: () -> Boolean) {
        withTimeout(5_000) { while (!f()) delay(10) }
        assertTrue(what, f())
    }

    private val zone = ZoneId.of("Europe/Paris")
    private fun at(h: Int, mi: Int) = ZonedDateTime.of(2026, 10, 16, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    /** M1: the alarm's receiver and the app's onCreate both call fireDue() on a cold start: ONE run for the slot. */
    @Test fun m1_twoConcurrentFireDue_submitTheDueSlotExactlyOnce() = runBlocking {
        val now = at(7, 1)
        val submitted = CopyOnWriteArrayList<RunSpec>()
        val gate = CompletableDeferred<Unit>()
        val file = File(tmp.root, "schedules.json")
        val s = Schedules(ScheduleStore(file), { spec -> submitted += spec; gate.await() }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone })
        val daily = s.add("p", "c", "tests", "run the tests", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY)
        // The schedule was created before 7:00 (nextAt today 7:00), it is now 7:01: due.
        val due = daily.copy(nextAt = at(7, 0))
        ScheduleStore(file).save(listOf(due))
        val s2 = Schedules(ScheduleStore(file), { spec -> submitted += spec; gate.await() }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone })
        val first = scope().async { s2.fireDue() }
        waitUntil("first submit is suspended") { submitted.size == 1 }
        val second = scope().async { s2.fireDue() }
        delay(300)
        gate.complete(Unit)
        val ids = first.await() + second.await()
        assertEquals("one run for one slot", 1, submitted.size)
        assertEquals(1, ids.size)
        assertEquals(ZonedDateTime.of(2026, 10, 17, 7, 0, 0, 0, zone).toInstant().toEpochMilli(), ScheduleStore(file).load().single().nextAt)
        assertTrue(s.list.value.isNotEmpty())
    }

    /** M2: words typed to a run waiting in the queue reach its engine once the run starts (no network change needed). */
    @Test fun m2_wordsSteeredToAQueuedRun_reachTheEngineWhenThePumpStartsIt() = runBlocking {
        val a = FakeAdapter()
        val h = RunHostImpl(FileRunJournal(tmp.newFolder()), scope()).also { it.register(a) }
        val q = OfflineQueue(File(tmp.root, "offline.json"))
        h.offlineQueue = q
        var c = DeviceConditions(unmetered = false)
        h.admission = TaskQueue({ c })::admit
        h.submit(spec("r", setOf(RunCondition.NETWORK, RunCondition.UNMETERED)))
        assertEquals(RunState.QUEUED, h.status("r")!!.state)
        h.steer("r", "ajoute aussi un test")
        assertEquals(listOf("ajoute aussi un test"), q.items.value.map { it.text })
        c = DeviceConditions(unmetered = true)
        h.pump()
        waitUntil("running") { h.status("r")?.state == RunState.RUNNING }
        waitUntil("the engine got the words") { a.steers == listOf("ajoute aussi un test") }
        waitUntil { q.items.value.isEmpty() }
    }

    /** M2: a steer the engine could not take now goes again at its next turn boundary. */
    @Test fun m2_aSteerTheEngineDidNotTake_goesAtItsNextTurnBoundary() = runBlocking {
        val a = FakeAdapter()
        val h = RunHostImpl(FileRunJournal(tmp.newFolder()), scope()).also { it.register(a) }
        val q = OfflineQueue(File(tmp.root, "offline2.json"))
        h.offlineQueue = q
        h.submit(spec("r"))
        waitUntil("running") { h.status("r")?.state == RunState.RUNNING }
        a.take = false
        h.steer("r", "et le README")
        assertTrue(a.steers.isEmpty())
        assertEquals(listOf("et le README"), q.items.value.map { it.text })
        a.take = true
        h.record("r", RuntimeEvent.ToolStarted("r", "shell", "npm test"))
        waitUntil("delivered at the next boundary") { a.steers == listOf("et le README") }
        waitUntil { q.items.value.isEmpty() }
    }
}
