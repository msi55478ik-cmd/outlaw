package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.StopReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.util.Collections

/**
 * IDEAS-3 (RV-IDEAS2 MUST-1/2, S1-S5): the start-up sweep never re-runs a run the host is resuming (it waits for the
 * journal), "this process" is a token not the wall clock, and the re-run is bounded to a fresh, process-death interruption.
 */
class IdeasScheduleRecoveryOrderTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_700_000_000_000L
    private val submitted: MutableList<RunSpec> = Collections.synchronizedList(mutableListOf())
    private var n = 0
    private var onSubmit: suspend (RunSpec) -> Unit = {}

    private fun file() = File(tmp.root, "schedules.json")
    private fun process(submitTo: MutableList<RunSpec> = submitted) = Schedules(
        ScheduleStore(file()), submit = { onSubmit(it); submitTo += it }, projectMode = { ProjectApprovalMode.AUTO },
        clock = { now }, zone = { ZoneId.of("UTC") }, newId = { "id${n++}" }, projectExists = { true },
    )

    private suspend fun firstRunOf(s: Schedules): String {
        val t = s.add("p", "c", "t", "fais le point", ProjectApprovalMode.AUTO, 0, 5, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 1
        return s.fireDue().single()
    }

    private fun line(s: Schedules, id: String) = s.list.value.single().history.single { it.runId == id }

    /** MUST-1: production order — the sweep is launched before the host loaded its journal, and must wait for it. */
    @Test fun theSweepWaitsForTheJournal_aRunTheHostResumesIsNeverReRun() = runBlocking {
        val root = tmp.newFolder("runs")
        // Process 1: the slot fires and the host journals the run RUNNING; then the app is killed.
        onSubmit = { spec -> FileRunJournal(root).saveStatusNow(RunStatus(spec, RunState.RUNNING)) }
        val first = firstRunOf(process())
        onSubmit = {}
        now += 60_000
        // Process 2: Application order — Schedules + sweep wired first, the host's journal rebuilt after.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val host = RunHostImpl(FileRunJournal(root), scope)
            val again = Collections.synchronizedList(mutableListOf<RunSpec>())
            val p2 = process(again)
            ScheduleWiring.startRecovery(scope, host::awaitJournalLoaded, p2, { host.status(it)?.state }, host.runs, { true }) {}
            delay(300)
            assertTrue("the sweep must not run before the journal is loaded", again.isEmpty())
            assertFalse(line(p2, first).interrupted)
            host.recover()
            delay(500)
            assertTrue("a run the host resumes is left to the host", again.isEmpty())
            assertEquals(ScheduleRunState.LAUNCHED, line(p2, first).state)
            assertFalse(line(p2, first).interrupted)
            assertTrue(host.status(first) != null)
        } finally { scope.cancel() }
    }

    /** MUST-1: once loaded, a line the host has no record of is still re-run once (the wait does not swallow recovery). */
    @Test fun afterTheJournal_aLostRunIsReRunOnce_andTheEngineIsBroughtUp() = runBlocking {
        val root = tmp.newFolder("runs")
        val first = firstRunOf(process()) // never reached the host's journal
        now += 60_000
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val host = RunHostImpl(FileRunJournal(root), scope)
            val again = Collections.synchronizedList(mutableListOf<RunSpec>())
            val p2 = process(again)
            var woke = 0
            ScheduleWiring.startRecovery(scope, host::awaitJournalLoaded, p2, { host.status(it)?.state }, host.runs, { true }) { woke++ }
            host.recover()
            delay(500)
            assertEquals(1, again.size)
            assertTrue(line(p2, first).interrupted)
            assertEquals(again.single().runId, line(p2, first).relaunchedAs)
            assertEquals(1, woke) // S4: the re-run does not sit queued until the person opens the app
        } finally { scope.cancel() }
    }

    /** MUST-2: the wall clock steps back right after start; the run this process just fired is not taken for lost. */
    @Test fun aClockStepBack_neverMakesThisProcessRunLookLost() = runBlocking {
        val s0 = process()
        val t = s0.add("p", "c", "t", "x", ProjectApprovalMode.AUTO, 0, 5, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 3_600_000 // the new process starts with a fast RTC
        val p = process()
        now = t.nextAt + 1 // NITZ/NTP corrects it
        var swept: List<String>? = null
        onSubmit = { swept = p.recoverInterrupted { null } } // the host has no record yet
        val fired = p.fireDue()
        assertEquals(1, fired.size)
        assertEquals(emptyList<String>(), swept)
        assertEquals(1, submitted.size)
        assertTrue(p.list.value.single().history.none { it.interrupted })
    }

    /** S3 (fixed by MUST-2's token): a process starting with the clock BEHIND still recovers the previous process's line. */
    @Test fun aClockBehindAtBoot_stillRecoversThePreviousProcessLine() = runBlocking {
        val first = firstRunOf(process())
        now -= 3_600_000
        val p2 = process()
        assertEquals(1, p2.recoverInterrupted { null }.size)
        assertTrue(line(p2, first).interrupted)
        assertEquals(2, submitted.size)
    }

    /** S1: an interrupted line older than a day is only marked, never re-run. */
    @Test fun aStaleInterruptedLine_isOnlyMarked() = runBlocking {
        val first = firstRunOf(process())
        now += Schedules.STALE_RERUN_MS + 1
        val p2 = process()
        assertTrue(p2.recoverInterrupted { null }.isEmpty())
        assertTrue(line(p2, first).interrupted)
        assertNull(line(p2, first).relaunchedAs)
        assertEquals(1, submitted.size)
    }

    /** S1: after the phone was off past the next slot, the missed slot fires and the interrupted one is not re-run too. */
    @Test fun aScheduleAlreadyDueAgain_firesTheMissedSlotOnly() = runBlocking {
        val first = firstRunOf(process())
        val p2 = process()
        now = p2.list.value.single().nextAt!! + 1
        assertTrue(p2.recoverInterrupted { null }.isEmpty())
        assertTrue(line(p2, first).interrupted)
        assertEquals(1, p2.fireDue().size)
        assertEquals(2, submitted.size)
    }

    /** S1: a « lancé » line written by an older build (no process token) is only marked. */
    @Test fun aLineFromAnOlderBuild_isOnlyMarked() = runBlocking {
        val first = firstRunOf(process())
        file().writeText(file().readText().replace(Regex(",?\"proc\":\"[^\"]*\""), ""))
        now += 60_000
        val p2 = process()
        assertTrue(p2.recoverInterrupted { null }.isEmpty())
        assertTrue(line(p2, first).interrupted)
        assertEquals(1, submitted.size)
    }

    /** S2: only a crash end caused by the restart counts as interrupted; an engine error mid-run is a plain « échec ». */
    @Test fun onlyARestartCrashEnd_isInterrupted() = runBlocking {
        val texts = RunTexts()
        fun st(id: String, detail: String) = RunStatus(
            RunSpec(id, EngineId.OUTLAW, "p", "c", "x", ProjectApprovalMode.AUTO, emptySet()),
            RunState.FAILED, detail = detail, stopReason = StopReason.CRASH,
        )
        val got = mutableMapOf<String, Boolean>()
        ScheduleWiring.follow(
            flowOf(listOf(st("sched-a", "clé refusée"), st("sched-b", texts.interruptedByRestart), st("sched-c", texts.resumeImpossible))),
            restartEnd = { ScheduleWiring.isRestartEnd(it, texts) },
        ) { id, _, _, crashed -> got[id] = crashed }
        assertEquals(mapOf("sched-a" to false, "sched-b" to true, "sched-c" to true), got)
    }

    /** S5: a schedule that was off in a file from before IDEAS-2 loads as turned off by the person (never re-run). */
    @Test fun aLegacyOffSchedule_loadsAsOffByPerson() = runBlocking {
        val s = process()
        s.add("p", "c", "t", "x", ProjectApprovalMode.AUTO, 0, 5, ScheduleRepeat.DAILY)
        s.setEnabled(s.list.value.single().id, false)
        file().writeText(file().readText().replace(Regex(",?\"offByPerson\":(true|false)"), ""))
        assertTrue(ScheduleStore(file()).load().single().offByPerson)
        s.setEnabled(s.list.value.single().id, true)
        file().writeText(file().readText().replace(Regex(",?\"offByPerson\":(true|false)"), ""))
        assertFalse(ScheduleStore(file()).load().single().offByPerson)
    }
}
