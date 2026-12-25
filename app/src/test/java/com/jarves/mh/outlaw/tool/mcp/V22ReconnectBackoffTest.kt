package com.jarves.mh.outlaw.tool.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v22-mcp R2 (critic 1-S2): capped exponential backoff for a dead MCP server, on a fake clock. */
class V22ReconnectBackoffTest {
    private var now = 1_000L
    private val b = ReconnectBackoff({ now }, baseMs = 5_000, capMs = 60_000)

    @Test fun aDeadServerWaitsLongerEachTime_neverMoreThanTheCap_andASuccessStartsFresh() {
        assertTrue(b.due("x"))
        val waits = (1..8).map { val w = b.failed("x", "boom $it"); assertFalse(b.due("x")); now += w - 1; assertFalse(b.due("x")); now += 1; assertTrue(b.due("x")); w }
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L, 60_000L, 60_000L), waits)
        b.failed("x", "again")
        assertEquals(mapOf("x" to "again"), b.waiting())
        b.succeeded("x")
        assertTrue(b.due("x"))
        assertEquals(5_000L, b.failed("x", "after a success"))
    }

    @Test fun serversAreIndependent_andAnEditedOrRemovedServerIsForgotten() {
        b.failed("a", "down"); b.failed("a", "down")
        assertTrue(b.due("b"))
        b.retain(setOf("b"))
        assertTrue(b.due("a"))
        assertEquals(5_000L, b.failed("a", "down"))
        assertTrue(b.waiting().keys == setOf("a"))
    }

    @Test fun noOverflowForAServerDeadForever() {
        val big = ReconnectBackoff({ 0L }, baseMs = 5_000, capMs = 300_000)
        assertEquals(300_000L, big.delayFor(64))
        assertEquals(300_000L, big.delayFor(Int.MAX_VALUE))
        assertEquals(0L, big.delayFor(0))
    }
}
