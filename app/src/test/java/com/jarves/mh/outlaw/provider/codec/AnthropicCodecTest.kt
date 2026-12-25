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

class AnthropicCodecTest {
    private val naming = ToolNaming(mapOf("edit_file" to "str_replace_based_edit_tool", "shell" to "bash"))
    private val shape = RequestShape(dialect = ToolDialect.ANTHROPIC_MESSAGES, cache = CacheStrategy.EXPLICIT_BREAKPOINTS, cacheablePrefixMessages = 3, thinking = ThinkingSetting("high", 16_384), parallelToolCalls = true)

    /** Thinking + text + two parallel tool calls with argument fragments + cache-hit usage. */
    private val turn = WireFixtures.sse(
        """{"type":"message_start","message":{"usage":{"input_tokens":20,"cache_read_input_tokens":1800,"cache_creation_input_tokens":0,"output_tokens":1}}}""",
        """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
        """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Je dois lire."}}""",
        """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"SIG123"}}""",
        """{"type":"content_block_stop","index":0}""",
        """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
        """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Je lis "}}""",
        """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"les fichiers."}}""",
        """{"type":"content_block_stop","index":1}""",
        """{"type":"content_block_start","index":2,"content_block":{"type":"tool_use","id":"toolu_1","name":"str_replace_based_edit_tool","input":{}}}""",
        """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{\"command\":\"view\","}}""",
        """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"\"path\":\"a.kt\"}"}}""",
        """{"type":"content_block_stop","index":2}""",
        "not json at all",
        """{"type":"content_block_start","index":3,"content_block":{"type":"tool_use","id":"toolu_2","name":"bash","input":{}}}""",
        """{"type":"content_block_delta","index":3,"delta":{"type":"input_json_delta","partial_json":"{\"command\":\"ls\"}"}}""",
        """{"type":"content_block_stop","index":3}""",
        """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":90}}""",
        """{"type":"message_stop"}""",
    )

    @Test
    fun bodyHasCacheBreakpointsThinkingAndClaudesOwnToolTypes() {
        val codec = AnthropicCodec()
        val req = WireFixtures.request(*WireFixtures.toolLoop().take(1).toTypedArray(), ModelMessage.Assistant("ok"), ModelMessage.User("suite"), ModelMessage.User("encore")).copy(shape = shape)
        val call = codec.buildCall(req, ProviderConfig(ProviderId.ANTHROPIC, "claude-sonnet-4-5", "k"), WireFixtures.FAKE_KEY, naming)
        assertEquals("https://api.anthropic.com/v1/messages", call.url)
        assertEquals(WireFixtures.FAKE_KEY, call.headers["x-api-key"])
        assertFalse(call.toString().contains(WireFixtures.FAKE_KEY))
        val o = JSONObject(call.body!!)
        assertEquals("enabled", o.getJSONObject("thinking").getString("type"))
        assertEquals(16_384, o.getJSONObject("thinking").getInt("budget_tokens"))
        assertTrue(o.getInt("max_tokens") > 16_384)
        assertEquals("ephemeral", o.getJSONArray("system").getJSONObject(0).getJSONObject("cache_control").getString("type"))
        val tools = o.getJSONArray("tools")
        assertEquals("text_editor_20250728", tools.getJSONObject(1).getString("type"))
        assertEquals("bash_20250124", tools.getJSONObject(2).getString("type"))
        assertTrue(tools.getJSONObject(2).has("cache_control"))
        assertFalse(o.getJSONObject("tool_choice").getBoolean("disable_parallel_tool_use"))
        // Prefix breakpoint on the last block of neutral message #3 (the first "suite"/"encore" user turn is merged).
        val msgs = o.getJSONArray("messages")
        assertEquals(3, msgs.length())
        assertTrue(msgs.toString().contains("cache_control"))
    }

    @Test
    fun decodesThinkingTextParallelCallsUsageAndCarriesTheSignedBlock() {
        val codec = AnthropicCodec()
        val req = WireFixtures.request().copy(shape = shape)
        val events = decode(codec.decoder(req, naming), turn)
        assertEquals("Je lis les fichiers.", WireFixtures.text(events))
        assertEquals("Je dois lire.", events.filterIsInstance<ModelEvent.ThinkingDelta>().joinToString("") { it.text })
        val calls = WireFixtures.calls(events)
        assertEquals(listOf("edit_file", "shell"), calls.map { it.name })
        assertEquals("""{"command":"view","path":"a.kt"}""", calls[0].argumentsJson)
        assertEquals(ModelEvent.Usage(1820, 90, 1800), events.filterIsInstance<ModelEvent.Usage>().single())
        assertEquals(ModelEvent.Finished(FinishReason.TOOL_USE), events.last())
        val state = events.filterIsInstance<ModelEvent.ProviderState>().single()
        assertEquals(null, state.callId)
        assertEquals(ToolDialect.ANTHROPIC_MESSAGES, state.block.dialect)
        assertTrue(state.block.payload.contains("SIG123"))

        // Next step inside the tool loop: the signed thinking block (Assistant.opaque) goes back first in the assistant turn.
        val loop = listOf(
            ModelMessage.User("go"),
            WireFixtures.assistant(events),
            ModelMessage.ToolReply("toolu_1", "edit_file", "fun a()", false),
            ModelMessage.ToolReply("toolu_2", "shell", "a.kt", false),
        )
        val body = codec.body(WireFixtures.request(*loop.toTypedArray()).copy(shape = shape), "claude-sonnet-4-5", naming)
        val assistant = body.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
        assertEquals("thinking", assistant.getJSONObject(0).getString("type"))
        assertEquals("SIG123", assistant.getJSONObject(0).getString("signature"))
        assertTrue(body.has("thinking"))
    }

    @Test
    fun thinkingIsDroppedMidLoopWhenTheSignedBlockIsUnknown() {
        val body = AnthropicCodec().body(WireFixtures.request(*WireFixtures.toolLoop().toTypedArray()).copy(shape = shape), "claude-x", naming)
        assertFalse(body.has("thinking"))
        val user = body.getJSONArray("messages").getJSONObject(2).getJSONArray("content")
        assertEquals("tool_result", user.getJSONObject(0).getString("type"))
        assertTrue(user.getJSONObject(1).getBoolean("is_error"))
    }

    @Test
    fun overloadedErrorEventMidStreamIsRetryableServerFailure() {
        val events = decode(AnthropicCodec().decoder(WireFixtures.request(), naming), WireFixtures.sse("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""))
        val f = events.single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.SERVER, f.error.kind)
        assertTrue(f.error.retryable)
    }

    @Test
    fun streamCutBeforeMessageStopIsANetworkFailure() {
        val cut = turn.substringBefore("""{"type":"message_delta"""")
        val events = decode(AnthropicCodec().decoder(WireFixtures.request(), naming), cut)
        assertEquals(ProviderErrorKind.NETWORK, (events.last() as ModelEvent.Failed).error.kind)
        assertEquals(1, events.count { it is ModelEvent.Failed || it is ModelEvent.Finished })
    }

    @Test
    fun structuredAnswerUsesAForcedToolAndComesBackAsText() {
        val req = WireFixtures.request().copy(shape = shape.copy(responseSchema = """{"type":"object","properties":{"ok":{"type":"boolean"}}}"""))
        val body = AnthropicCodec().body(req, "claude-x", naming)
        assertFalse(body.has("thinking"))
        assertEquals(AnthropicCodec.STRUCTURED_TOOL, body.getJSONObject("tool_choice").getString("name"))
        val events = decode(
            AnthropicCodec().decoder(req, naming),
            WireFixtures.sse(
                """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"t","name":"outlaw_structured_answer","input":{}}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"ok\":true}"}}""",
                """{"type":"content_block_stop","index":0}""",
                """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
                """{"type":"message_stop"}""",
            ),
        )
        assertEquals("""{"ok":true}""", WireFixtures.text(events))
        assertTrue(events.none { it is ModelEvent.ToolCallStart })
        assertEquals(ModelEvent.Finished(FinishReason.END_TURN), events.last())
    }

    @Test
    fun refusalPauseCacheWriteAndContextTooLong() {
        fun finish(reason: String) = decode(
            AnthropicCodec().decoder(WireFixtures.request(), naming),
            WireFixtures.sse("""{"type":"message_start","message":{"usage":{"input_tokens":10,"cache_creation_input_tokens":500}}}""", """{"type":"message_delta","delta":{"stop_reason":"$reason"}}""", """{"type":"message_stop"}"""),
        )
        assertEquals(ModelEvent.Finished(FinishReason.REFUSAL), finish("refusal").last())
        assertEquals(ModelEvent.Finished(FinishReason.PAUSE), finish("pause_turn").last())
        assertEquals(ModelEvent.Finished(FinishReason.OTHER), finish("something_new").last())
        assertEquals(ModelEvent.Usage(510, 0, 0, 500), finish("end_turn").filterIsInstance<ModelEvent.Usage>().single())
        val tooLong = decode(AnthropicCodec().decoder(WireFixtures.request(), naming), WireFixtures.sse("""{"type":"error","error":{"type":"invalid_request_error","message":"prompt is too long: 210000 tokens > 200000 maximum"}}""")).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.CONTEXT_TOO_LONG, tooLong.error.kind)
    }

    @Test
    fun oldClaudeGetsNoThinkingFieldAndToolImagesRideInTheToolResult() {
        assertFalse(AnthropicCodec().body(WireFixtures.request().copy(shape = shape), "claude-3-5-sonnet-20241022", naming).has("thinking"))
        val img = java.io.File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)); deleteOnExit() } // a PNG signature: 75f23ee2 sends only sniffed images
        val loop = WireFixtures.toolLoop().toMutableList().apply { this[2] = ModelMessage.ToolReply("c1", "read_file", "capture", false, listOf(img.path)) }
        val body = AnthropicCodec().body(WireFixtures.request(*loop.toTypedArray()), "claude-x", naming)
        val result = body.getJSONArray("messages").getJSONObject(2).getJSONArray("content").getJSONObject(0)
        assertEquals("image", result.getJSONArray("content").getJSONObject(1).getString("type"))
    }

    @Test
    fun interleavedThinkingBetaOnlyForClaude4WithThinkingOn() {
        // RV-H2 SHOULD: without the beta, Claude 4 does not think between the tool calls of a loop.
        val codec = AnthropicCodec()
        fun beta(model: String, thinking: ThinkingSetting) = codec.buildCall(
            WireFixtures.request(model = model).copy(shape = shape.copy(thinking = thinking)),
            ProviderConfig(ProviderId.ANTHROPIC, model, "k"), WireFixtures.FAKE_KEY, naming,
        ).headers["anthropic-beta"]
        assertEquals(AnthropicCodec.INTERLEAVED_THINKING_BETA, beta("claude-sonnet-4-5", ThinkingSetting("high", 16_384)))
        assertEquals(AnthropicCodec.INTERLEAVED_THINKING_BETA, beta("claude-opus-4-1-20250805", ThinkingSetting("high", 16_384)))
        assertEquals(null, beta("claude-sonnet-4-5", ThinkingSetting.OFF))
        assertEquals(null, beta("claude-3-7-sonnet-latest", ThinkingSetting("high", 16_384)))
    }
}
