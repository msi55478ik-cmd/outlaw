package com.jarves.mh.outlaw.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Outlaw 0.1.1 final, item 19 (Guest 4:52 / 4:53 PM: « optimiser pour que ça décharge moins et chauffe moins » — invisible
 * efficiency only). AUDIT_PERF P0-2 (rest): a QUEUED run kept the foreground service and the 1 Hz tick up while it waited for the charger / Wi-Fi. RED on 8d521352.
 */
class Outlaw011QueuedSleepsTest {
    @Test fun aQueuedRunKeepsNeitherTheServiceNorTheTick() {
        val src = java.io.File(listOf(java.io.File("src/main"), java.io.File("app/src/main")).first { it.isDirectory }, "java/com/jarves/mh/outlaw/run/RunHostImpl.kt").readText()
        val live = src.lines().single { it.trim().startsWith("val live = list.any") }
        org.junit.Assert.assertFalse("QUEUED is not live: $live", live.contains("QUEUED"))
        val tick = src.substringAfter("private fun ensureTicker()").substringBefore("\n    }\n")
        org.junit.Assert.assertTrue("the tick stops when nothing executes", tick.contains("hasRunningWork"))
        org.junit.Assert.assertFalse(HostKeepAwake.needsWakeLock(listOf(RunState.QUEUED, RunState.PARKED)))
    }

}
