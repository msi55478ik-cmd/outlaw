package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.provider.codec.AnthropicCodec
import com.jarves.mh.outlaw.provider.codec.ToolNaming
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HF126 LT-1 (PD/LIVE_TEST.md #1): Claude 4.7 and later reject `thinking:{type:"enabled",budget_tokens}` with a 400
 * (« Claude 4.7 and later models do not support it and reject requests that use it, returning a 400 error », docs
 * fetched 2026-10-20). « Max » must send adaptive thinking there, keep `enabled` for ≤ 4.6, and retry once without
 * thinking when a 400 names thinking. Only APIs that exist at 49fe4951 are used, so this class is red there.
 */
class Hf126ClaudeAdaptiveThinkingTest {
    private val naming = ToolNaming(mapOf("edit_file" to "str_replace_based_edit_tool", "shell" to "bash"))
    private val max = RequestShape(dialect = ToolDialect.ANTHROPIC_MESSAGES, cache = CacheStrategy.EXPLICIT_BREAKPOINTS, cacheablePrefixMessages = 0, thinking = ThinkingSetting("high", 16_384), parallelToolCalls = true)

    /** The envelope of the real 400/401 Anthropic error saved in PD/livetest_fixtures (anthropic_badkey.txt), with the documented thinking refusal. */
    private val thinking400 = """{"type":"error","error":{"type":"invalid_request_error","message":"thinking.type: \"enabled\" is not supported for this model. Use \"adaptive\" thinking instead."},"request_id":"req_011CgE4FtJb17GNJJpnb6S8V"}"""
    private val okTurn = WireFixtures.sse(
        """{"type":"message_start","message":{"usage":{"input_tokens":5,"output_tokens":1}}}""",
        """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Salut"}}""",
        """{"type":"content_block_stop","index":0}""",
        """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":3}}""",
        """{"type":"message_stop"}""",
    )

    private fun call(model: String) = AnthropicCodec().buildCall(WireFixtures.request(model = model).copy(shape = max), ProviderConfig(ProviderId.ANTHROPIC, model, "anthropic:1"), WireFixtures.FAKE_KEY, naming)

    @Test
    fun maxOnClaude47AndLaterSendsAdaptiveThinkingWithAnEffortAndNoBeta() {
        for (model in listOf("claude-opus-4-7", "claude-opus-5-5", "claude-sonnet-5", "claude-sonnet-5-5", "claude-haiku-5-5", "claude-fable-5-1")) {
            val c = call(model)
            val o = JSONObject(c.body!!)
            assertEquals(model, "adaptive", o.getJSONObject("thinking").getString("type"))
            assertFalse(model, o.getJSONObject("thinking").has("budget_tokens"))
            assertEquals(model, "high", o.getJSONObject("output_config").getString("effort"))
            assertNull(model, c.headers["anthropic-beta"])
        }
    }

    @Test
    fun claude46AndOlderKeepEnabledThinkingWithItsBudget() {
        for (model in listOf("claude-sonnet-4-5", "claude-opus-4-5-20251101", "claude-opus-4-20250514", "claude-3-7-sonnet-20250219")) {
            val o = JSONObject(call(model).body!!)
            assertEquals(model, "enabled", o.getJSONObject("thinking").getString("type"))
            assertEquals(model, 16_384, o.getJSONObject("thinking").getInt("budget_tokens"))
            assertFalse(model, o.has("output_config"))
        }
    }

    @Test
    fun a400AboutThinkingIsRetriedOnceWithoutThinking() {
        val cfg = ProviderConfig(ProviderId.ANTHROPIC, "claude-sonnet-4-5", "anthropic:1")
        val t = FakeTransport(FakeAnswer(400, thinking400), FakeAnswer(200, okTurn))
        val p = HttpModelProvider(cfg, { WireFixtures.FAKE_KEY.toCharArray() }, t, NetConfig(), io = Dispatchers.Unconfined)
        val events = WireFixtures.collect(p, WireFixtures.request(model = cfg.model).copy(shape = max))
        assertEquals("Salut", WireFixtures.text(events))
        assertTrue(events.none { it is ModelEvent.Failed })
        assertEquals(2, t.calls.size)
        assertTrue(JSONObject(t.calls[0].body!!).has("thinking"))
        assertFalse("the retry carries no thinking", JSONObject(t.calls[1].body!!).has("thinking"))
    }

    @Test
    fun aDifferent400IsNotRetriedAndAThinking400IsRetriedOnlyOnce() {
        val cfg = ProviderConfig(ProviderId.ANTHROPIC, "claude-sonnet-4-5", "anthropic:1")
        val other = FakeTransport(FakeAnswer(400, """{"type":"error","error":{"type":"invalid_request_error","message":"max_tokens: too large"}}"""), FakeAnswer(200, okTurn))
        val e1 = WireFixtures.collect(HttpModelProvider(cfg, { WireFixtures.FAKE_KEY.toCharArray() }, other, NetConfig(), io = Dispatchers.Unconfined), WireFixtures.request(model = cfg.model).copy(shape = max))
        assertTrue(e1.single() is ModelEvent.Failed)
        assertEquals(1, other.calls.size)
        val twice = FakeTransport(FakeAnswer(400, thinking400), FakeAnswer(400, thinking400), FakeAnswer(200, okTurn))
        val e2 = WireFixtures.collect(HttpModelProvider(cfg, { WireFixtures.FAKE_KEY.toCharArray() }, twice, NetConfig(), io = Dispatchers.Unconfined), WireFixtures.request(model = cfg.model).copy(shape = max))
        assertTrue(e2.single() is ModelEvent.Failed)
        assertEquals(2, twice.calls.size)
    }
}
