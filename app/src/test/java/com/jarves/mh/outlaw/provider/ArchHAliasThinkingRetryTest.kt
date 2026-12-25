package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.ModelEvent
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H item 12 (RV-126 #6): a Claude id with no readable version (an alias like `claude-opus-latest`) gets the
 * `enabled` thinking shape; a 4.7+ model behind it answers 400 about thinking. 1.2.7 retried WITHOUT thinking, so « Max »
 * ran silently without thinking and every step cost two requests. Now: one retry in the adaptive shape, remembered for
 * the next steps; « off » only if adaptive is refused too. Runs the real HttpModelProvider + AnthropicCodec on a fake
 * transport; only APIs that exist at b71660fc, so this class is red there.
 */
class ArchHAliasThinkingRetryTest {
    private val max = RequestShape(dialect = ToolDialect.ANTHROPIC_MESSAGES, cache = CacheStrategy.EXPLICIT_BREAKPOINTS, cacheablePrefixMessages = 0, thinking = ThinkingSetting("high", 16_384), parallelToolCalls = true)
    private val thinking400 = """{"type":"error","error":{"type":"invalid_request_error","message":"thinking.type: \"enabled\" is not supported for this model. Use \"adaptive\" thinking instead."}}"""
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
    fun anAliasRefusingEnabledIsRetriedAdaptiveAndTheNextStepGoesAdaptiveAtOnce() {
        for (model in listOf("claude-opus-latest", "~anthropic/claude-sonnet-latest")) {
            val t = FakeTransport(FakeAnswer(400, thinking400), ok(), ok())
            val p = provider(model, t)
            val first = WireFixtures.collect(p, WireFixtures.request(model = model).copy(shape = max))
            assertEquals(model, "Salut", WireFixtures.text(first))
            assertTrue(model, first.none { it is ModelEvent.Failed })
            assertEquals(model, "enabled", shape(t.calls[0].body))
            assertEquals("$model: the retry keeps thinking, adaptive", "adaptive", shape(t.calls[1].body))
            assertEquals(model, "high", JSONObject(t.calls[1].body!!).getJSONObject("output_config").getString("effort"))
            val second = WireFixtures.collect(p, WireFixtures.request(model = model).copy(shape = max))
            assertEquals(model, "Salut", WireFixtures.text(second))
            assertEquals("$model: one request for the next step", 3, t.calls.size)
            assertEquals("$model: the next step is adaptive at once", "adaptive", shape(t.calls[2].body))
        }
    }

    @Test
    fun adaptiveRefusedTooMeansOffForTheNextStepsStillOneRetryPerCall() {
        val model = "claude-opus-latest"
        val t = FakeTransport(FakeAnswer(400, thinking400), FakeAnswer(400, thinking400), ok())
        val p = provider(model, t)
        val first = WireFixtures.collect(p, WireFixtures.request(model = model).copy(shape = max))
        assertTrue(first.single() is ModelEvent.Failed)
        assertEquals("one retry per call", 2, t.calls.size)
        val second = WireFixtures.collect(p, WireFixtures.request(model = model).copy(shape = max))
        assertEquals("Salut", WireFixtures.text(second))
        assertEquals(3, t.calls.size)
        assertFalse("after adaptive was refused too, the next step goes without thinking", JSONObject(t.calls[2].body!!).has("thinking"))
    }

    @Test
    fun aVersionedModelStillRetriesWithoutThinkingAndRemembersIt() {
        val model = "claude-sonnet-4-5"
        val t = FakeTransport(FakeAnswer(400, thinking400), ok(), ok())
        val p = provider(model, t)
        assertEquals("Salut", WireFixtures.text(WireFixtures.collect(p, WireFixtures.request(model = model).copy(shape = max))))
        assertFalse(JSONObject(t.calls[1].body!!).has("thinking"))
        assertEquals("Salut", WireFixtures.text(WireFixtures.collect(p, WireFixtures.request(model = model).copy(shape = max))))
        assertEquals("no second 400 round trip on the next step", 3, t.calls.size)
        assertFalse(JSONObject(t.calls[2].body!!).has("thinking"))
    }
}
