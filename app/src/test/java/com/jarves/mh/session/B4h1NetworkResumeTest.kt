package com.jarves.mh.session

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import com.jarves.mh.runtime.antigravityFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** b4h1: Guest's log of 2026-10-28 20:19–21:07Z, read as the network it was, and offline drops that cost no attempt. */
class B4h1NetworkResumeTest {
    private val agyNetworkIssue = "There was a network issue connecting to the server, please try again."
    private val guestUnreachable = "Eligibility check failed: Post \"https://daily-cloudcode-pa.googleapis.com/v1internal:loadCodeAssist\": " +
        "dial tcp: lookup daily-cloudcode-pa.googleapis.com on 1.1.1.1:53: dial udp 1.1.1.1:53: connect: network is unreachable"

    @Test fun agysNetworkIssueIsTheNetwork_inItsOwnWords() {
        val f = antigravityFailure(agyNetworkIssue)
        assertEquals(StopReason.NETWORK, f.reason)
        assertEquals(agyNetworkIssue, f.message)
        assertTrue(f.reason in AgyDropRecovery.NETWORK_STOPS)
    }

    @Test fun enetunreachIsNoNetworkOnThePhone_neverADnsAdvice() {
        val f = antigravityFailure(guestUnreachable)
        assertEquals(StopReason.NETWORK, f.reason)
        assertFalse(f.message, f.message.contains("DNS"))
        assertEquals(guestUnreachable, f.raw)
        assertTrue(AgyDropRecovery.droppedOffline(f.raw))
        assertFalse(AgyDropRecovery.droppedOffline(agyNetworkIssue))
        // Re-read (the message re-thrown through a catch) keeps its class.
        assertEquals(StopReason.NETWORK, antigravityFailure(f.message).reason)
    }

    private fun stopped(reason: StopReason, raw: String) = ChatMessage(
        fromUser = false, text = "",
        workItems = listOf(ActivityItem(kind = ActivityKind.STOPPED, title = "stop", detail = "x", stopReason = reason, raw = raw)),
    )
    private val me = ChatMessage(fromUser = true, text = "fais le panier")
    private val autoResume = ChatMessage(fromUser = true, text = "continue", auto = true, autoKind = AutoKind.RESUME)

    @Test fun guestsSequenceGetsItsNetworkResumes() {
        // 20:29:57 agy's « network issue » after 10 min: a network drop, so it waits for the network (no blind 1.5 s).
        var msgs = listOf(me, stopped(antigravityFailure(agyNetworkIssue).reason, agyNetworkIssue))
        assertTrue(AgyDropRecovery.isNetworkDrop(msgs))
        assertTrue(AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, msgs))
        // 20:30:00 the resume died at once, offline: it costs nothing.
        msgs = msgs + autoResume + stopped(StopReason.NETWORK, guestUnreachable)
        assertEquals(0, AgyDropRecovery.countedResumesInARow(msgs))
        // 20:50:59 the next one died on the network after 20 min: counted, and still resumed by itself.
        msgs = msgs + autoResume + stopped(StopReason.NETWORK, agyNetworkIssue)
        assertEquals(1, AgyDropRecovery.countedResumesInARow(msgs))
        assertTrue("no « Reprendre » by hand at 20:51", AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, msgs))
    }

    @Test fun offlineDropsDoNotSpendTheThreeAttempts_butAHardCapStopsALoop() {
        val agy = AgentKind.ANTIGRAVITY
        var msgs = listOf(me, stopped(StopReason.NETWORK, guestUnreachable))
        repeat(5) {
            assertTrue("offline drop $it", AgyDropRecovery.shouldAutoResume(agy, msgs))
            msgs = msgs + autoResume + stopped(StopReason.NETWORK, guestUnreachable)
        }
        assertEquals(0, AgyDropRecovery.countedResumesInARow(msgs))
        repeat(3) {
            assertTrue("online drop $it", AgyDropRecovery.shouldAutoResume(agy, msgs))
            msgs = msgs + autoResume + stopped(StopReason.NETWORK, agyNetworkIssue)
        }
        assertFalse("3 counted attempts", AgyDropRecovery.shouldAutoResume(agy, msgs))
        var loop = listOf(me, stopped(StopReason.NETWORK, guestUnreachable))
        repeat(AgyDropRecovery.NETWORK_RESUME_HARD_MAX) { loop = loop + autoResume + stopped(StopReason.NETWORK, guestUnreachable) }
        assertFalse("never an endless loop", AgyDropRecovery.shouldAutoResume(agy, loop))
    }

    @Test fun theNetworkWaitIsBoundedButOutlastsATunnel() {
        assertEquals(10 * 60_000L, AgyDropRecovery.NETWORK_WAIT_MAX_MS)
    }
}
