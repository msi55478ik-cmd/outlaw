package com.jarves.mh.outlaw.run

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 J — perf audit P0-2: no wake lock while a task only waits (queued for the charger or the Wi-Fi, parked on
 * the person's answer); the notification is redrawn only when its words change; the 90 min cap is not undone every second.
 * RED on fee097c7 (the tick took the lock and notified every second, whatever ran).
 */
class Outlaw011KeepAwakeTest {
    @Test fun onlyARunningTaskKeepsThePhoneAwake() {
        assertFalse(HostKeepAwake.needsWakeLock(listOf(RunState.QUEUED, RunState.PARKED, RunState.WAITING_NETWORK)))
        assertTrue(HostKeepAwake.needsWakeLock(listOf(RunState.QUEUED, RunState.RUNNING)))
        assertTrue(HostKeepAwake.needsWakeLock(listOf(RunState.STARTING)))
        assertFalse(HostKeepAwake.needsWakeLock(emptyList()))
    }

    @Test fun sameWords_noRedraw_andTheCapHolds() {
        assertFalse(HostKeepAwake.shouldRenotify("Travaille dans boutique", "Travaille dans boutique"))
        assertTrue(HostKeepAwake.shouldRenotify(null, "Travaille dans boutique"))
        assertTrue(HostKeepAwake.mayReacquire(null, 10_000, 5_400_000))
        assertFalse(HostKeepAwake.mayReacquire(0, 5_400_001, 5_400_000))
    }

    @Test fun theServiceTickFollowsTheRules() {
        val src = listOf(File("src/main/java/com/jarves/mh/runtime/RuntimeExecutionService.kt"), File("app/src/main/java/com/jarves/mh/runtime/RuntimeExecutionService.kt")).first { it.exists() }.readText()
        val tick = src.substring(src.indexOf("private val hostTick"), src.indexOf("mainHandler.postDelayed(this, HOST_TICK_MS)"))
        assertTrue(tick.contains("HostKeepAwake.needsWakeLock(states)"))
        assertTrue(tick.contains("HostKeepAwake.shouldRenotify(lastHostText, text)"))
        assertTrue(tick.contains("releaseWakeLock()"))
    }
}
