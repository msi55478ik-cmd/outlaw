package com.jarves.mh.outlaw.provider.codec

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.profile.Profiles
import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.TaskKind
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

class OpenAiResponsesCodecTest {
    private val naming = ToolNaming(Profiles.CODEX_TOOLS)
    private val codexTools = listOf(WireFixtures.readFile, WireFixtures.applyPatch, WireFixtures.shell)
    private val shape = RequestShape(dialect = ToolDialect.OPENAI_RESPONSES, cache = CacheStrategy.IMPLICIT_KEYED, cacheKey = "proj1:codex@1", thinking = ThinkingSetting("medium"), parallelToolCalls = true)

    private val turn = WireFixtures.named(
        "response.created" to """{"type":"response.created","response":{"id":"resp_1"}}""",
        "response.output_item.done" to """{"type":"response.output_item.done","item":{"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"ENC=="}}""",
        "response.reasoning_summary_text.delta" to """{"type":"response.reasoning_summary_text.delta","delta":"Plan court."}""",
        "response.output_text.delta" to """{"type":"response.output_text.delta","delta":"Je corrige."}""",
        "response.output_item.added" to """{"type":"response.output_item.added","item":{"type":"function_call","id":"fc_1","call_id":"call_1","name":"shell","arguments":""}}""",
        "response.function_call_arguments.delta" to """{"type":"response.function_call_arguments.delta","item_id":"fc_1","delta":"{\"command\":"}""",
        "response.function_call_arguments.delta" to """{"type":"response.function_call_arguments.delta","item_id":"fc_1","delta":"\"gradle test\"}"}""",
        "response.output_item.done" to """{"type":"response.output_item.done","item":{"type":"function_call","id":"fc_1","call_id":"call_1","name":"shell","arguments":"{\"command\":\"gradle test\"}"}}""",
        "response.output_item.done" to """{"type":"response.output_item.done","item":{"type":"apply_patch_call","id":"apc_1","call_id":"call_2","status":"completed","operation":{"type":"update_file","path":"src/A.kt","diff":"@@\n-a\n+b\n"}}}""",
        "response.completed" to """{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":4000,"input_tokens_details":{"cached_tokens":3584},"output_tokens":120}}}""",
    )

    @Test
    fun bodyIsStatelessWithEncryptedReasoningCacheKeyApplyPatchAndSchema() {
        val req = WireFixtures.request(tools = codexTools).copy(shape = shape.copy(responseSchema = """{"type":"object","properties":{"ok":{"type":"boolean"}},"required":["ok"],"additionalProperties":false}"""))
        val call = OpenAiResponsesCodec().buildCall(req, ProviderConfig(ProviderId.OPENAI, "gpt-5-codex", "k"), WireFixtures.FAKE_KEY, naming)
        assertEquals("https://api.openai.com/v1/responses", call.url)
        val o = JSONObject(call.body!!)
        assertFalse(o.getBoolean("store"))
        assertEquals("reasoning.encrypted_content", o.getJSONArray("include").getString(0))
        assertEquals("medium", o.getJSONObject("reasoning").getString("effort"))
        assertEquals("proj1:codex@1", o.getString("prompt_cache_key"))
        assertEquals("SYS", o.getString("instructions"))
        assertEquals("apply_patch", o.getJSONArray("tools").getJSONObject(1).getString("type"))
        assertEquals("function", o.getJSONArray("tools").getJSONObject(2).getString("type"))
        assertTrue(o.getBoolean("parallel_tool_calls"))
        assertEquals("json_schema", o.getJSONObject("text").getJSONObject("format").getString("type"))
    }

    @Test
    fun decodesFunctionArgsDeltasApplyPatchCallReasoningAndCachedUsage() {
        val codec = OpenAiResponsesCodec()
        val events = decode(codec.decoder(WireFixtures.request(), naming), turn)
        assertEquals("Je corrige.", WireFixtures.text(events))
        val calls = WireFixtures.calls(events)
        // RV-H2 MUST 1: the built-in call reaches H3's ApplyPatchTool by its own name, with the V4A `input` it parses.
        assertEquals(listOf("shell", "apply_patch"), calls.map { it.name })
        assertEquals("""{"command":"gradle test"}""", calls[0].argumentsJson)
        assertEquals("*** Begin Patch\n*** Update File: src/A.kt\n@@\n-a\n+b\n*** End Patch", JSONObject(calls[1].argumentsJson).getString("input"))
        assertEquals(ModelEvent.Usage(4000, 120, 3584), events.filterIsInstance<ModelEvent.Usage>().single())
        assertEquals(ModelEvent.Finished(FinishReason.TOOL_USE), events.last())

        // Next step: the encrypted reasoning item goes back before the calls; outputs use each call's own item type.
        val loop = listOf(
            ModelMessage.User("corrige"),
            WireFixtures.assistant(events),
            ModelMessage.ToolReply("call_1", "shell", "BUILD OK", false),
            ModelMessage.ToolReply("call_2", "apply_patch", "patch refusé", true),
        )
        val input = codec.body(WireFixtures.request(*loop.toTypedArray(), tools = codexTools).copy(shape = shape), "gpt-5-codex", naming).getJSONArray("input")
        val types = (0 until input.length()).map { input.getJSONObject(it).getString("type") }
        assertEquals(listOf("message", "reasoning", "message", "function_call", "apply_patch_call", "function_call_output", "apply_patch_call_output"), types)
        assertEquals("ENC==", input.getJSONObject(1).getString("encrypted_content"))
        assertEquals("failed", input.getJSONObject(6).getString("status"))
        assertEquals("@@\n-a\n+b\n", input.getJSONObject(4).getJSONObject("operation").getString("diff"))
    }

    @Test
    fun applyPatchOperationsBecomeV4aInputAndBack() {
        val add = OpenAiResponsesCodec.v4a(JSONObject().put("type", "create_file").put("path", "N.kt").put("diff", "+fun n() {}\n+\n"))
        assertEquals("*** Begin Patch\n*** Add File: N.kt\n+fun n() {}\n+\n*** End Patch", add)
        assertEquals("*** Begin Patch\n*** Add File: M.kt\n+x\n+y\n*** End Patch", OpenAiResponsesCodec.v4a(JSONObject().put("type", "create_file").put("path", "M.kt").put("diff", "x\ny")))
        // RV-H2b SHOULD: a "+" diff with a bare blank line keeps its "+" lines (no "++a") and the blank becomes "+".
        assertEquals("*** Begin Patch\n*** Add File: B.kt\n+a\n+\n+b\n*** End Patch", OpenAiResponsesCodec.v4a(JSONObject().put("type", "create_file").put("path", "B.kt").put("diff", "+a\n\n+b")))
        // Raw content whose own line starts with "+" is still content: every line gets "+".
        assertEquals("*** Begin Patch\n*** Add File: R.md\n+x\n++1\n*** End Patch", OpenAiResponsesCodec.v4a(JSONObject().put("type", "create_file").put("path", "R.md").put("diff", "x\n+1")))
        assertEquals("*** Begin Patch\n*** Delete File: old.txt\n*** End Patch", OpenAiResponsesCodec.v4a(JSONObject().put("type", "delete_file").put("path", "old.txt")))

        // A call written without `operation` (another provider before a failover) goes back as an apply_patch_call...
        val single = JSONObject().put("input", "*** Begin Patch\n*** Update File: src/A.kt\n@@ fun a\n-x\n+y\n*** End Patch").toString()
        val op = OpenAiResponsesCodec.operationOf(single)!!
        assertEquals("update_file", op.getString("type"))
        assertEquals("src/A.kt", op.getString("path"))
        assertEquals("@@ fun a\n-x\n+y", op.getString("diff"))
        // ...and a multi-file patch, which no single operation carries, as a plain function_call with its reply.
        val multi = JSONObject().put("input", "*** Begin Patch\n*** Add File: a\n+1\n*** Delete File: b\n*** End Patch").toString()
        val loop = listOf(
            ModelMessage.User("go"),
            ModelMessage.Assistant("", listOf(com.jarves.mh.outlaw.core.ToolCall("c9", "apply_patch", multi))),
            ModelMessage.ToolReply("c9", "apply_patch", "ok", false),
        )
        val input = OpenAiResponsesCodec().body(WireFixtures.request(*loop.toTypedArray(), tools = codexTools).copy(shape = shape), "gpt-5.1-codex", naming).getJSONArray("input")
        val types = (0 until input.length()).map { input.getJSONObject(it).getString("type") }
        assertEquals(listOf("message", "function_call", "function_call_output"), types)
    }

    @Test
    fun functionCallCutByMaxOutputTokensIsMaxTokensNotToolUse() {
        // RV-H2 MUST 2: a call still open when the response is cut must never be reported as TOOL_USE.
        val events = decode(
            OpenAiResponsesCodec().decoder(WireFixtures.request(), naming),
            WireFixtures.named(
                "response.output_item.added" to """{"type":"response.output_item.added","item":{"type":"function_call","id":"fc_1","call_id":"call_1","name":"shell","arguments":""}}""",
                "response.function_call_arguments.delta" to """{"type":"response.function_call_arguments.delta","item_id":"fc_1","delta":"{\"command\":\"rm"}""",
                "response.incomplete" to """{"type":"response.incomplete","response":{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"usage":{"input_tokens":10,"output_tokens":5}}}""",
            ),
        )
        assertEquals(ModelEvent.Finished(FinishReason.MAX_TOKENS), events.last())
    }

    @Test
    fun minimalEffortOnlyWhereTheModelTakesIt() {
        // RV-H2 MUST 3: the codex profile's CHAT effort is "minimal"; gpt-5-codex / gpt-5.1(-codex) / o-series reject it.
        val chat = Profiles.codex("P").thinkingFor(TaskKind.CHAT)
        assertEquals("minimal", chat.effort)
        fun effort(model: String) = OpenAiResponsesCodec().body(WireFixtures.request().copy(shape = shape.copy(thinking = chat)), model, naming)
            .getJSONObject("reasoning").getString("effort")
        assertEquals("low", effort("gpt-5.1-codex"))
        assertEquals("low", effort("gpt-5-codex"))
        assertEquals("low", effort("gpt-5.1"))
        assertEquals("low", effort("o4-mini"))
        assertEquals("minimal", effort("gpt-5"))
        assertEquals("minimal", effort("gpt-5-mini"))
        assertEquals("minimal", effort("gpt-5-nano-2025-08-07"))
        assertEquals("high", OpenAiResponsesCodec.effortFor("gpt-5.1-codex", "high"))
    }

    @Test
    fun failedResponseAndCutStream() {
        val failed = decode(
            OpenAiResponsesCodec().decoder(WireFixtures.request(), naming),
            WireFixtures.named("response.failed" to """{"type":"response.failed","response":{"error":{"code":"rate_limit_exceeded","message":"slow down"}}}"""),
        ).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.RATE_LIMIT, failed.error.kind)
        val cut = decode(OpenAiResponsesCodec().decoder(WireFixtures.request(), naming), turn.substringBefore("event: response.completed")).last() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.NETWORK, cut.error.kind)
    }

    @Test
    fun noReasoningFieldForNonReasoningModelsAndContentFilterIncomplete() {
        val body = OpenAiResponsesCodec().body(WireFixtures.request().copy(shape = shape), "gpt-4.1-mini", naming)
        assertFalse(body.has("reasoning"))
        assertFalse(body.has("include"))
        val events = decode(
            OpenAiResponsesCodec().decoder(WireFixtures.request(), naming),
            WireFixtures.named("response.incomplete" to """{"type":"response.incomplete","response":{"status":"incomplete","incomplete_details":{"reason":"content_filter"},"usage":{"input_tokens":1,"output_tokens":2,"output_tokens_details":{"reasoning_tokens":2}}}}"""),
        )
        assertEquals(ModelEvent.Finished(FinishReason.CONTENT_FILTER), events.last())
        assertEquals(2L, events.filterIsInstance<ModelEvent.Usage>().single().reasoningTokens)
    }
}
