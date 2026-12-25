package com.jarves.mh.ui.agy

import com.jarves.mh.runtime.AgyReportPreempted
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Critic round 2 SHOULD 1 / SHOULD 2: the /usage tap never starts a second agy mid-turn, taps share one agy, answers last
 * a minute (failures a few seconds), and the rows belong to one agy account. A counting fake stands for `agy --print`.
 */
class AgyReportCacheTest {
    private var now = 1_000_000L
    private val cache = AgyReportCache { now }
    private val calls = AtomicInteger()
    private val rows = listOf(listOf("gemini-3-pro", "42 %"))
    private val agy: suspend () -> List<List<String>> = { calls.incrementAndGet(); rows }
    private val failingAgy: suspend () -> List<List<String>> = { calls.incrementAndGet(); throw IllegalStateException("timeout") }

    @Test fun aFreshAnswerStartsNoAgy() = runBlocking {
        assertEquals(AgyReportCache.Answer.Rows(rows), cache.refresh("usage", "a@x", run = agy))
        now += AgyReportCache.TTL_MS - 1
        cache.refresh("usage", "a@x", run = agy)
        assertEquals("one agy within the minute", 1, calls.get())
        now += 1
        cache.refresh("usage", "a@x", run = agy)
        assertEquals(2, calls.get())
    }

    @Test fun aFailureIsKeptBrieflySoRepeatedTapsStartNoAgy() = runBlocking {
        assertTrue(cache.refresh("usage", "a@x", run = failingAgy) is AgyReportCache.Answer.Failed)
        repeat(5) { cache.refresh("usage", "a@x", run = failingAgy) }
        assertEquals(1, calls.get())
        assertTrue(cache.shown("usage", "a@x") is AgyReportCache.Answer.Failed)
        now += AgyReportCache.FAILURE_TTL_MS
        assertNull("an old failure is not shown", cache.shown("usage", "a@x"))
        cache.refresh("usage", "a@x", run = failingAgy)
        assertEquals(2, calls.get())
    }

    @Test fun rowsBelongToOneAgyAccountAndSignOutClearsThem() = runBlocking {
        cache.refresh("usage", "a@x", run = agy)
        assertNull("another account never sees them", cache.shown("usage", "b@y"))
        cache.refresh("usage", "b@y", run = agy)
        assertEquals("another account runs its own", 2, calls.get())
        cache.clear()
        assertNull(cache.shown("usage", "a@x"))
        assertNull(cache.shown("usage", "b@y"))
    }

    @Test fun tapsShareOneAgy() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val slowAgy: suspend () -> List<List<String>> = { calls.incrementAndGet(); gate.await(); rows }
        val taps = (1..4).map { async { cache.refresh("usage", "a@x", run = slowAgy) } }
        delay(50)
        gate.complete(Unit)
        taps.forEach { assertEquals(AgyReportCache.Answer.Rows(rows), it.await()) }
        assertEquals(1, calls.get())
    }

    @Test fun aTapDuringATurnStartsNoAgyUntilTheTurnEnds() = runBlocking {
        cache.refresh("usage", "a@x", run = agy)
        now += 10 * 60_000L // the last rows are old: a tap shows them, and must not start agy beside the live turn
        val running = AtomicBoolean(true)
        val tap = async { cache.whenIdle("usage", "a@x", running::get, pollMs = 5, run = agy) }
        assertEquals(AgyReportCache.Answer.Rows(rows), cache.shown("usage", "a@x"))
        delay(100)
        assertEquals("no agy while the turn runs", 1, calls.get())
        running.set(false)
        tap.await()
        assertEquals("one agy once it ended", 2, calls.get())
    }

    @Test fun withNothingCachedATapDuringATurnShowsNothingAndWaits() = runBlocking {
        val running = AtomicBoolean(true)
        val tap = async { cache.whenIdle("usage", "a@x", running::get, pollMs = 5, run = agy) }
        delay(50)
        assertNull(cache.shown("usage", "a@x"))
        assertEquals(0, calls.get())
        running.set(false)
        tap.await()
        assertEquals(1, calls.get())
    }

    @Test fun theAfterTurnRefreshRunsAtMostOnceAMinute() = runBlocking {
        val idle = { false }
        repeat(3) { cache.whenIdle("usage", "a@x", idle, run = agy); now += 10_000 } // three short turns in 30 s
        assertEquals(1, calls.get())
        now += AgyReportCache.TTL_MS
        cache.whenIdle("usage", "a@x", idle, run = agy)
        assertEquals(2, calls.get())
    }

    @Test fun aReportStoppedBecauseATurnStartedIsNotCachedAsFailedAndRunsAgainOnceIdle() = runBlocking {
        val running = AtomicBoolean(false)
        // the bridge stops a running report when a turn starts: agy is gone, and the report says so
        val stoppedOnce: suspend () -> List<List<String>> = {
            if (calls.incrementAndGet() == 1) { running.set(true); throw AgyReportPreempted() }
            rows
        }
        val waiter = async { cache.whenIdle("usage", "a@x", running::get, pollMs = 5, run = stoppedOnce) }
        delay(50)
        assertNull("a stopped report is not kept as a failure", cache.shown("usage", "a@x"))
        assertEquals("no second agy while the turn runs", 1, calls.get())
        running.set(false)
        assertEquals(AgyReportCache.Answer.Rows(rows), waiter.await())
        assertEquals("it runs again once the turn ended", 2, calls.get())
    }

    @Test fun theRefreshRechecksTheTurnInsideTheLock() = runBlocking {
        // the poll saw no turn, then a turn started before the lock was taken: agy must not start beside it
        val reads = AtomicInteger()
        val running = AtomicBoolean(false)
        val turn: () -> Boolean = { if (reads.incrementAndGet() == 2) running.set(true); running.get() }
        val startedBesideATurn = AtomicBoolean(false)
        val checkingAgy: suspend () -> List<List<String>> = { if (running.get()) startedBesideATurn.set(true); calls.incrementAndGet(); rows }
        val waiter = async { cache.whenIdle("usage", "a@x", turn, pollMs = 5, run = checkingAgy) }
        delay(50)
        assertEquals("no agy beside the turn that started after the poll", 0, calls.get())
        running.set(false)
        waiter.await()
        assertEquals(1, calls.get())
        assertTrue(!startedBesideATurn.get())
    }

    @Test fun aFailedRefreshKeepsTheLastGoodRowsAndTheirAge() = runBlocking {
        val old = 10 * 60_000L
        cache.refresh("usage", "a@x", run = agy)
        now += old
        val timeout = IllegalStateException("timeout")
        val after = cache.refresh("usage", "a@x", run = { calls.incrementAndGet(); throw timeout })
        assertEquals("the last good rows stay, the failure beside them", AgyReportCache.Answer.Rows(rows, timeout), after)
        assertEquals(AgyReportCache.Answer.Rows(rows, timeout), cache.shown("usage", "a@x"))
        assertEquals("their age is still the rows' own", old, cache.ageOf("usage", "a@x"))
        repeat(3) { cache.refresh("usage", "a@x", run = failingAgy) }
        assertEquals("the failure is still kept briefly: no agy again", 2, calls.get())
        now += AgyReportCache.FAILURE_TTL_MS
        assertEquals("an old failure is no longer shown; the rows are", AgyReportCache.Answer.Rows(rows), cache.shown("usage", "a@x"))
        assertEquals(old + AgyReportCache.FAILURE_TTL_MS, cache.ageOf("usage", "a@x"))
        assertEquals(AgyReportCache.Answer.Rows(rows), cache.refresh("usage", "a@x", run = agy))
        assertEquals(3, calls.get())
        assertEquals("a good answer replaces both", 0L, cache.ageOf("usage", "a@x"))
        assertEquals(AgyReportCache.Answer.Rows(rows), cache.shown("usage", "a@x"))
    }
}
