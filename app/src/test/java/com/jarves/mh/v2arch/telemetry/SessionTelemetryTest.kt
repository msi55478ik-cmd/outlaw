package com.jarves.mh.v2arch.telemetry

import com.jarves.mh.v2arch.coordinator.CoordinatorEvent
import com.jarves.mh.v2arch.coordinator.TelemetryHub
import com.jarves.mh.v2arch.coordinator.TurnUsage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.0 item 2: tokens in/out, tok/s, duration and context % per session. */
class SessionTelemetryTest {
    private var now = 1_000L
    private val clock = { now }

    @After fun tearDown() = TelemetryHub.clear()

    // Guest 2026-10-26: an estimate keeps counting for the review card's total, but never becomes a rate or a % (TelemetryHonestyTest).
    @Test fun estimatedTurnCountsTextButGivesNoRate() {
        val t = SessionTelemetry("s", clock)
        t.start("gemini-3-pro")
        now += 500; t.onText(40)       // first token at +500 ms
        now += 1_000; t.onText(360)    // 400 chars ≈ 100 tokens over 1 s
        val live = t.snapshot()
        assertTrue(live.running)
        assertEquals(100L, live.outputTokens)
        assertNull(live.tokensPerSecond)
        assertEquals(1_500L, live.durationMillis)
        assertEquals(1_048_576L, live.contextWindow)
        assertTrue(live.estimated)
        now += 200; t.end()
        val done = t.snapshot()
        assertFalse(done.running)
        assertEquals(1_700L, done.durationMillis)
        assertEquals(100L, done.outputTokens)
        assertNull(done.tokensPerSecond)
    }

    @Test fun reportedStepsReplaceTheEstimateAndAddOutputs() {
        val t = SessionTelemetry("s", clock)
        t.start("claude-sonnet-4-6")
        now += 100; t.onText(4)
        now += 1_000; t.onUsage(inputTokens = 50_000, outputTokens = 300)  // step 1: 300 tokens over 1 s of stream
        now += 2_000; t.onText(4)                                          // a tool ran in between: not timed
        now += 500; t.onUsage(inputTokens = 100_000, outputTokens = 200)   // step 2: 200 tokens over 0.5 s
        val s = t.snapshot()
        assertFalse(s.estimated)
        assertEquals(100_000L, s.inputTokens)
        assertEquals(500L, s.outputTokens)
        assertEquals(400.0, s.tokensPerSecond!!, 0.01)
        assertEquals(50, s.contextPercent) // (100 000 + 500) / 200 000
        t.end()
        assertEquals(500L, t.snapshot().outputTokens)
    }

    @Test fun aSingleBurstShowsNoRateAndAFullWindowReadsOneHundred() {
        val t = SessionTelemetry("s", clock)
        t.start("deepseek-v4-flash")
        t.onText(4_000)
        t.onUsage(inputTokens = 127_000, outputTokens = 1_000)
        assertNull(t.snapshot().tokensPerSecond)
        assertEquals(1f, t.snapshot().contextFraction)
        assertEquals(100, t.snapshot().contextPercent)
    }

    @Test fun contextWindowsByFamily() {
        assertEquals(200_000L, ContextWindows.forModel("~anthropic/claude-sonnet-latest"))
        assertEquals(128_000L, ContextWindows.forModel("deepseek-v4-flash"))
        assertEquals(262_144L, ContextWindows.forModel("kimi-k2.6"))
        assertNull(ContextWindows.forModel("mystery-model"))
    }

    @Test fun hubFollowsTheTypedStream() {
        TelemetryHub.clear()
        assertNull(TelemetryHub.current.value)
        TelemetryHub.turnStarting("run1", "gemini-3-flash")
        TelemetryHub.onEvent(CoordinatorEvent.Stream("run1", "x".repeat(400)))
        TelemetryHub.reportStepUsage("run1", 12_000, 90)
        assertEquals(TurnUsage(12_000, 90, estimated = false), TelemetryHub.reportedTurn("run1"))
        TelemetryHub.onEvent(CoordinatorEvent.Done("run1", TurnUsage(12_000, 90, estimated = false)))
        val snap = TelemetryHub.current.value!!
        assertEquals("run1", snap.sessionId)
        assertEquals(12_000L, snap.inputTokens)
        assertEquals(90L, snap.outputTokens)
        assertFalse(snap.running)
        assertEquals(setOf("run1"), TelemetryHub.bySession.value.keys)
    }
}
