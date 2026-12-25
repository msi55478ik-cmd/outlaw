package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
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

/** IDEAS-1 (4): permissions re-checked at each run, run history, max duration, cap on active schedules, loop expiry. */
class IdeasScheduleGuardTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_700_000_000_000L
    private val submitted = mutableListOf<RunSpec>()
    private val modes = mutableMapOf("p" to ProjectApprovalMode.AUTO)
    private val existing = mutableSetOf("p")
    private var n = 0

    private fun file() = File(tmp.root, "schedules.json")
    private fun schedules() = Schedules(
        ScheduleStore(file()), submit = { submitted += it }, projectMode = { modes[it] ?: ProjectApprovalMode.DEMANDER },
        clock = { now }, zone = { ZoneId.of("UTC") }, newId = { "id${n++}" }, projectExists = { it in existing },
    )

    @Test fun modeIsRecheckedAtEachRun_andRecordedInHistory_withMaxDuration() = runBlocking {
        val s = schedules()
        val t = s.add("p", "c", "t", "fais le point", ProjectApprovalMode.AUTO, 0, 5, ScheduleRepeat.HOURLY)
        modes["p"] = ProjectApprovalMode.DEMANDER
        now = t.nextAt!! + 1
        val fired = s.fireDue()
        assertEquals(1, fired.size)
        assertEquals(ProjectApprovalMode.DEMANDER, submitted.single().startMode)
        assertEquals(ScheduleGuard.DEFAULT_MAX_RUN_MINUTES * 60_000L, submitted.single().limits!!.maxRunMillis)
        val h = s.list.value.single().history.single()
        assertEquals(ScheduleRunState.LAUNCHED, h.state)
        assertEquals(ProjectApprovalMode.DEMANDER, h.mode)
        s.onRunStatus(fired.single(), RunState.DONE)
        assertEquals(ScheduleRunState.DELIVERED, s.list.value.single().history.single().state)
        // persisted and read back
        assertEquals(ScheduleRunState.DELIVERED, ScheduleStore(file()).load().single().history.single().state)
    }

    /** IDEAS-1d (RV SHOULD-6): never escalates — a Demander schedule stays Demander even when the project is now Auto. */
    @Test fun aDemanderScheduleNeverEscalatesToAuto_evenWhenTheProjectIsAuto() = runBlocking {
        val s = schedules()
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        modes["p"] = ProjectApprovalMode.AUTO
        now = t.nextAt!! + 1
        assertEquals(1, s.fireDue().size)
        assertEquals(ProjectApprovalMode.DEMANDER, submitted.single().startMode)
        assertEquals(ProjectApprovalMode.DEMANDER, s.list.value.single().history.single().mode)
    }

    @Test fun aScheduleWhoseProjectIsGone_isTurnedOff_neverRun() = runBlocking {
        val s = schedules()
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        existing.clear()
        now = t.nextAt!! + 1
        assertTrue(s.fireDue().isEmpty())
        assertTrue(submitted.isEmpty())
        val after = s.list.value.single()
        assertFalse(after.enabled)
        assertEquals(ScheduleRunState.FAILED, after.history.single().state)
    }

    @Test fun failedOrCancelledRun_isAnEchecInHistory() = runBlocking {
        val s = schedules()
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 1
        val id = s.fireDue().single()
        s.onRunStatus(id, RunState.CANCELLED, "arrêté")
        assertEquals(ScheduleRunState.FAILED, s.list.value.single().history.single().state)
    }

    @Test fun activeSchedulesAreCapped() {
        val s = schedules()
        repeat(ScheduleGuard.MAX_ACTIVE) { s.add("p", "c", "t$it", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY) }
        val thrown = runCatching { s.add("p", "c", "trop", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY) }.exceptionOrNull()
        assertTrue(thrown is ScheduleLimitException)
        assertEquals(ScheduleGuard.MAX_ACTIVE, s.list.value.size)
    }

    @Test fun anHourlyLoopExpiresAfterSevenDays() = runBlocking {
        val s = schedules()
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 0, 0, ScheduleRepeat.HOURLY)
        assertEquals(t.createdAt + ScheduleGuard.LOOP_EXPIRY_MS, t.expiresAt)
        now = t.expiresAt!! - 1
        s.fireDue()
        val after = s.list.value.single()
        assertFalse(after.enabled)
        assertNull(after.nextAt)
        // a daily schedule has no expiry
        assertNull(s.add("p", "c", "d", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY).expiresAt)
    }
}
