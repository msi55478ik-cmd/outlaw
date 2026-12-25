package com.jarves.mh.outlaw.provider

import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FIX128 (RV-ARCHH SHOULD-3): a thinking 400 about one request's numbers (`budget_tokens` vs `max_tokens`) still gets
 * that step retried once without thinking, but nothing is remembered: the next step asks for thinking again. A shape
 * refusal is still remembered (ArchHAliasThinkingRetryTest). Runs the real HttpModelProvider + AnthropicCodec on a fake
 * transport. Red on c0cf1dec: any 400 naming thinking turned thinking off for the model for good.
 */
class Fix128ThinkingSizeRefusalTest {
    private val max = RequestShape(dialect = ToolDialect.ANTHROPIC_MESSAGES, cache = CacheStrategy.EXPLICIT_BREAKPOINTS, cacheablePrefixMessages = 0, thinking = ThinkingSetting("high", 16_384), parallelToolCalls = true)
    private val size400 = """{"type":"error","error":{"type":"invalid_request_error","message":"max_tokens must be greater than thinking.budget_tokens"}}"""
    private fun ok() = FakeAnswer(200, WireFixtures.sse(
        """{"type":"message_start","message":{"usage":{"input_tokens":5,"output_tokens":1}}}""",
        """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Salut"}}""",
        """{"type":"content_block_stop","index":0}""",
        """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":3}}""",
        """{"type":"message_stop"}""",
    ))

    private fun provider(model: String, t: FakeTransport) =
        HttpModelProvider(ProviderConfig(ProviderId.ANTHROPIC, model, "anthropic:1"), { WireFixtures.FAKE_KEY.toCharArray() }, t, NetConfig(), io = Dispatchers.Unconfined)

    private fun shape(body: String?): String? = JSONObject(body!!).optJSONObject("thinking")?.getString("type")

    @Test
    fun aSizeRefusalRetriesThisStepButTheNextStepThinksAgain() {
        val model = "claude-sonnet-4-5"
        val t = FakeTransport(FakeAnswer(400, size400), ok(), ok())
        val p = provider(model, t)
        assertEquals("Salut", WireFixtures.text(WireFixtures.collect(p, WireFixtures.request(model = model).copy(shape = max))))
        assertEquals("the refused step is retried once", 2, t.calls.size)
        assertFalse(JSONObject(t.calls[1].body!!).has("thinking"))
        assertEquals("Salut", WireFixtures.text(WireFixtures.collect(p, WireFixtures.request(model = model).copy(shape = max))))
        assertEquals(3, t.calls.size)
        assertTrue("the next step asks for thinking again", JSONObject(t.calls[2].body!!).has("thinking"))
    }
}
