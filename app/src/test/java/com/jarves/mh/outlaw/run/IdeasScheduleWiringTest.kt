package com.jarves.mh.outlaw.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** IDEAS-1b (4) wiring: project-existence evidence and the run-status follower (only « sched-* » runs, once per state). */
class IdeasScheduleWiringTest {
    @Test fun aScheduleIsTurnedOffOnlyOnPositiveEvidence() {
        assertTrue(ScheduleWiring.projectExists("p1") { listOf("p1", "p2") })
        assertFalse(ScheduleWiring.projectExists("gone") { listOf("p1") })
        assertTrue("an empty list proves nothing", ScheduleWiring.projectExists("p1") { emptyList() })
        assertTrue("unreadable storage proves nothing", ScheduleWiring.projectExists("p1") { error("io") })
    }

    @Test fun onlyScheduledRunsMoveAndEachStateOnce() {
        val running = RunState.values().first { it != RunState.DONE && it != RunState.FAILED && it != RunState.CANCELLED }
        val seen = HashMap<String, RunState>()
        val first = ScheduleWiring.changes(seen, listOf(Triple("sched-1", running, ""), Triple("chat-9", RunState.DONE, "")))
        assertEquals(listOf("sched-1"), first.map { it.first })
        assertTrue(ScheduleWiring.changes(seen, listOf(Triple("sched-1", running, ""))).isEmpty())
        val done = ScheduleWiring.changes(seen, listOf(Triple("sched-1", RunState.DONE, "ok")))
        assertEquals(listOf(Triple("sched-1", RunState.DONE, "ok")), done)
    }
}
