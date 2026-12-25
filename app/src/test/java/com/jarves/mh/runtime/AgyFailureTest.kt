package com.jarves.mh.runtime

import com.jarves.mh.session.ChatSessionState

import com.jarves.mh.R
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.ui.AgentTurnReducer
import com.jarves.mh.ui.TurnStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** R2-M2: every agy failure is typed once in the bridge and never reaches the card in English. */
class AgyFailureTest {
    private val reducer = AgentTurnReducer(object : TurnStrings {
        override fun str(id: Int, vararg args: Any) = "res:$id" + args.joinToString("") { ":$it" }
        override fun agentTitle(kind: AgentKind) = kind.name
        override fun providerTitle(kind: ProviderKind) = kind.name
    }) { 5_000L }
    private val running = ChatSessionState(isRunning = true, activeSessionId = "s1", taskStartedAtMillis = 1_000L,
        agentKind = AgentKind.ANTIGRAVITY, messages = listOf(ChatMessage(fromUser = true, text = "Lance les tests")))

    private val cases = listOf(
        Triple("dial tcp: lookup generativelanguage.googleapis.com: no such host", "", StopReason.UNREACHABLE),
        Triple("You are not logged into Antigravity", "E1014 userinfo request failed: dial tcp: i/o timeout", StopReason.UNREACHABLE),
        Triple("Error: Please sign in to view available models.", "", StopReason.AUTH),
        Triple("rpc error: RESOURCE_EXHAUSTED: quota exceeded", "", StopReason.QUOTA),
        Triple("[agy] print timeout after 1h0m0s with turn in progress; returning partial output", "", StopReason.TIME_LIMIT),
        Triple("request timed out", "", StopReason.TIMEOUT),
        Triple("invalid model: gemini-9", "", StopReason.MODEL_UNAVAILABLE),
        Triple("Antigravity exited without answering", "", StopReason.TIMEOUT),
        Triple("Antigravity exited with code 2", "", StopReason.CRASH),
        Triple("", "E1014 12:00:00 x.go:1] tool registry corrupted", StopReason.UNKNOWN),
        Triple("", "", StopReason.UNKNOWN),
        Triple("panic: something odd", "", StopReason.UNKNOWN),
    )

    @Test fun eachClass_isTyped_andKeepsAgysWords() {
        for ((raw, diag, expected) in cases) {
            val f = antigravityFailure(raw, diag)
            assertEquals("$raw / $diag", expected, f.reason)
            if (raw.isNotBlank()) assertTrue("raw kept for $raw", f.raw.contains(raw.trim()))
        }
        assertTrue(antigravityFailure("You are not logged into Antigravity", "E1 userinfo request failed: i/o timeout").raw.contains("i/o timeout"))
        assertEquals("tool registry corrupted", antigravityFailure("", "E1014 12:00:00 x.go:1] tool registry corrupted").raw)
    }

    @Test fun reclassifyingAnOwnMessage_keepsItsClass() {
        for ((raw, diag, _) in cases) {
            val first = antigravityFailure(raw, diag)
            if (first.reason == StopReason.UNKNOWN && first.message != ANTIGRAVITY_FAILED_ERROR) continue
            assertEquals(first.message, first.reason, antigravityFailure(first.message).reason)
        }
        // The sign-in check in the view model keys on this exact sentence: it must not move.
        assertEquals(ANTIGRAVITY_SIGN_IN_ERROR, antigravityFailure("not signed in").message)
    }

    @Test fun reducer_showsLocalizedTextPerClass_withRawBehindDetails() {
        for ((raw, diag, expected) in cases) {
            val f = antigravityFailure(raw, diag)
            val s = reducer.reduce(running, RuntimeEvent.SessionFailed("s1", f.message, f.reason, f.raw.ifBlank { null }), false)
            val stop = s.activity.first { it.kind == ActivityKind.STOPPED }
            assertEquals(expected, stop.stopReason)
            assertTrue("localized for $raw: ${stop.detail}", stop.detail.startsWith("res:"))
            assertNotEquals(f.message, stop.detail)
            if (f.raw.isNotBlank()) assertEquals(f.raw, stop.raw)
        }
        val unreachable = antigravityFailure("dial tcp: no such host")
        val s = reducer.reduce(running, RuntimeEvent.SessionFailed("s1", unreachable.message, unreachable.reason, unreachable.raw), false)
        assertEquals("res:${R.string.fl2_stop_unreachable}", s.activity.first().detail)
        val crash = antigravityFailure("Antigravity exited with code 3")
        val c = reducer.reduce(running, RuntimeEvent.SessionFailed("s1", crash.message, crash.reason, crash.raw), false)
        assertEquals("res:${R.string.md_reason_antigravity_exit_code}:3", c.activity.first().detail)
    }

    /** R3-M3: Go's and agy's slow-tower errors are the network, never "the 60-minute task limit". */
    @Test fun goNetworkTimeouts_areUnreachable_neverTheTaskLimit() {
        listOf(
            "Post \"https://cloudcode-pa.googleapis.com/v1internal:streamGenerateContent\": net/http: request canceled (Client.Timeout exceeded while awaiting headers)",
            "net/http: timeout awaiting response headers",
            "Get \"https://oauth2.googleapis.com/token\": context deadline exceeded (Client.Timeout exceeded while awaiting headers)",
            "rpc error: code = Unavailable desc = context deadline exceeded",
            "read tcp 10.0.2.15:43120->142.250.184.170:443: i/o timeout",
            "Post \"https://cloudcode-pa.googleapis.com\": net/http: TLS handshake timeout",
            "dial tcp: lookup cloudcode-pa.googleapis.com on [::1]:53: no such host",
            "dial tcp 142.250.184.170:443: connect: connection timed out",
            "stream timed out after 60s",
            "http2: client connection lost",
        ).forEach { raw ->
            val f = antigravityFailure(raw)
            assertEquals(raw, StopReason.UNREACHABLE, f.reason)
            assertEquals(ANTIGRAVITY_UNREACHABLE_ERROR, f.message)
            assertTrue(f.raw.contains(raw.replace(Regex("\\s+"), " ").trim()))
        }
        // Only agy's own --print-timeout wording is the task limit; another timeout is "did not answer".
        assertEquals(StopReason.TIME_LIMIT, antigravityFailure("[agy] print timeout after 1h0m0s with turn in progress; returning partial output").reason)
        assertEquals(StopReason.TIMEOUT, antigravityFailure("prompt hook timed out after 30s").reason)
        assertEquals(StopReason.TIMEOUT, antigravityFailure("timeout").reason)
    }

    /** v2j: ECONNRESET / EPIPE / ECONNABORTED (moved out of the list above) are the phone cutting the line, typed so. */
    @Test fun goSocketCuts_areThePhonesNetwork_neverTheTaskLimit() {
        listOf(
            "read tcp 10.0.2.15:43120->142.250.184.170:443: read: connection reset by peer",
            "write tcp 10.0.2.15:43120->142.250.184.170:443: write: broken pipe",
            "write tcp 10.137.241.64:60060->172.217.115.4:443: write: software caused connection abort",
        ).forEach { raw ->
            val f = antigravityFailure(raw)
            assertEquals(raw, StopReason.PHONE_NETWORK, f.reason)
            assertEquals(ANTIGRAVITY_PHONE_NETWORK_ERROR, f.message)
            assertTrue(f.raw.contains(raw))
        }
    }

    @Test fun untypedBridges_stillUseTheirTable() {
        val s = reducer.reduce(running, RuntimeEvent.SessionFailed("s1", "Could not reach Google today"), false)
        assertEquals(StopReason.UNREACHABLE, s.activity.first().stopReason)
    }
}
