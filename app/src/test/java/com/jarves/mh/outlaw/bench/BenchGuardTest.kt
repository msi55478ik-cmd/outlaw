package com.jarves.mh.outlaw.bench

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real-key runs: phone only, opt-in, Wi-Fi + charger, data cap. Replays need none of it. */
class BenchGuardTest {
    private val kit = BenchTestKit()

    @After fun cleanUp() = kit.close()

    @Test fun guardWordsEachMissingCondition() {
        assertNull(BenchGuard.refusal(null, replay = true))
        assertTrue(BenchGuard.refusal(null, replay = false)!!.contains("Wi-Fi"))
        assertTrue(BenchGuard.refusal(BenchConditions(false, true, true), false)!!.contains("Labo"))
        assertTrue(BenchGuard.refusal(BenchConditions(true, false, true), false)!!.contains("Wi-Fi"))
        assertTrue(BenchGuard.refusal(BenchConditions(true, true, false), false)!!.contains("chargeur"))
        assertNull(BenchGuard.refusal(BenchConditions(true, true, true), false))
    }

    @Test fun aRealRunRefusedByTheGuardNeverStarts() = runBlocking {
        var started = false
        val agent = BenchAgent { _, _, _ -> started = true; error("must not run") }
        val r = runCatching { kit.runner().run(kit.generic, BenchSlice.ALL, agent, replay = false, conditions = BenchConditions(true, false, true)) }
        assertTrue(r.exceptionOrNull() is BenchRefused)
        assertFalse(started)
    }

    @Test fun theDataCapStopsTheRunAndMarksItIncomplete() = runBlocking {
        val ok = BenchConditions(optedIn = true, onWifi = true, charging = true)
        val report = kit.runner(capMb = 1e-9).run(kit.generic, BenchSlice.TRAIN, kit.agent(), replay = false, conditions = ok, save = false)
        assertFalse(report.complete)
        assertEquals("one task ran before the cap", 1, report.results.count { it.status != TaskStatus.SKIPPED })
        assertTrue(report.results.count { it.checkerOutput.contains("plafond") } >= 8)
    }
}
