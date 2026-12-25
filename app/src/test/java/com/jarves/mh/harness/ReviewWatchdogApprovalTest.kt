package com.jarves.mh.harness

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.4 L7: a tool call held by the approval hook is the person's turn, not a stall. */
class ReviewWatchdogApprovalTest {
    @Test fun pendingApprovalNeverFlagsAndPausesTheCap() {
        val step = ReviewWatchdog.CHECK_EVERY_MS
        val t = ReviewWatchdog.Tracker(45_000L, startMs = 0)
        var now = 0L
        // 20 minutes waiting on the approval card, idle CPU: never a stall, and the 15-min cap pauses.
        repeat((20 * 60_000L / step).toInt()) {
            now += step
            assertFalse(t.observe(now, 100L, longProcessAlive = false, awaitingApproval = true))
        }
        // Answered, then silence again: flags after the normal threshold, not at once from the cap.
        now += step
        assertFalse(t.observe(now, 100L, false))
        now += step
        assertFalse(t.observe(now, 100L, false))
        now += step
        assertTrue(t.observe(now, 100L, false))
    }
}
