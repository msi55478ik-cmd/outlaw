package com.jarves.mh.runtime

import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F2 (critic S8): the pool says when a parked agy has ended idle, and only then: a turn taking it, « Arrêter », an
 * engine switch or sign-out ([AgyWarmPool.shutdown]) and a memory trim ([AgyWarmPool.shutdownIfIdleFor]) say nothing.
 * Real child processes stand in for agy.
 */
class F2WarmIdleExpiredTest {
    private fun session(): AgyWarmSession {
        val p = ProcessBuilder("sh", "-c", "sleep 30").start()
        val out = File.createTempFile("agy-warm", ".out").apply { deleteOnExit() }
        return AgyWarmSession("k".repeat(64), p, out, 0L, "conv-1")
    }

    private fun dead(p: Process): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return !p.isAlive
    }

    @Test fun theIdleTimerEndsTheParkedAgyAndSaysSoOnce() {
        val pool = AgyWarmPool(idleTimeoutMillis = 150)
        val calls = AtomicInteger()
        pool.onIdleExpired = { calls.incrementAndGet() }
        val s = session()
        pool.park(s)
        assertTrue("the idle agy is ended", dead(s.process))
        val deadline = System.currentTimeMillis() + 5_000
        while (calls.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(1, calls.get())
        assertEquals(null, pool.parkedSession())
        pool.expireIfIdle(s) // a late timer for a session already gone
        assertEquals("said once", 1, calls.get())
    }

    @Test fun aTurnTakingItOrAnExplicitEndSaysNothing() {
        val pool = AgyWarmPool(idleTimeoutMillis = 60_000)
        val calls = AtomicInteger()
        pool.onIdleExpired = { calls.incrementAndGet() }

        val taken = session()
        pool.park(taken)
        assertTrue(pool.take(taken.key, "conv-1") === taken)
        taken.lastUsedAtMillis = 0
        pool.expireIfIdle(taken) // its timer fires while a turn uses it
        assertTrue("a turn's agy is not ended by the idle timer", taken.process.isAlive)
        AgyWarmPool.shutdownProcess(taken.process)

        val stopped = session()
        pool.park(stopped)
        pool.shutdown()
        assertTrue(dead(stopped.process))

        val trimmed = session()
        pool.park(trimmed)
        trimmed.lastUsedAtMillis = 0
        assertTrue(pool.shutdownIfIdleFor(1))
        assertTrue(dead(trimmed.process))

        val young = session()
        pool.park(young)
        pool.expireIfIdle(young) // used just now: not idle yet
        assertTrue(young.process.isAlive)
        pool.shutdown()

        assertEquals("only the idle timer's own end is announced", 0, calls.get())
        assertTrue(dead(young.process))
    }
}
