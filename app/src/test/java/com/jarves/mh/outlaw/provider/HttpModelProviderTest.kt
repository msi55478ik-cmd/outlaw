package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ProviderErrorKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class HttpModelProviderTest {
    private val gemini = ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "gemini:1")
    private val okTurn = WireFixtures.sse(
        """{"candidates":[{"content":{"parts":[{"text":"Bon"}]}}]}""",
        """{"candidates":[{"content":{"parts":[{"text":"jour"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":1000000,"candidatesTokenCount":1000000}}""",
    )

    private fun provider(transport: HttpTransport, meter: UsageMeter = UsageMeter.NONE, key: CharArray? = WireFixtures.FAKE_KEY.toCharArray(), net: NetConfig = NetConfig(), config: ProviderConfig = gemini) =
        HttpModelProvider(config, { key }, transport, net, meter = meter, io = Dispatchers.Unconfined)

    @Test
    fun streamsOneTurnEndsWithOneFinishedAndMetersBytesTokensCost() {
        val meter = InMemoryUsageMeter()
        val key = WireFixtures.FAKE_KEY.toCharArray()
        val t = FakeTransport(FakeAnswer(200, okTurn))
        val events = WireFixtures.collect(provider(t, meter, key), WireFixtures.request(model = gemini.model))
        assertEquals("Bonjour", WireFixtures.text(events))
        assertEquals(ModelEvent.Finished(FinishReason.END_TURN), events.last())
        assertEquals(1, events.count { it is ModelEvent.Finished || it is ModelEvent.Failed })
        assertTrue("key array wiped after the header was built", key.all { it == '\u0000' })
        assertEquals(1, t.closed)
        val s = meter.all().single()
        assertEquals(okTurn.length.toLong(), s.bytesReceived)
        assertTrue(s.bytesSent > 0)
        assertEquals(2_800_000L, s.costMicros) // 1M in × $0.30 + 1M out × $2.50
        assertEquals(null, s.failure)
    }

    @Test
    fun httpErrorsMapToKindsWithRetryAfter() {
        val r429 = WireFixtures.collect(provider(FakeTransport(FakeAnswer(429, """{"error":{"message":"slow"}}""", mapOf("Retry-After" to "7")))), WireFixtures.request()).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.RATE_LIMIT, r429.error.kind)
        assertEquals(7_000L, r429.error.retryAfterMs)
        val gem429 = WireFixtures.collect(provider(FakeTransport(FakeAnswer(429, """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","details":[{"retryDelay":"17s"}]}}"""))), WireFixtures.request()).single() as ModelEvent.Failed
        assertEquals(17_000L, gem429.error.retryAfterMs)
        val bad = WireFixtures.collect(provider(FakeTransport(FakeAnswer(400, """{"error":{"message":"API key not valid. Please pass a valid API key."}}"""))), WireFixtures.request()).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.AUTH, bad.error.kind)
        val quota = WireFixtures.collect(provider(FakeTransport(FakeAnswer(429, """{"error":{"code":"insufficient_quota","message":"You exceeded your current quota, check your plan and billing details."}}"""))), WireFixtures.request()).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.QUOTA, quota.error.kind)
        // A per-minute 429 that merely links the billing page stays a transient RATE_LIMIT (RV-H2 SHOULD).
        val tpm = WireFixtures.collect(provider(FakeTransport(FakeAnswer(429, """{"error":{"code":"rate_limit_exceeded","type":"tokens","message":"Rate limit reached for gpt-5 on tokens per min (TPM): Limit 30000. Add a payment method at https://platform.openai.com/account/billing to increase your rate limit."}}"""))), WireFixtures.request()).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.RATE_LIMIT, tpm.error.kind)
        val s503 = WireFixtures.collect(provider(FakeTransport(FakeAnswer(503, "upstream down"))), WireFixtures.request()).single() as ModelEvent.Failed
        assertTrue(s503.error.retryable)
    }

    @Test
    fun midStreamDisconnectIsOneNetworkFailureAfterThePartialText() {
        val t = FakeTransport(FakeAnswer(200, okTurn, failAfterBytes = okTurn.indexOf("jour") + 2))
        val events = WireFixtures.collect(provider(t), WireFixtures.request())
        assertEquals("Bon", WireFixtures.text(events))
        val f = events.last() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.NETWORK, f.error.kind)
        assertEquals(1, events.count { it is ModelEvent.Finished || it is ModelEvent.Failed })
    }

    @Test
    fun connectFailureAndMissingKeyNeverThrow() {
        val net = WireFixtures.collect(provider(FakeTransport(FakeAnswer(0, "", throwOnOpen = IOException("no route")))), WireFixtures.request()).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.NETWORK, net.error.kind)
        val t = FakeTransport()
        val nokey = WireFixtures.collect(provider(t, key = null), WireFixtures.request()).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.AUTH, nokey.error.kind)
        assertTrue(t.calls.isEmpty())
    }

    @Test
    fun cancellingTheCollectorClosesTheConnection() = runBlocking {
        val t = FakeTransport(FakeAnswer(200, okTurn))
        val firstEvent = provider(t).stream(WireFixtures.request()).first()
        assertEquals(ModelEvent.TextDelta("Bon"), firstEvent)
        assertEquals(1, t.closed)
    }

    @Test
    fun geminiExplicitCacheIsCreatedOnceThenOnlyTheDeltaIsSent() {
        val big = "x".repeat(20_000)
        val history = listOf(ModelMessage.User(big), ModelMessage.Assistant("ok"))
        val shape = RequestShape(dialect = ToolDialect.GEMINI_FUNCTIONS, cache = CacheStrategy.EXPLICIT_HANDLE, cacheKey = "proj:gemini@1")
        val req1 = WireFixtures.request(*(history + ModelMessage.User("q1")).toTypedArray(), model = gemini.model).copy(shape = shape.copy(cacheablePrefixMessages = 2))
        val req2 = WireFixtures.request(*(history + ModelMessage.User("q1") + ModelMessage.Assistant("r1") + ModelMessage.User("q2")).toTypedArray(), model = gemini.model).copy(shape = shape.copy(cacheablePrefixMessages = 4))
        val t = FakeTransport(
            FakeAnswer(200, """{"name":"cachedContents/c1","model":"models/gemini-2.5-flash"}"""),
            FakeAnswer(200, okTurn),
            FakeAnswer(200, okTurn),
        )
        val p = provider(t)
        WireFixtures.collect(p, req1)
        WireFixtures.collect(p, req2)
        assertEquals(3, t.calls.size)
        assertTrue(t.calls[0].url.endsWith("/v1beta/cachedContents"))
        assertNotNull(p.geminiCacheFor("proj:gemini@1"))
        val second = JSONObject(t.calls[2].body!!)
        assertEquals("cachedContents/c1", second.getString("cachedContent"))
        assertEquals(3, second.getJSONArray("contents").length()) // q1, r1, q2 — the 20 kB prefix is not re-sent
        assertTrue(t.calls[2].body!!.length < 2_000)
    }

    @Test
    fun gzipRequestBodiesOnlyWhereEnabled() {
        val t = FakeTransport(FakeAnswer(200, okTurn), FakeAnswer(200, okTurn))
        val big = WireFixtures.request(ModelMessage.User("y".repeat(10_000)))
        WireFixtures.collect(provider(t), big)
        WireFixtures.collect(provider(t, net = NetConfig(gzipRequestProviders = setOf(ProviderId.GEMINI))), big)
        assertEquals(listOf(false, true), t.gzipFlags)
    }

    @Test
    fun errorMessagesNeverCarryTheKeyOrAQueryStringAndContextTooLongIsTyped() {
        val body = """{"error":{"message":"Bad key ${WireFixtures.FAKE_KEY} for https://generativelanguage.googleapis.com/v1beta/models/x?key=AIzaSyFAKEFAKEFAKEFAKEFAKE123&alt=sse"}}"""
        val f = WireFixtures.collect(provider(FakeTransport(FakeAnswer(400, body))), WireFixtures.request()).single() as ModelEvent.Failed
        assertTrue(f.error.message, !f.error.message.contains(WireFixtures.FAKE_KEY))
        assertTrue(f.error.message, !f.error.message.contains("AIzaSy"))
        assertTrue(f.error.message, !f.error.message.contains("?"))
        assertTrue(f.error.message.contains("generativelanguage.googleapis.com/v1beta/models/x"))
        val tooLong = WireFixtures.collect(provider(FakeTransport(FakeAnswer(400, """{"error":{"type":"invalid_request_error","message":"prompt is too long: 250000 tokens > 200000 maximum"}}"""))), WireFixtures.request()).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.CONTEXT_TOO_LONG, tooLong.error.kind)
        assertTrue(!tooLong.error.retryable)
    }

    @Test
    fun failedGeminiCacheCreateIsRememberedNotRetriedEveryStep() {
        // RV-H2 MUST 4: a free key answers the cachedContents create with 400; over 3 steps it is tried exactly once.
        val big = "x".repeat(20_000)
        val shape = RequestShape(dialect = ToolDialect.GEMINI_FUNCTIONS, cache = CacheStrategy.EXPLICIT_HANDLE, cacheKey = "proj:gemini@1")
        var history = listOf<ModelMessage>(ModelMessage.User(big), ModelMessage.Assistant("ok"))
        val t = FakeTransport(
            FakeAnswer(400, """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"CachedContent is not supported for this tier"}}"""),
            FakeAnswer(200, okTurn), FakeAnswer(200, okTurn), FakeAnswer(200, okTurn),
        )
        val p = provider(t)
        repeat(3) { i ->
            val msgs = history + ModelMessage.User("q$i")
            val events = WireFixtures.collect(p, WireFixtures.request(*msgs.toTypedArray(), model = gemini.model).copy(shape = shape.copy(cacheablePrefixMessages = msgs.size - 1)))
            assertEquals(ModelEvent.Finished(FinishReason.END_TURN), events.last())
            history = msgs + ModelMessage.Assistant("r$i")
        }
        assertEquals(1, t.calls.count { it.url.endsWith("/cachedContents") })
        assertEquals(4, t.calls.size)
        assertTrue(t.calls.drop(1).none { JSONObject(it.body!!).has("cachedContent") })
        assertEquals(null, p.geminiCacheFor("proj:gemini@1"))
    }

    @Test
    fun aRateLimitedGeminiCacheCreateBacksOffOneTtlNotAnHour() {
        // RV-H2b SHOULD: a 429 on cachedContents is transient, so the create is tried again after one cache TTL (600 s).
        val big = "x".repeat(20_000)
        val shape = RequestShape(dialect = ToolDialect.GEMINI_FUNCTIONS, cache = CacheStrategy.EXPLICIT_HANDLE, cacheKey = "proj:gemini@1")
        val tooMany = FakeAnswer(429, """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"rate"}}""")
        val t = FakeTransport(tooMany, FakeAnswer(200, okTurn), tooMany, FakeAnswer(200, okTurn))
        var now = 1_000_000L
        val p = HttpModelProvider(gemini, { WireFixtures.FAKE_KEY.toCharArray() }, t, NetConfig(), io = Dispatchers.Unconfined, clock = { now })
        var history = listOf<ModelMessage>(ModelMessage.User(big), ModelMessage.Assistant("ok"))
        repeat(2) { i ->
            val msgs = history + ModelMessage.User("q$i")
            val events = WireFixtures.collect(p, WireFixtures.request(*msgs.toTypedArray(), model = gemini.model).copy(shape = shape.copy(cacheablePrefixMessages = msgs.size - 1)))
            assertEquals(ModelEvent.Finished(FinishReason.END_TURN), events.last())
            history = msgs + ModelMessage.Assistant("r$i")
            now += 601_000L // one TTL later (an hour-long back-off would skip the second create)
        }
        assertEquals(2, t.calls.count { it.url.endsWith("/cachedContents") })
    }

    @Test
    fun meterCarriesCacheWriteAndReasoningAndBillsClaudeCacheWritesAtTheWriteRate() {
        // RV-H2 MUST 5: contract v2 Usage fields reach the meter; Anthropic 5-minute cache writes cost 1.25× input.
        val meter = InMemoryUsageMeter()
        val claude = ProviderConfig(ProviderId.ANTHROPIC, "claude-sonnet-4-5", "anthropic:1")
        val sse = WireFixtures.sse(
            """{"type":"message_start","message":{"usage":{"input_tokens":0,"cache_creation_input_tokens":1000000,"cache_read_input_tokens":0}}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":0}}""",
            """{"type":"message_stop"}""",
        )
        WireFixtures.collect(provider(FakeTransport(FakeAnswer(200, sse)), meter, config = claude), WireFixtures.request(model = claude.model))
        val s = meter.all().single()
        assertEquals(1_000_000L, s.cacheWriteTokens)
        assertEquals(3_750_000L, s.costMicros) // 1M cache-write tokens × $3.75, not × $3.00

        val gem = WireFixtures.sse("""{"candidates":[{"content":{"parts":[{"text":"ok"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5,"thoughtsTokenCount":12}}""")
        WireFixtures.collect(provider(FakeTransport(FakeAnswer(200, gem)), meter), WireFixtures.request(model = gemini.model))
        assertEquals(12L, meter.all().last().reasoningTokens)
    }

    @Test
    fun malformedBaseUrlIsOneTypedBadRequestNeverAThrow() {
        // RV-H2 MUST 6: OPENAI_COMPATIBLE with baseUrl "" — the real transport's URI.create(...).toURL() throws IllegalArgumentException.
        val compat = ProviderConfig(ProviderId.OPENAI_COMPATIBLE, "llama", "openai_compatible:1", baseUrl = "")
        val real = HttpModelProvider(compat, { WireFixtures.FAKE_KEY.toCharArray() }, UrlConnectionTransport(), io = Dispatchers.Unconfined)
        val events = WireFixtures.collect(real, WireFixtures.request(model = "llama"))
        val f = events.single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.BAD_REQUEST, f.error.kind)
        assertTrue(!f.error.message.contains(WireFixtures.FAKE_KEY))

        val bad = WireFixtures.collect(provider(FakeTransport(FakeAnswer(0, "", throwOnOpen = IllegalArgumentException("proxy host '${WireFixtures.FAKE_KEY}' invalid")))), WireFixtures.request()).single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.BAD_REQUEST, bad.error.kind)
        assertTrue(!bad.error.message.contains(WireFixtures.FAKE_KEY))
    }
}
