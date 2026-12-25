package com.jarves.mh.v2arch.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Guest 2026-10-26 10:32 (« le compteur … ne compte pas vraiment »): the chat pill showed « 0 % · 78 tok/s » on an
 * Antigravity turn. Both numbers were made up: the % divided an estimate of the streamed text (chars ÷ 4) by a guessed
 * window, and the rate divided that estimate by the time between the first and last streamed words (tools included).
 * The pill now shows only what an engine reported.
 */
class TelemetryHonestyTest {
    private var now = 1_000L
    private val clock = { now }

    @Test fun streamedTextAloneGivesNoPercentAndNoRate() {
        val t = SessionTelemetry("s", clock)
        t.start("gemini-3-pro")
        now += 500; t.onText(40)
        now += 1_000; t.onText(360)
        val live = t.snapshot()
        assertNull("no report yet: no %", live.contextPercent)
        assertNull("an estimate is not a rate", live.tokensPerSecond)
        now += 200; t.end()
        assertNull(t.snapshot().contextPercent)
        assertNull(t.snapshot().tokensPerSecond)
    }

    @Test fun aReportOnAKnownWindowGivesTheRealPercent() {
        val t = SessionTelemetry("s", clock)
        t.start("claude-sonnet-4-6")
        t.onUsage(inputTokens = 100_000, outputTokens = 500)
        assertEquals(50, t.snapshot().contextPercent) // (100 000 + 500) / 200 000
    }

    @Test fun anUnknownWindowGivesNoPercent() {
        val t = SessionTelemetry("s", clock)
        t.start("mystery-model")
        t.onUsage(inputTokens = 10_000, outputTokens = 100)
        assertNull(t.snapshot().contextPercent)
        val blank = SessionTelemetry("b", clock)
        blank.start("")
        blank.onUsage(inputTokens = 10_000, outputTokens = 100)
        assertNull(blank.snapshot().contextPercent)
    }

    @Test fun aReportLargerThanTheWindowIsNotAContextSizeSoNoPercent() {
        val t = SessionTelemetry("s", clock)
        t.start("claude-sonnet-4-6")
        t.onUsage(inputTokens = 450_000, outputTokens = 10)
        assertNull("never a clamped 100 %", t.snapshot().contextPercent)
    }

    @Test fun theRateIsReportedTokensOverTheFinishedStream() {
        val t = SessionTelemetry("s", clock)
        t.start("claude-sonnet-4-6")
        now += 300; t.onText(8)                 // the step's first streamed word
        now += 1_000; t.onText(8)
        assertNull("stream not finished", t.snapshot().tokensPerSecond)
        now += 1_000; t.onUsage(inputTokens = 20_000, outputTokens = 200) // step ends 2 s after its first word
        assertEquals(100.0, t.snapshot().tokensPerSecond!!, 0.01)
    }

    @Test fun aStepWithNoStreamedWordGivesNoRate() {
        val t = SessionTelemetry("s", clock)
        t.start("claude-sonnet-4-6")
        now += 2_000; t.onUsage(inputTokens = 20_000, outputTokens = 200)
        assertNull(t.snapshot().tokensPerSecond)
    }
}
