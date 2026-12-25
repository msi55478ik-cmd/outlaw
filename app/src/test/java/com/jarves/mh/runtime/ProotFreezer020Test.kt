package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.0 CO « geler l'Ubuntu après 2 min en arrière-plan » : freezes at 120 s only when every condition holds;
 * any condition false → no freeze; the thaw always comes before a start; a turn, an approval or the app in front thaws.
 */
class ProotFreezer020Test {
    private var t = 0L
    private var c = FreezeConditions()
    private val log = mutableListOf<String>()
    private val sender = object : FreezeSender {
        override fun freeze(): Boolean { log += "STOP"; return true }
        override fun thaw() { log += "CONT" }
    }
    private val engine = ProotFreezeEngine({ t }, { c }, sender)

    @Test fun freezesAt120sInTheBackgroundOnly() {
        assertFalse("in front: never", engine.tick())
        engine.onVisible(false)
        t = 119_999; assertFalse(engine.tick())
        assertEquals(1L, engine.nextCheckInMs())
        t = 120_000; assertTrue(engine.tick())
        assertTrue(engine.frozen)
        assertFalse("once", engine.tick())
        assertEquals(listOf("STOP"), log)
    }

    @Test fun anyConditionFalseMeansNoFreeze() {
        engine.onVisible(false); t = 200_000
        for (bad in listOf(FreezeConditions(turnRunning = true), FreezeConditions(approvalPending = true), FreezeConditions(scheduleDueInMs = 4 * 60_000L), FreezeConditions(serving = true))) {
            c = bad
            assertFalse(bad.toString(), engine.tick())
        }
        c = FreezeConditions(scheduleDueInMs = 6 * 60_000L)
        assertTrue("a routine due later does not hold it", engine.tick())
    }

    @Test fun thawComesBeforeTheFirstStart() {
        engine.onVisible(false); t = 130_000; engine.tick()
        engine.beforeSpawn(); log += "SPAWN"
        assertEquals(listOf("STOP", "CONT", "SPAWN"), log)
        assertFalse(engine.frozen)
    }

    @Test fun frontTurnOrApprovalThaws() {
        engine.onVisible(false); t = 130_000; engine.tick()
        engine.onVisible(true)
        assertEquals(listOf("STOP", "CONT"), log)
        engine.onVisible(false); t = 300_000; engine.tick()
        engine.onTurnStarted()
        engine.onVisible(false); t = 500_000; engine.tick()
        engine.onApprovalIncoming()
        assertEquals(listOf("STOP", "CONT", "STOP", "CONT", "STOP", "CONT"), log)
    }

    @Test fun theBackgroundClockRestartsAfterComingBack() {
        engine.onVisible(false); t = 100_000
        engine.onVisible(true); engine.onVisible(false)
        t = 200_000; assertFalse("only 100 s since it left again", engine.tick())
        t = 220_000; assertTrue(engine.tick())
    }

    @Test fun nothingShownNoEconomyModeString() {
        val main = listOf(java.io.File("src/main"), java.io.File("app/src/main")).first { it.isDirectory }
        val src = java.io.File(main, "java/com/jarves/mh/runtime/ProotFreezer.kt").readText()
        assertFalse("no UI string", src.contains("R.string."))
        assertTrue("the freeze is a recorded GuestQuiet window (leftovers resumed at next start)", src.contains("GuestQuiet.hold"))
    }
}
