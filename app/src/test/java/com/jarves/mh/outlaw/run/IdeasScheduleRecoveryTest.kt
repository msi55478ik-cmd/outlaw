package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.StopReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
 * IDEAS-2: a scheduled run interrupted by an app kill, a crash or a reboot is marked « interrompue » and re-run ONCE on its
 * own — idempotent (two triggers, one re-run), bounded (no loop), in the stricter mode of NOW (never upgraded to Auto).
 * A new [Schedules] over the same file is the app's next process after a kill.
 */
class IdeasScheduleRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_700_000_000_000L
    private val submitted: MutableList<RunSpec> = Collections.synchronizedList(mutableListOf())
    private val modes = mutableMapOf("p" to ProjectApprovalMode.AUTO)
    private val existing = mutableSetOf("p")
    private var n = 0
    private val armed = mutableListOf<Pair<Long?, Boolean>>()
    private var onSubmit: (RunSpec) -> Unit = {}

    private fun file() = File(tmp.root, "schedules.json")
    private fun process() = Schedules(
        ScheduleStore(file()), submit = { onSubmit(it); submitted += it }, projectMode = { modes[it] ?: ProjectApprovalMode.DEMANDER },
        clock = { now }, zone = { ZoneId.of("UTC") }, newId = { "id${n++}" }, projectExists = { it in existing },
        armWithOpen = { at, open -> armed += at to open },
    )

    private fun firstRunOf(s: Schedules, mode: ProjectApprovalMode = ProjectApprovalMode.AUTO): String = runBlocking {
        val t = s.add("p", "c", "t", "fais le point", mode, 0, 5, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 1
        s.fireDue().single()
    }

    @Test fun theRunLineIsPersistedBeforeTheSubmit() {
        var seen: List<ScheduleRun>? = null
        onSubmit = { spec -> seen = ScheduleStore(file()).load().single().history.filter { it.runId == spec.runId } }
        firstRunOf(process())
        assertEquals(ScheduleRunState.LAUNCHED, seen!!.single().state)
        assertEquals(1, seen.single().attempt)
    }

    @Test fun aFailedSubmitTakesItsLineAway() = runBlocking {
        val s = process()
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.AUTO, 0, 5, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 1
        onSubmit = { error("queue full") }
        assertTrue(s.fireDue().isEmpty())
        assertTrue(s.list.value.single().history.isEmpty())
        assertTrue(ScheduleStore(file()).load().single().history.isEmpty())
    }

    @Test fun killMidRun_exactlyOneReRun_markedInterrompueRelancee() = runBlocking {
        val first = firstRunOf(process())
        now += 60_000 // the app was killed; the next process starts
        val p2 = process()
        val again = p2.recoverInterrupted { null } // the run host has no record of it
        assertEquals(1, again.size)
        assertEquals(2, submitted.size)
        assertEquals(again.single(), submitted.last().runId)
        val h = p2.list.value.single().history
        val old = h.single { it.runId == first }
        assertTrue(old.interrupted)
        assertEquals(again.single(), old.relaunchedAs)
        assertEquals(ScheduleRunState.FAILED, old.state)
        val re = h.single { it.runId == again.single() }
        assertEquals(2, re.attempt)
        assertEquals(ScheduleRunState.LAUNCHED, re.state)
        val stored = ScheduleStore(file()).load().single().history
        assertEquals(again.single(), stored.single { it.runId == first }.relaunchedAs)
        assertEquals(2, stored.single { it.runId == again.single() }.attempt)
        // The next start (a boot after the kill) while the host runs the re-run: nothing more.
        now += 60_000
        assertTrue(process().recoverInterrupted { id -> if (id == again.single()) RunState.RUNNING else null }.isEmpty())
        assertEquals(2, submitted.size)
    }

    @Test fun twoTriggers_oneReRun() = runBlocking {
        val first = firstRunOf(process())
        now += 60_000
        val p2 = process()
        // The host's crash end AND the start-up sweep both see it, concurrently: one re-run.
        val a = async(Dispatchers.Default) { p2.onHostStatus(first, RunState.FAILED, "Interrompue par un redémarrage", interrupted = true) }
        val b = async(Dispatchers.Default) { p2.recoverInterrupted { null } }
        a.await(); b.await()
        p2.recoverInterrupted { null }
        p2.onHostStatus(first, RunState.FAILED, "Interrompue par un redémarrage", interrupted = true)
        process().recoverInterrupted { null }
        assertEquals(2, submitted.size)
        val h = p2.list.value.single().history
        assertEquals(1, h.count { it.interrupted })
        assertEquals(1, h.count { it.attempt == 2 })
    }

    @Test fun theHostsCrashEndReRunsOnce() = runBlocking {
        val s = process()
        val first = firstRunOf(s)
        s.onHostStatus(first, RunState.FAILED, "moteur arrêté", interrupted = true)
        assertEquals(2, submitted.size)
        assertTrue(s.list.value.single().history.single { it.runId == first }.interrupted)
        // an ordinary failure is just « échec », never re-run
        val re = submitted.last().runId
        s.onHostStatus(re, RunState.FAILED, "Projet hors ligne", interrupted = false)
        assertEquals(2, submitted.size)
        val line = s.list.value.single().history.single { it.runId == re }
        assertEquals(ScheduleRunState.FAILED, line.state)
        assertFalse(line.interrupted)
    }

    @Test fun attemptsAreCapped_aReRunInterruptedAgainIsNotReRun() = runBlocking {
        firstRunOf(process())
        now += 60_000
        val re = process().recoverInterrupted { null }.single()
        now += 60_000 // killed again during the re-run
        val p3 = process()
        assertTrue(p3.recoverInterrupted { null }.isEmpty())
        assertEquals(2, submitted.size)
        val line = p3.list.value.single().history.single { it.runId == re }
        assertTrue(line.interrupted)
        assertNull(line.relaunchedAs)
        assertEquals(ScheduleRunState.FAILED, line.state)
        p3.onHostStatus(re, RunState.FAILED, "x", interrupted = true)
        assertEquals(2, submitted.size)
    }

    @Test fun theReRunTakesTheStricterModeNow() = runBlocking {
        firstRunOf(process())
        assertEquals(ProjectApprovalMode.AUTO, submitted.single().startMode)
        modes["p"] = ProjectApprovalMode.DEMANDER
        now += 60_000
        val p2 = process()
        p2.recoverInterrupted { null }
        assertEquals(ProjectApprovalMode.DEMANDER, submitted.last().startMode)
        assertEquals(ProjectApprovalMode.DEMANDER, p2.list.value.single().history.last().mode)
    }

    @Test fun aDemanderScheduleIsReRunInDemander_evenWhenTheProjectIsAuto() = runBlocking {
        firstRunOf(process(), ProjectApprovalMode.DEMANDER)
        modes["p"] = ProjectApprovalMode.AUTO
        now += 60_000
        process().recoverInterrupted { null }
        assertEquals(listOf(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.DEMANDER), submitted.map { it.startMode })
    }

    @Test fun projectGone_noReRun_scheduleTurnedOff() = runBlocking {
        val first = firstRunOf(process())
        existing.clear(); existing += "other"
        now += 60_000
        val p2 = process()
        assertTrue(p2.recoverInterrupted { null }.isEmpty())
        assertEquals(1, submitted.size)
        val s = p2.list.value.single()
        assertFalse(s.enabled)
        assertNull(s.nextAt)
        val line = s.history.single { it.runId == first }
        assertTrue(line.interrupted)
        assertNull(line.relaunchedAs)
    }

    @Test fun turnedOffByThePerson_noReRun() = runBlocking {
        val p1 = process()
        firstRunOf(p1)
        p1.setEnabled(p1.list.value.single().id, false)
        now += 60_000
        assertTrue(process().recoverInterrupted { null }.isEmpty())
        assertEquals(1, submitted.size)
    }

    @Test fun aRunTheHostStillHolds_isLeftToTheHost() = runBlocking {
        firstRunOf(process())
        now += 60_000
        assertTrue(process().recoverInterrupted { RunState.QUEUED }.isEmpty())
        assertEquals(1, submitted.size)
    }

    @Test fun aRunStartedByThisProcess_isNeverTakenForLost() = runBlocking {
        val s = process()
        firstRunOf(s)
        assertTrue(s.recoverInterrupted { null }.isEmpty())
        assertEquals(1, submitted.size)
    }

    @Test fun theBootReceiverStaysOnWhileARunIsOpen() = runBlocking {
        val s = process()
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.AUTO, 0, 5, ScheduleRepeat.ONCE)
        now = t.nextAt!! + 1
        val id = s.fireDue().single()
        assertEquals(null to true, armed.last())
        s.onRunStatus(id, RunState.DONE)
        assertEquals(null to false, armed.last())
    }

    @Test fun followCarriesTheHostsCrashEnd() = runBlocking {
        fun st(id: String, state: RunState, why: StopReason?) = RunStatus(
            RunSpec(runId = id, engine = EngineId.OUTLAW, projectId = "p", chatId = "c", prompt = "x", startMode = ProjectApprovalMode.DEMANDER),
            state, stopReason = why,
        )
        val got = mutableListOf<Pair<String, Boolean>>()
        ScheduleWiring.follow(flowOf(listOf(st("sched-1", RunState.FAILED, StopReason.CRASH), st("sched-2", RunState.FAILED, null)))) { id, _, _, crashed -> got += id to crashed }
        assertEquals(listOf("sched-1" to true, "sched-2" to false), got)
    }
}
