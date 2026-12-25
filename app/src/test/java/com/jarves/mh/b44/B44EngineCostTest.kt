package com.jarves.mh.b44

import com.jarves.mh.outlaw.provider.CostTable
import com.jarves.mh.v2arch.telemetry.EngineUsage
import com.jarves.mh.v2arch.telemetry.SessionTelemetry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B4.4 gap #5 (GAPS.md: « no usage/cost parse in ClaudeRuntimeBridge or AcpRuntimeBridge »): Claude Code and Gemini CLI
 * report their tokens, and the cost when the engine or the price table knows it, in the same gauge as the other
 * engines. Claude Code: each model step's `message_start` / `message_delta` usage (live), then the `result` line's usage
 * and `total_cost_usd`. Gemini CLI 0.65.0 (read in its bundle): the `session/prompt` answer's `usage` and
 * `_meta.quota.model_usage` per model, priced by [CostTable]. A subscription sign-in shows tokens, never dollars.
 */
class B44EngineCostTest {
    @Test fun claudeStepUsage_messageStartThenDelta() {
        val start = JSONObject("""{"type":"message_start","message":{"usage":{"input_tokens":12,"cache_creation_input_tokens":300,"cache_read_input_tokens":4000,"output_tokens":1}}}""")
        val delta = JSONObject("""{"type":"message_delta","usage":{"output_tokens":250}}""")
        val step = EngineUsage.ClaudeSteps()
        assertNull(step.consume(start))
        assertEquals(4312L to 250L, step.consume(delta))
    }

    @Test fun claudeResult_tokensAndTheEnginesOwnCost() {
        val result = JSONObject("""{"type":"result","total_cost_usd":0.0421,"usage":{"input_tokens":20,"cache_creation_input_tokens":500,"cache_read_input_tokens":9000,"output_tokens":800}}""")
        val billed = EngineUsage.claudeResult(result, "claude-sonnet-4-6", billed = true)!!
        assertEquals(9520L, billed.inputTokens)
        assertEquals(800L, billed.outputTokens)
        assertEquals(9000L, billed.cachedInputTokens)
        assertEquals(42_100L, billed.costMicros)
        val subscription = EngineUsage.claudeResult(result, "claude-sonnet-4-6", billed = false)!!
        assertNull("a subscription is not billed per token: no dollars", subscription.costMicros)
        assertEquals(9520L, subscription.inputTokens)
        assertNull("no usage, nothing reported", EngineUsage.claudeResult(JSONObject("""{"type":"result"}"""), "m", billed = true))
    }

    @Test fun geminiPromptAnswer_tokensAndCostPerModel() {
        val answer = JSONObject("""{"stopReason":"end_turn","usage":{"inputTokens":10000,"outputTokens":1000,"cachedReadTokens":2000,"totalTokens":11000},
            "_meta":{"quota":{"token_count":{"input_tokens":10000,"output_tokens":1000},"model_usage":[
              {"model":"gemini-2.5-flash","token_count":{"input_tokens":8000,"output_tokens":600}},
              {"model":"gemini-2.5-flash-lite","token_count":{"input_tokens":2000,"output_tokens":400}}]}}}""")
        val u = EngineUsage.acpPrompt(answer, "auto", CostTable())!!
        assertEquals(10_000L, u.inputTokens)
        assertEquals(1_000L, u.outputTokens)
        assertEquals(2_000L, u.cachedInputTokens)
        // flash 8000 in × 0.30 + 600 out × 2.50 ; lite 2000 × 0.10 + 400 × 0.40 (per million) = 2400+1500+200+160 µ$
        assertEquals(4_260L, u.costMicros)
        val unknown = EngineUsage.acpPrompt(JSONObject("""{"usage":{"inputTokens":5,"outputTokens":2,"totalTokens":7}}"""), "mystery-model", CostTable())!!
        assertNull("an unknown price is never invented", unknown.costMicros)
        assertNull(EngineUsage.acpPrompt(JSONObject("""{"stopReason":"end_turn"}"""), "m", CostTable()))
    }

    @Test fun theGaugeAddsUpTheSessionsCost() {
        val t = SessionTelemetry("s", clock = { 1_000L })
        t.start("claude-sonnet-4-6")
        t.onTurnCost(EngineUsage.TurnCost("claude-sonnet-4-6", 9520, 800, 9000, 500, 42_100L))
        t.end()
        t.start("claude-sonnet-4-6")
        t.onTurnCost(EngineUsage.TurnCost("claude-sonnet-4-6", 12000, 300, 11000, 0, 10_000L))
        val snap = t.snapshot()
        assertEquals(52_100L, snap.costMicros)
        assertEquals(12000L, snap.inputTokens)
        assertTrue("reported counts", !snap.estimated)
        val noPrice = SessionTelemetry("t", clock = { 1L })
        noPrice.start("x"); noPrice.onTurnCost(EngineUsage.TurnCost("x", 5, 2, 0, 0, null))
        assertNull("no price: tokens only", noPrice.snapshot().costMicros)
    }

    @Test fun bothBridgesFeedTheGauge() {
        val claude = File("src/main/java/com/jarves/mh/runtime/ClaudeRuntimeBridge.kt").readText()
        assertTrue("Claude Code: live step usage", "EngineUsage.ClaudeSteps" in claude && "reportStepUsage" in claude)
        assertTrue("Claude Code: the result's cost", "EngineUsage.claudeResult" in claude && "reportTurnCost" in claude)
        val acp = File("src/main/java/com/jarves/mh/runtime/acp/AcpTurnRunner.kt").readText() + File("src/main/java/com/jarves/mh/runtime/AcpRuntimeBridge.kt").readText()
        assertTrue("Gemini CLI: the prompt answer's usage", "EngineUsage.acpPrompt" in acp && "reportTurnCost" in acp)
    }

    /** Code review MUST 3: a warm Claude Code process reports a running total; two turns of 0.10 then 0.25 cost 0.25. */
    @Test fun aWarmClaudeProcessCountsEachTurnOnce() {
        val totals = com.jarves.mh.v2arch.telemetry.EngineUsage.ClaudeCostTotals()
        val first = totals.turn(100_000L)
        val second = totals.turn(250_000L)
        org.junit.Assert.assertEquals(100_000L, first)
        org.junit.Assert.assertEquals(150_000L, second)
        org.junit.Assert.assertEquals("a new process starts again from its own total", 40_000L, totals.turn(40_000L))
        org.junit.Assert.assertNull(totals.turn(null))
    }
}
