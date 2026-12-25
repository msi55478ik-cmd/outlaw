package com.jarves.mh.outlaw.provider.codec

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RequestShape
import com.jarves.mh.outlaw.provider.ThinkingSetting
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.provider.WireFixtures
import com.jarves.mh.outlaw.provider.WireFixtures.decode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiChatCodecTest {
    /** DeepSeek reasoner-style turn: reasoning_content, two parallel tool calls by index, cache-hit usage, [DONE]. */
    private val deepseekTurn = WireFixtures.sse(
        """{"choices":[{"index":0,"delta":{"role":"assistant","reasoning_content":"Il faut lire "}}]}""",
        """{"choices":[{"index":0,"delta":{"reasoning_content":"deux fichiers."}}]}""",
        """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_a","type":"function","function":{"name":"read_file","arguments":""}}]}}]}""",
        """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":1,"id":"call_b","type":"function","function":{"name":"read_file","arguments":"{\"path\":"}}]}}]}""",
        """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"path\":\"a\"}"}}]}}]}""",
        """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":1,"function":{"arguments":"\"b\"}"}}]}}]}""",
        """{"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""",
        """{"choices":[],"usage":{"prompt_tokens":3000,"completion_tokens":40,"prompt_cache_hit_tokens":2944,"prompt_cache_miss_tokens":56}}""",
        "[DONE]",
    )

    @Test
    fun decodesParallelFragmentsByIndexReasoningAndDeepSeekCacheHits() {
        val codec = OpenAiChatCodec(ProviderId.DEEPSEEK)
        val events = decode(codec.decoder(WireFixtures.request(), ToolNaming.IDENTITY), deepseekTurn)
        val calls = WireFixtures.calls(events)
        assertEquals(listOf("call_a", "call_b"), calls.map { it.id })
        assertEquals("""{"path":"a"}""", calls[0].argumentsJson)
        assertEquals("""{"path":"b"}""", calls[1].argumentsJson)
        assertEquals(2, events.count { it is ModelEvent.ToolCallEnd })
        assertEquals(ModelEvent.Usage(3000, 40, 2944), events.filterIsInstance<ModelEvent.Usage>().single())
        assertEquals(ModelEvent.Finished(FinishReason.TOOL_USE), events.last())
        assertEquals("Il faut lire deux fichiers.", events.filterIsInstance<ModelEvent.ProviderState>().single().block.payload)

        // Inside the same tool loop, DeepSeek gets its reasoning_content back (Assistant.opaque); tool errors are marked.
        val loop = listOf(ModelMessage.User("go"), WireFixtures.assistant(events), ModelMessage.ToolReply("call_a", "read_file", "A", false), ModelMessage.ToolReply("call_b", "read_file", "absent", true))
        val body = codec.body(WireFixtures.request(*loop.toTypedArray()), "deepseek-reasoner", ToolNaming.IDENTITY)
        val msgs = body.getJSONArray("messages")
        assertEquals("system", msgs.getJSONObject(0).getString("role"))
        val a = msgs.getJSONObject(2)
        assertTrue(a.isNull("content"))
        assertEquals("Il faut lire deux fichiers.", a.getString("reasoning_content"))
        assertEquals("ERROR: absent", msgs.getJSONObject(4).getString("content"))
        assertFalse(body.has("parallel_tool_calls"))
        assertTrue(body.getJSONObject("stream_options").getBoolean("include_usage"))
    }

    @Test
    fun openRouterBodyCarriesReasoningEffortCacheControlAndProviderOrder() {
        val codec = OpenAiChatCodec(ProviderId.OPENROUTER, openRouterProviders = listOf("anthropic", "google-vertex"))
        val shape = RequestShape(dialect = ToolDialect.OPENAI_CHAT_COMPAT, cache = CacheStrategy.EXPLICIT_BREAKPOINTS, thinking = ThinkingSetting("high", 16_384), parallelToolCalls = true)
        val call = codec.buildCall(WireFixtures.request().copy(shape = shape), ProviderConfig(ProviderId.OPENROUTER, "anthropic/claude-sonnet-4.5", "k"), WireFixtures.FAKE_KEY, ToolNaming(mapOf("edit_file" to "str_replace_based_edit_tool")))
        assertEquals("https://openrouter.ai/api/v1/chat/completions", call.url)
        assertEquals("Bearer ${WireFixtures.FAKE_KEY}", call.headers["authorization"])
        val o = JSONObject(call.body!!)
        assertEquals("high", o.getJSONObject("reasoning").getString("effort"))
        assertTrue(o.getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(0).has("cache_control"))
        assertEquals("anthropic", o.getJSONObject("provider").getJSONArray("order").getString(0))
        assertEquals("str_replace_based_edit_tool", o.getJSONArray("tools").getJSONObject(1).getJSONObject("function").getString("name"))
        assertTrue(o.getBoolean("parallel_tool_calls"))
    }

    @Test
    fun customBaseUrlEndingInV1IsNotDoubled() {
        val call = OpenAiChatCodec(ProviderId.OPENAI_COMPATIBLE).buildCall(WireFixtures.request(), ProviderConfig(ProviderId.OPENAI_COMPATIBLE, "qwen", "k", "https://llm.example/v1/"), "x", ToolNaming.IDENTITY)
        assertEquals("https://llm.example/v1/chat/completions", call.url)
    }

    @Test
    fun serverWithoutDoneButWithFinishReasonIsComplete_cutWithoutFinishIsNetwork() {
        val ok = WireFixtures.sse("""{"choices":[{"delta":{"content":"Bonjour"}}]}""", """{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
        val events = decode(OpenAiChatCodec(ProviderId.OPENAI_COMPATIBLE).decoder(WireFixtures.request(), ToolNaming.IDENTITY), ok)
        assertEquals("Bonjour", WireFixtures.text(events))
        assertEquals(ModelEvent.Finished(FinishReason.END_TURN), events.last())

        val cut = WireFixtures.sse("""{"choices":[{"delta":{"content":"Bon"}}]}""")
        val failed = decode(OpenAiChatCodec(ProviderId.DEEPSEEK).decoder(WireFixtures.request(), ToolNaming.IDENTITY), cut).last() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.NETWORK, failed.error.kind)
    }

    @Test
    fun inStreamErrorObjectAndMalformedChunk() {
        val events = decode(
            OpenAiChatCodec(ProviderId.OPENROUTER).decoder(WireFixtures.request(), ToolNaming.IDENTITY),
            WireFixtures.sse("{broken", """{"error":{"code":429,"message":"Rate limit exceeded"}}"""),
        )
        assertEquals(ProviderErrorKind.RATE_LIMIT, (events.single() as ModelEvent.Failed).error.kind)
    }

    @Test
    fun contentFilterReasoningTokensAndContextTooLong() {
        val events = decode(
            OpenAiChatCodec(ProviderId.OPENROUTER).decoder(WireFixtures.request(), ToolNaming.IDENTITY),
            WireFixtures.sse("""{"choices":[{"delta":{},"finish_reason":"content_filter"}]}""", """{"choices":[],"usage":{"prompt_tokens":5,"completion_tokens":9,"completion_tokens_details":{"reasoning_tokens":7}}}""", "[DONE]"),
        )
        assertEquals(ModelEvent.Finished(FinishReason.CONTENT_FILTER), events.last())
        assertEquals(7L, events.filterIsInstance<ModelEvent.Usage>().single().reasoningTokens)
        val tooLong = decode(OpenAiChatCodec(ProviderId.DEEPSEEK).decoder(WireFixtures.request(), ToolNaming.IDENTITY), WireFixtures.sse("""{"error":{"code":"invalid_request_error","message":"This model's maximum context length is 131072 tokens"}}""")).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.CONTEXT_TOO_LONG, tooLong.error.kind)
    }

    @Test
    fun deepSeekReasoningIsNotResentOutsideTheToolLoop() {
        val turn = ModelMessage.Assistant("ok", listOf(com.jarves.mh.outlaw.core.ToolCall("x", "read_file", "{}")), listOf(com.jarves.mh.outlaw.core.OpaqueBlock(ToolDialect.OPENAI_CHAT_COMPAT, OpenAiChatCodec.REASONING_KIND, "pensée")))
        val later = listOf(ModelMessage.User("a"), turn, ModelMessage.ToolReply("x", "read_file", "A", false), ModelMessage.User("nouvelle question"))
        val body = OpenAiChatCodec(ProviderId.DEEPSEEK).body(WireFixtures.request(*later.toTypedArray()), "deepseek-reasoner", ToolNaming.IDENTITY)
        assertFalse(body.toString().contains("pensée"))
    }
}
