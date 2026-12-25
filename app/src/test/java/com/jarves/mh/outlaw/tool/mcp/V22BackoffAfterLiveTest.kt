package com.jarves.mh.outlaw.tool.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v22-mcp R3 (critic R2 S-4): a server that started and then died goes through the same capped backoff. A server that
 * keeps dying soon after each start keeps doubling its wait; one that stayed up for [ReconnectBackoff.stableMs] starts fresh.
 */
class V22BackoffAfterLiveTest {
    private var now = 0L
    private val b = ReconnectBackoff({ now }, baseMs = 5_000, capMs = 300_000, stableMs = 60_000)

    @Test fun aServerThatDiesSoonAfterEachStartKeepsDoubling() {
        assertEquals(5_000L, b.failed("x", "stopped"))
        now += 5_000; assertTrue(b.due("x"))
        b.connected("x")           // relaunched, up again
        now += 2_000; b.connected("x")
        assertEquals("died 2 s after its start: the wait doubles", 10_000L, b.failed("x", "stopped"))
        now += 10_000; b.connected("x"); now += 1_000
        assertEquals(20_000L, b.failed("x", "stopped"))
        assertEquals(mapOf("x" to "stopped"), b.waiting())
    }

    @Test fun aServerThatStayedUpLongEnoughStartsFresh() {
        b.failed("x", "stopped"); b.failed("x", "stopped")
        now += 10_000; b.connected("x")
        now += 60_000; b.connected("x")
        assertTrue(b.waiting().isEmpty())
        assertEquals("up for a minute: a new death waits the base again", 5_000L, b.failed("x", "stopped"))
    }

    @Test fun aServerThatNeverFailedLeavesNothingBehind() {
        repeat(3) { b.connected("ok"); now += 1_000 }
        assertEquals(5_000L, b.failed("ok", "stopped"))
    }
}
