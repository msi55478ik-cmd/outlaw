package com.jarves.mh.outlaw.run

/**
 * Outlaw 0.1.1 J — perf audit P0-2: the run service's 1 s tick re-took the CPU wake lock and redrew its notification every
 * second while nothing ran (a task queued for the charger or the Wi-Fi, a task waiting for the person's answer), so the
 * battery drained exactly while « j'attends la charge ». The rules the tick now follows.
 */
object HostKeepAwake {
    /** The CPU stays awake only while a run really executes; queued, parked or waiting runs let the phone sleep. */
    fun needsWakeLock(states: Collection<RunState>): Boolean = states.any { it == RunState.STARTING || it == RunState.RUNNING }

    /** The ongoing notification is redrawn only when its words changed (its chronometer counts by itself). */
    fun shouldRenotify(last: String?, next: String): Boolean = last != next

    /** Past [capMs] of one continuous hold the lock is not taken again (the cap means something). */
    fun mayReacquire(heldSinceMs: Long?, nowMs: Long, capMs: Long): Boolean = heldSinceMs == null || nowMs - heldSinceMs < capMs
}
