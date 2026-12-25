package com.jarves.mh.outlaw.provider.codec

import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.RequestShape
import com.jarves.mh.outlaw.provider.ThinkingSetting
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.provider.WireFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UxA S3 (RV-FIX128 SHOULD-3): Outlaw never builds a request the API must refuse for its size — budget_tokens stays
 * below max_tokens, and thinking is dropped when under 1024 tokens are left. Plus a table of refusal texts for
 * isThinkingShapeRejection. Runs the real [AnthropicCodec]. Red on 3f049946: a 64 000 budget with 8 192 output tokens
 * sent max_tokens 64 000 ≤ budget_tokens 64 000, and a shape refusal naming budget_tokens was not seen as a shape refusal.
 * The refusal texts follow the API's documented wording; they were not captured from the live API (unverified).
 */
class UxAThinkingBudgetClampRedTest {
    private val naming = ToolNaming(mapOf("edit_file" to "str_replace_based_edit_tool", "shell" to "bash"))
    private fun shape(budget: Int) = RequestShape(dialect = ToolDialect.ANTHROPIC_MESSAGES, cache = CacheStrategy.EXPLICIT_BREAKPOINTS, cacheablePrefixMessages = 0, thinking = ThinkingSetting("high", budget), parallelToolCalls = true)

    @Test
    fun aBudgetNearTheCapIsClampedBelowMaxTokens() {
        val body = AnthropicCodec().body(WireFixtures.request().copy(shape = shape(64_000), maxOutputTokens = 8_192), "claude-sonnet-4-5", naming)
        val max = body.getInt("max_tokens")
        val budget = body.getJSONObject("thinking").getInt("budget_tokens")
        assertTrue("max_tokens $max must exceed budget_tokens $budget", max > budget)
        assertTrue(max <= AnthropicCodec.MAX_TOKENS_CAP)
        assertEquals(AnthropicCodec.MAX_TOKENS_CAP - 8_192, budget)
    }

    @Test
    fun underAThousandTokensLeftTheStepRunsWithoutThinking() {
        val body = AnthropicCodec().body(WireFixtures.request().copy(shape = shape(16_384), maxOutputTokens = 63_500), "claude-sonnet-4-5", naming)
        assertFalse(body.has("thinking"))
        assertEquals(63_500, body.getInt("max_tokens"))
    }

    @Test
    fun refusalTextsAreSortedIntoShapeAndSize() {
        fun err(m: String) = """{"type":"error","error":{"type":"invalid_request_error","message":"$m"}}"""
        val shape = listOf(
            "thinking.type.enabled is not supported for this model. Use thinking.type.adaptive and output_config.effort instead.",
            "thinking: Extra inputs are not permitted",
            "thinking.type: Input should be enabled, disabled or adaptive; budget_tokens is not used with adaptive",
            "This model does not support thinking.",
        )
        val size = listOf(
            "max_tokens must be greater than thinking.budget_tokens",
            "thinking.budget_tokens: Input should be greater than or equal to 1024",
        )
        shape.forEach { assertTrue(it, AnthropicCodec.isThinkingShapeRejection(400, err(it))) }
        size.forEach { assertFalse(it, AnthropicCodec.isThinkingShapeRejection(400, err(it))) }
        assertFalse(AnthropicCodec.isThinkingShapeRejection(429, err(shape[0])))
    }
}
