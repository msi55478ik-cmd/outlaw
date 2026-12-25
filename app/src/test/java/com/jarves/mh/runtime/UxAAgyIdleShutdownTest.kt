package com.jarves.mh.runtime

import com.jarves.mh.ui.TrimLevels
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UXA S1 (RV-FIX128 SHOULD-1): the real [AgyWarmPool] with a fake clock. [AgyWarmPool.shutdownIfIdleFor] shuts the
 * parked agy only once it has been idle for at least the given time, and [TrimLevels] routes Android 14+ BACKGROUND
 * to it (not to the unconditional shutdown). A parked process is a real sh process.
 */
class UxAAgyIdleShutdownTest {
    private val started = mutableListOf<Process>()
    private var now = 1_000_000L

    @After
    fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
    }

    private fun session(): AgyWarmSession {
        val p = ProcessBuilder("sh", "-c", "while IFS= read -r l; do :; done").start().also { started += it }
        val out = File.createTempFile("agy-warm", ".jsonl").apply { deleteOnExit() }
        return AgyWarmSession("k".repeat(64), p, out, 0L, "conv-1")
    }

    private fun dead(p: Process): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return !p.isAlive
    }

    @Test
    fun keepsAJustUsedAgyAndShutsItOnceIdleLongEnough() {
        val pool = AgyWarmPool(idleTimeoutMillis = 300_000L, clock = { now })
        val s = session()
        pool.park(s)
        now += TrimLevels.BACKGROUND_IDLE_MILLIS - 1
        assertFalse("idle 59.999 s: kept", pool.shutdownIfIdleFor(TrimLevels.BACKGROUND_IDLE_MILLIS))
        assertSame(s, pool.parkedSession())
        assertTrue(s.process.isAlive)
        now += 1
        assertTrue("idle 60 s: shut", pool.shutdownIfIdleFor(TrimLevels.BACKGROUND_IDLE_MILLIS))
        assertNull(pool.parkedSession())
        assertTrue(dead(s.process))
        assertFalse("nothing parked: nothing to shut", pool.shutdownIfIdleFor(0L))
    }

    @Test
    fun android14BackgroundGoesToTheIdleRuleOnlyFromApi34() {
        assertTrue(TrimLevels.shutsIdleWarmAgy(TrimLevels.BACKGROUND, sdk = 34))
        assertTrue(TrimLevels.shutsIdleWarmAgy(80, sdk = 35))
        assertFalse(TrimLevels.shutsIdleWarmAgy(TrimLevels.UI_HIDDEN, sdk = 35))
        assertFalse("up to API 33 BACKGROUND shuts it outright", TrimLevels.shutsIdleWarmAgy(TrimLevels.BACKGROUND, sdk = 33))
        assertTrue(TrimLevels.shutsWarmAgy(TrimLevels.BACKGROUND, sdk = 33))
        assertFalse(TrimLevels.shutsWarmAgy(TrimLevels.BACKGROUND, sdk = 34))
        assertEquals(60_000L, TrimLevels.BACKGROUND_IDLE_MILLIS)
    }
}
