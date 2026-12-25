package com.jarves.mh.outlaw.sec12

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.run.RunState
import com.jarves.mh.outlaw.run.ScheduleGuard
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.ScheduleRunState
import com.jarves.mh.outlaw.run.ScheduleStore
import com.jarves.mh.outlaw.run.Schedules
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC12 (IDEAS-1 RV SHOULD-5): the schedule's max duration is enforced by the HOST — a run stuck in a long tool call or an
 * unanswered approval is cancelled at firedAt + cap + grace, measured on a fake clock, once, and never approved.
 */
class Sec12ScheduleMaxDurationTest {
    private val zone = ZoneId.of("Africa/Abidjan")
    private var now = 1_760_000_000_000L
    private val cancelled = Collections.synchronizedList(mutableListOf<String>())
    private val capMs = ScheduleGuard.DEFAULT_MAX_RUN_MINUTES * 60_000L

    private var armThrows = false
    private var armError = false
    private class BoomError : Error("boom")

    private fun schedules(watchdog: CoroutineScope? = null, clock: () -> Long = { now }) = Schedules(
        ScheduleStore(File(Files.createTempDirectory("sec12").toFile(), "s.json")), { }, { ProjectApprovalMode.DEMANDER },
        { if (armError) throw BoomError(); if (armThrows) throw IllegalStateException("alarm service down token=sk-SECRET-123") }, clock, { zone },
        cancelRun = { id -> cancelled += id }, watchdog = watchdog,
    )

    @Test fun aRunPastCapPlusGraceIsCancelledByTheHostOnce() = runBlocking {
        val s = schedules()
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 1
        val id = s.fireDue().single()
        val firedAt = now
        now = firedAt + capMs + Schedules.MAX_DURATION_GRACE_MS - 1
        assertTrue(s.enforceMaxDuration().isEmpty())
        assertTrue(cancelled.isEmpty())
        now = firedAt + capMs + Schedules.MAX_DURATION_GRACE_MS
        assertEquals(listOf(id), s.enforceMaxDuration())
        assertEquals(listOf(id), cancelled.toList())
        val h = s.list.value.single().history.single()
        assertEquals(ScheduleRunState.FAILED, h.state)
        assertEquals(Schedules.MAX_DURATION_DETAIL, h.detail)
        now += 3_600_000L
        assertTrue(s.enforceMaxDuration().isEmpty())
        assertEquals(1, cancelled.size)
    }

    @Test fun aRunThatEndedIsNeverCancelled() = runBlocking {
        val s = schedules()
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 1
        val id = s.fireDue().single()
        s.onRunStatus(id, RunState.DONE)
        now += capMs * 10
        assertTrue(s.enforceMaxDuration().isEmpty())
        assertTrue(cancelled.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun theWatchdogCutsTheRunWithoutAnyOtherCall() = runBlocking {
        val sched = TestCoroutineScheduler()
        val base = now
        val s = schedules(CoroutineScope(StandardTestDispatcher(sched)), clock = { base + sched.currentTime })
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        sched.advanceTimeBy(t.nextAt!! + 1 - base); sched.runCurrent()
        val id = s.fireDue().single()
        sched.advanceTimeBy(capMs); sched.runCurrent()
        assertTrue("not before cap + grace", cancelled.isEmpty())
        sched.advanceTimeBy(Schedules.MAX_DURATION_GRACE_MS + 1); sched.runCurrent()
        assertEquals(listOf(id), cancelled.toList())
    }

    /** RV-SEC12b S-1: the bookkeeping write (here the alarm re-arm) failing must not keep the over-cap run alive. */
    @Test fun aFailingBookkeepingWriteStillCancelsTheRun() = runBlocking {
        val s = schedules()
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 1
        val id = s.fireDue().single()
        now += capMs + Schedules.MAX_DURATION_GRACE_MS
        armThrows = true
        assertEquals(listOf(id), s.enforceMaxDuration())
        assertEquals(listOf(id), cancelled.toList())
        assertEquals(ScheduleRunState.FAILED, s.list.value.single().history.single().state)
        now += 3_600_000L
        assertTrue(s.enforceMaxDuration().isEmpty())
        assertEquals(1, cancelled.size)
    }

    /** RV-SEC12c NIT-1: a swallowed bookkeeping failure is logged by exception class only — never its message. */
    @Test fun aSwallowedBookkeepingFailureLogsOnlyItsClassName() = runBlocking {
        val s = schedules()
        val logs = Collections.synchronizedList(mutableListOf<String>())
        s.bookkeepingLog = { logs += it }
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 1
        val id = s.fireDue().single()
        now += capMs + Schedules.MAX_DURATION_GRACE_MS
        armThrows = true
        assertEquals(listOf(id), s.enforceMaxDuration())
        assertEquals(listOf(id), cancelled.toList())
        assertTrue("logged: $logs", logs.isNotEmpty() && logs.all { it.contains("java.lang.IllegalStateException") })
        assertTrue("message leaked: $logs", logs.none { it.contains("SECRET") || it.contains("token") || it.contains("alarm service") })
    }

    /** RV-SEC12c NIT-2: an Error (not an Exception) thrown by a bookkeeping step is never swallowed by the guard. */
    @Test fun anErrorInBookkeepingIsRethrown() = runBlocking {
        val s = schedules()
        s.bookkeepingLog = { }
        val t = s.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        now = t.nextAt!! + 1
        val id = s.fireDue().single()
        now += capMs + Schedules.MAX_DURATION_GRACE_MS
        armError = true
        val thrown = try { s.enforceMaxDuration(); null } catch (e: Throwable) { e }
        assertTrue("expected BoomError, got $thrown", thrown is BoomError)
        assertTrue(id.isNotEmpty())
    }
}
