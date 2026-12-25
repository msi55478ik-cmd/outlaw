package com.jarves.mh.session

import com.jarves.mh.harness.StopReasons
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

/** beta2 (Guest's phone, 2026-10-24 19:05Z): a 4G/IPv6 connection abort is the network, retried (v2j: 2 s / 5 s / 10 s). */
class NetworkDropRetryTest {
    private val guest = "request failed: Post \"https://daily-cloudcode-pa.googleapis.com/v1internal:streamGenerateContent…\": " +
        "read tcp [2c0f:…]:56710->[2001:4860:…]:443: read: software caused connection abort"

    @Test fun guestsExactStringIsTheNetworkNeverUnknown() {
        // v2j: ECONNABORTED is the phone's network cutting the line (its own reason, still retried as a network drop).
        assertEquals(StopReason.PHONE_NETWORK, StopReasons.classify(guest))
        assertEquals(StopReason.PHONE_NETWORK, antigravityFailure(guest).reason)
        val f = antigravityFailure(guest)
        assertTrue(f.reason in AgyDropRecovery.NETWORK_STOPS)
        assertFalse(f.reason == StopReason.UNKNOWN)
    }

    @Test fun otherMobileDropsAreTheNetworkToo() {
        val reset = "read tcp 10.0.2.15:43120->142.250.184.170:443: read: connection reset by peer"
        assertEquals("v2j: ECONNRESET is the phone's network", StopReason.PHONE_NETWORK, StopReasons.classify(reset))
        assertTrue(antigravityFailure(reset).reason in AgyDropRecovery.NETWORK_STOPS)
        listOf(
            "Post \"https://cloudcode-pa.googleapis.com\": unexpected EOF",
            "read tcp 10.0.2.15:1->1.1.1.1:443: i/o timeout",
            "dial tcp 142.250.184.170:443: connect: no route to host",
            "dial tcp: lookup cloudcode-pa.googleapis.com: no such host",
            "dial tcp: lookup cloudcode-pa.googleapis.com on [::1]:53: server misbehaving",
            "Post \"https://cloudcode-pa.googleapis.com/v1internal\": EOF",
        ).forEach { raw ->
            assertEquals(raw, StopReason.NETWORK, StopReasons.classify(raw))
            assertTrue(raw, antigravityFailure(raw).reason in AgyDropRecovery.NETWORK_STOPS)
        }
        // Not the network: unchanged.
        assertEquals(StopReason.TIMEOUT, StopReasons.classify("context deadline exceeded"))
        assertEquals(StopReason.UNKNOWN, StopReasons.classify("something odd"))
    }

    private fun stopped(reason: StopReason) = ChatMessage(
        fromUser = false, text = "",
        workItems = listOf(ActivityItem(kind = ActivityKind.STOPPED, title = "stop", detail = "x", stopReason = reason)),
    )
    private val me = ChatMessage(fromUser = true, text = "fais le panier")
    private val autoResume = ChatMessage(fromUser = true, text = "continue", auto = true, autoKind = AutoKind.RESUME)

    @Test fun networkDropsRetryThreeTimesWithBackoff() {
        val agy = AgentKind.ANTIGRAVITY
        var msgs = listOf(me, stopped(StopReason.NETWORK))
        assertTrue(AgyDropRecovery.isNetworkDrop(msgs))
        for (attempt in 0 until 3) {
            assertEquals(attempt, AgyDropRecovery.autoResumesInARow(msgs))
            assertTrue("attempt $attempt", AgyDropRecovery.shouldAutoResume(agy, msgs))
            msgs = msgs + autoResume + stopped(StopReason.UNREACHABLE)
        }
        assertFalse("max 3", AgyDropRecovery.shouldAutoResume(agy, msgs))
        assertEquals("v2j: 2 s, 5 s, 10 s", listOf(2_000L, 5_000L, 10_000L), (0 until 3).map(AgyDropRecovery::networkRetryDelayMs))
        assertEquals(AgyDropRecovery.RecoveryTitle.CONNECTION_LOST, AgyDropRecovery.recoveryTitle(msgs, agy))
        // The person writes again: a fresh budget.
        assertTrue(AgyDropRecovery.shouldAutoResume(agy, msgs + me + stopped(StopReason.NETWORK)))
    }

    @Test fun otherDropsKeepTheirSingleResume() {
        val agy = AgentKind.ANTIGRAVITY
        val crash = listOf(me, stopped(StopReason.CRASH))
        assertFalse(AgyDropRecovery.isNetworkDrop(crash))
        assertTrue(AgyDropRecovery.shouldAutoResume(agy, crash))
        assertFalse(AgyDropRecovery.shouldAutoResume(agy, crash + autoResume + stopped(StopReason.CRASH)))
        assertEquals(AgyDropRecovery.RecoveryTitle.REPLY_CUT, AgyDropRecovery.recoveryTitle(crash, agy))
        assertFalse("other engines: no auto resume", AgyDropRecovery.shouldAutoResume(AgentKind.CLAUDE_CODE, listOf(me, stopped(StopReason.NETWORK))))
        assertFalse("quota is not a drop", AgyDropRecovery.shouldAutoResume(agy, listOf(me, stopped(StopReason.QUOTA))))
    }
}
