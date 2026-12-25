package com.jarves.mh.outlaw.provider.codec

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RequestShape
import com.jarves.mh.outlaw.provider.ThinkingSetting
import com.jarves.mh.outlaw.provider.WireFixtures
import com.jarves.mh.outlaw.provider.WireFixtures.decode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiCodecTest {
    private val naming = ToolNaming(mapOf("edit_file" to "replace", "shell" to "run_shell_command"))

    /** Gemini 3 turn: a thought summary, text, two parallel function calls (one signed) in one chunk, cache-hit usage. */
    private val turn = WireFixtures.sse(
        """{"candidates":[{"content":{"role":"model","parts":[{"text":"Je regarde le projet.","thought":true}]}}]}""",
        """{"candidates":[{"content":{"role":"model","parts":[{"text":"Je lis deux fichiers."}]}}]}""",
        """{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"read_file","args":{"path":"a.kt"}},"thoughtSignature":"GSIG"},{"functionCall":{"name":"run_shell_command","args":{"command":"ls"}}}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":5000,"candidatesTokenCount":30,"thoughtsTokenCount":12,"cachedContentTokenCount":4096}}""",
    )

    @Test
    fun bodyUsesNativeFunctionDeclarationsCliToolNamesAndThinkingLevel() {
        val req = WireFixtures.request(ModelMessage.User("salut")).copy(shape = RequestShape(thinking = ThinkingSetting("high", 16_384)))
        val call = GeminiCodec().buildCall(req, ProviderConfig(ProviderId.GEMINI, "gemini-3-pro-preview", "k"), WireFixtures.FAKE_KEY, naming)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-3-pro-preview:streamGenerateContent?alt=sse", call.url)
        assertEquals(WireFixtures.FAKE_KEY, call.headers["x-goog-api-key"])
        assertFalse(call.url.contains(WireFixtures.FAKE_KEY))
        val o = JSONObject(call.body!!)
        assertEquals("SYS", o.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        val decls = o.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals("replace", decls.getJSONObject(1).getString("name"))
        assertTrue(decls.getJSONObject(1).has("parametersJsonSchema"))
        assertEquals("high", o.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
    }

    @Test
    fun thinkingPerModelFamily() {
        assertEquals(0, GeminiCodec.thinkingConfig("gemini-2.5-flash", "minimal", 0)!!.getInt("thinkingBudget"))
        assertEquals(128, GeminiCodec.thinkingConfig("gemini-2.5-pro", null, null)!!.getInt("thinkingBudget"))
        assertEquals("low", GeminiCodec.thinkingConfig("gemini-3-pro-preview", "minimal", 0)!!.getString("thinkingLevel"))
        assertEquals("minimal", GeminiCodec.thinkingConfig("gemini-3-flash", null, null)!!.getString("thinkingLevel"))
        assertEquals(null, GeminiCodec.thinkingConfig("gemma-3", "high", null))
    }

    @Test
    fun decodesParallelCallsWithMintedIdsThoughtsUsageAndCarriesTheSignature() {
        val codec = GeminiCodec()
        val events = decode(codec.decoder(WireFixtures.request(), naming), turn)
        assertEquals("Je lis deux fichiers.", WireFixtures.text(events))
        assertEquals("Je regarde le projet.", events.filterIsInstance<ModelEvent.ThinkingDelta>().single().text)
        val calls = WireFixtures.calls(events)
        assertEquals(listOf("read_file", "shell"), calls.map { it.name })
        assertNotEquals(calls[0].id, calls[1].id)
        assertEquals("a.kt", JSONObject(calls[0].argumentsJson).getString("path"))
        assertEquals(ModelEvent.Usage(5000, 42, 4096, 0, 12), events.filterIsInstance<ModelEvent.Usage>().single())
        assertEquals(ModelEvent.Finished(FinishReason.TOOL_USE), events.last())
        assertEquals("GSIG", calls[0].signature)
        assertEquals(null, calls[1].signature)

        // History: the signature rides back on its functionCall part; replies are functionResponse parts in one user turn.
        val loop = listOf(ModelMessage.User("go"), ModelMessage.Assistant("", calls), ModelMessage.ToolReply(calls[0].id, "read_file", "fun a()", false), ModelMessage.ToolReply(calls[1].id, "shell", "permission refusée", true))
        val body = codec.body(WireFixtures.request(*loop.toTypedArray()), "gemini-3-flash", naming)
        val contents = body.getJSONArray("contents")
        assertEquals(3, contents.length())
        val model = contents.getJSONObject(1).getJSONArray("parts")
        assertEquals("GSIG", model.getJSONObject(0).getString("thoughtSignature"))
        assertEquals("run_shell_command", model.getJSONObject(1).getJSONObject("functionCall").getString("name"))
        val replies = contents.getJSONObject(2).getJSONArray("parts")
        assertEquals(2, replies.length())
        assertTrue(replies.getJSONObject(1).getJSONObject("functionResponse").getJSONObject("response").has("error"))
    }

    @Test
    fun unknownSignatureGetsTheDocumentedBypassOnTheFirstCallOnly() {
        val loop = listOf(ModelMessage.User("go"), ModelMessage.Assistant("", listOf(ToolCall("x1", "read_file", "{}"), ToolCall("x2", "read_file", "{}"))))
        val parts = GeminiCodec().body(WireFixtures.request(*loop.toTypedArray()), "gemini-3-pro", naming).getJSONArray("contents").getJSONObject(1).getJSONArray("parts")
        assertEquals(GeminiCodec.SKIP_SIGNATURE, parts.getJSONObject(0).getString("thoughtSignature"))
        assertFalse(parts.getJSONObject(1).has("thoughtSignature"))
    }

    @Test
    fun cachedPrefixReplacesSystemToolsAndCoveredMessages() {
        val msgs = listOf(ModelMessage.User("a"), ModelMessage.Assistant("b"), ModelMessage.User("c"))
        val codec = GeminiCodec(cached = { key -> if (key == "p1") CachedPrefix("cachedContents/abc", 2, Long.MAX_VALUE) else null })
        val body = codec.body(WireFixtures.request(*msgs.toTypedArray()).copy(shape = RequestShape(cacheKey = "p1")), "gemini-2.5-flash", naming)
        assertEquals("cachedContents/abc", body.getString("cachedContent"))
        assertFalse(body.has("systemInstruction"))
        assertFalse(body.has("tools"))
        assertEquals(1, body.getJSONArray("contents").length())
    }

    @Test
    fun errorChunkRateLimitAndSafetyBlockAndCut() {
        val e = decode(GeminiCodec().decoder(WireFixtures.request(), naming), WireFixtures.sse("""{"error":{"code":429,"message":"Quota exceeded","status":"RESOURCE_EXHAUSTED"}}""")).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.RATE_LIMIT, e.error.kind)
        val s = decode(GeminiCodec().decoder(WireFixtures.request(), naming), WireFixtures.sse("""{"candidates":[{"finishReason":"SAFETY"}]}""")).last()
        assertEquals(ModelEvent.Finished(FinishReason.CONTENT_FILTER), s)
        val tooLong = decode(GeminiCodec().decoder(WireFixtures.request(), naming), WireFixtures.sse("""{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"The input token count (1200000) exceeds the maximum number of tokens allowed (1048576)."}}""")).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.CONTEXT_TOO_LONG, tooLong.error.kind)
        val cut = decode(GeminiCodec().decoder(WireFixtures.request(), naming), WireFixtures.sse("""{"candidates":[{"content":{"parts":[{"text":"Bon"}]}}]}""")).last() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.NETWORK, cut.error.kind)
    }
}
