package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.util.Collections

/**
 * IDEAS-4 (RV-IDEAS3 SHOULD-1/2): the S1 stale rule — a newer slot claimed, not the last line, too old, due again — is
 * decided under the schedules' lock for EVERY re-run: the start-up sweep racing the alarm receiver's fireDue (SHOULD-1)
 * and the run host's crash end (SHOULD-2). The same job never runs twice in a row; a fresh lost slot still re-runs once.
 * A new [Schedules] over the same file is the app's next process after a kill.
 */
class IdeasScheduleStaleRaceTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_700_000_000_000L
    private val submitted: MutableList<RunSpec> = Collections.synchronizedList(mutableListOf())
    private var n = 0
    private var duringProjectMode: () -> Unit = {}

    private fun file() = File(tmp.root, "schedules.json")
    private fun process() = Schedules(
        ScheduleStore(file()), submit = { submitted += it },
        projectMode = { duringProjectMode(); ProjectApprovalMode.AUTO },
        clock = { now }, zone = { ZoneId.of("UTC") }, newId = { "id${n++}" }, projectExists = { true },
    )

    private fun firstRun(repeat: ScheduleRepeat): String = runBlocking {
        val s = process()
        val t = s.add("p", "c", "t", "fais le point", ProjectApprovalMode.AUTO, 0, 5, repeat)
        now = t.nextAt!! + 1
        s.fireDue().single()
    }

    private fun line(runId: String): ScheduleRun = ScheduleStore(file()).load().single().history.single { it.runId == runId }

    private fun assertOnlyMarked(runId: String) {
        val l = line(runId)
        assertEquals(ScheduleRunState.FAILED, l.state)
        assertTrue(l.interrupted)
        assertNull("an interrupted line must not be re-run", l.relaunchedAs)
    }

    @Test fun theSweepRacingTheAlarmsFireDue_firesTheNewSlotOnly() = runBlocking {
        val first = firstRun(ScheduleRepeat.HOURLY)
        submitted.clear()
        // The next slot's alarm cold-starts a new process: its receiver's fireDue claims the slot (nextAt advanced and
        // saved), and the start-up sweep runs between that claim and the slot's « lancé » line.
        val p2 = process()
        now = p2.list.value.single().nextAt!! + 1
        var swept = false
        duringProjectMode = {
            if (!swept) { swept = true; runBlocking { p2.recoverInterrupted { null } } }
        }
        val fired = p2.fireDue()
        assertTrue("the sweep ran inside fireDue", swept)
        assertEquals(1, fired.size)
        assertEquals("one submit: the new slot only", listOf(fired.single()), submitted.map { it.runId })
        assertOnlyMarked(first)
        // and nothing is re-run later either: at the next process start the run host still holds the new slot's run (it
        // was submitted, so the host journaled it) and the old line is already « interrompue ». IDEAS-4b: the host must be
        // modelled — a `{ null }` host would claim the host LOST the new slot too, and a fresh lost slot rightly re-runs once.
        duringProjectMode = {}
        val held = submitted.map { it.runId }.toSet()
        assertTrue(process().recoverInterrupted { id -> if (id in held) RunState.RUNNING else null }.isEmpty())
        assertEquals("still one submit: the old slot is never re-run", 1, submitted.size)
        assertOnlyMarked(first)
    }

    @Test fun theHostCrashEnd_afterTheMissedSlotFired_onlyMarks() = runBlocking {
        val first = firstRun(ScheduleRepeat.HOURLY)
        submitted.clear()
        val p2 = process()
        now = p2.list.value.single().nextAt!! + 1
        val missed = p2.fireDue().single() // start-up: the slot missed while the phone was off fires
        now += 60_000 // the host abandons the old run nobody resumed (interruptedByRestart)
        p2.onHostStatus(first, RunState.FAILED, "Interrompue par un redémarrage", interrupted = true)
        assertEquals(listOf(missed), submitted.map { it.runId })
        assertOnlyMarked(first)
    }

    @Test fun theHostCrashEnd_ofALineOlderThanADay_onlyMarks() = runBlocking {
        val first = firstRun(ScheduleRepeat.WEEKLY)
        submitted.clear()
        now += Schedules.STALE_RERUN_MS + 1 // not due again yet (weekly): only the age makes it stale
        val p2 = process()
        p2.onHostStatus(first, RunState.FAILED, "Reprise impossible après redémarrage", interrupted = true)
        assertTrue(submitted.isEmpty())
        assertOnlyMarked(first)
    }

    @Test fun theHostCrashEnd_ofAFreshPreviousProcessLine_stillReRunsOnce() = runBlocking {
        val first = firstRun(ScheduleRepeat.HOURLY)
        submitted.clear()
        now += 60_000
        val p2 = process()
        p2.onHostStatus(first, RunState.FAILED, "Interrompue par un redémarrage", interrupted = true)
        p2.onHostStatus(first, RunState.FAILED, "Interrompue par un redémarrage", interrupted = true)
        assertEquals(1, submitted.size)
        val l = line(first)
        assertTrue(l.interrupted)
        assertEquals(submitted.single().runId, l.relaunchedAs)
        assertEquals(2, line(submitted.single().runId).attempt)
    }
}
