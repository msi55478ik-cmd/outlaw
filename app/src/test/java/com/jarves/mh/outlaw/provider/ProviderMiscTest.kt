package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.codec.HttpErrors
import com.jarves.mh.outlaw.provider.codec.Urls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy

class ProviderMiscTest {
    @Test
    fun costTableUsesCachedRateAndLongestPrefixAndNeverInventsPrices() {
        val c = CostTable()
        // 1M input of which 900k cached + 100k output on gemini-2.5-flash-lite: 0.1×0.1 + 0.9×0.025 + 0.1×0.4 USD.
        assertEquals(72_500L, c.costMicros("gemini-2.5-flash-lite", 1_000_000, 100_000, 900_000))
        assertEquals(Price(3.0, 15.0, 0.30, 3.75), c.priceFor("anthropic/claude-sonnet-4.5"))
        assertNull(c.costMicros("mystery-model", 10, 10, 0))
        assertEquals(Price(9.0, 9.0, 9.0), CostTable(mapOf("mystery" to Price(9.0, 9.0, 9.0))).priceFor("mystery-model"))
        assertEquals(225_000L, c.cacheSavingMicros("gemini-2.5-flash", 1_000_000))
    }

    @Test
    fun cacheWritesBillAtTheWriteRateAndUnpricedPrefixesStayUnknown() {
        // RV-H2 MUST 5: input 1.2M = 200k cache read + 800k cache write + 200k fresh, on claude-sonnet-4-5.
        val c = CostTable()
        // 0.2×3.00 + 0.2×0.30 + 0.8×3.75 = 0.6 + 0.06 + 3.0 = $3.66
        assertEquals(3_660_000L, c.costMicros("claude-sonnet-4-5", 1_200_000, 0, 200_000, 800_000))
        // No separate write rate (Gemini): writes bill as plain input.
        assertEquals(300_000L, c.costMicros("gemini-2.5-flash", 1_000_000, 0, 0, 1_000_000))
        // SHOULD: gpt-5-pro is not gpt-5 (~12× the price): unknown rather than invented.
        assertNull(c.priceFor("gpt-5-pro"))
        assertEquals(Price(1.25, 10.0, 0.125), c.priceFor("gpt-5.1-codex"))
        assertEquals(Price(1.0, 1.0, 1.0), CostTable(mapOf("gpt-5-pro" to Price(1.0, 1.0, 1.0))).priceFor("gpt-5-pro"))
    }

    @Test
    fun presetsChooseByTierFromTheKeysModelListAndNeverTouchTheMode() {
        val ids = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.5-flash-lite", "gemini-3-pro-preview")
        assertEquals("gemini-2.5-flash-lite", Presets.choose(ProviderId.GEMINI, ModelTier.CHEAP, ids))
        assertEquals("gemini-3-pro-preview", Presets.choose(ProviderId.GEMINI, ModelTier.STRONG, ids))
        val head = ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "g")
        val eco = Presets.routerOptions(Presets.ECO, listOf(head), mapOf(head to ids))
        assertEquals("gemini-2.5-flash-lite", eco.chain.first().model)
        assertTrue(eco.quotaPilot)
        assertEquals(ThinkingOverride.OFF, eco.thinking)
        assertEquals(ThinkingOverride.HIGH, Presets.routerOptions(Presets.MAX, listOf(head), mapOf(head to ids)).thinking)
        assertEquals(Presets.NORMAL, Presets.byId("inconnu"))
        assertEquals(listOf("Éco", "Normal", "Max"), Presets.ALL.map { it.labelFr })
    }

    @Test
    fun netConfigProxyParsingAndUrlJoin() {
        assertEquals(ProxySetting(Proxy.Type.SOCKS, "10.0.0.2", 1080), ProxySetting.parse("socks5://10.0.0.2:1080"))
        assertEquals(ProxySetting(Proxy.Type.HTTP, "proxy.local", 8080), ProxySetting.parse("proxy.local:8080"))
        assertNull(ProxySetting.parse("nope"))
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models", Urls.join("https://generativelanguage.googleapis.com/", "/v1beta/models"))
        assertEquals("https://x.dev/v1/models", Urls.join("https://x.dev/v1", "/v1/models"))
    }

    @Test
    fun httpStatusMapping() {
        assertEquals(ProviderErrorKind.AUTH, HttpErrors.map(401, "{}", null).kind)
        assertEquals(ProviderErrorKind.QUOTA, HttpErrors.map(402, "{}", null).kind)
        assertEquals(ProviderErrorKind.MODEL_UNAVAILABLE, HttpErrors.map(404, """{"error":{"message":"models/gemini-9 is not found"}}""", null).kind)
        assertEquals(ProviderErrorKind.SERVER, HttpErrors.map(529, """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""", "3").kind)
        assertEquals(3_000L, HttpErrors.map(529, "{}", "3").retryAfterMs)
        assertEquals(ProviderErrorKind.BAD_REQUEST, HttpErrors.map(400, """{"error":{"message":"messages: bad"}}""", null).kind)
        assertEquals("Overloaded", HttpErrors.map(529, """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""", null).message)
    }

    @Test
    fun dohResolverParsesTheJsonAnswer() {
        val t = FakeTransport(FakeAnswer(200, """{"Status":0,"Answer":[{"name":"x.","type":5,"data":"y."},{"name":"y.","type":1,"data":"142.250.1.95"}]}"""))
        assertEquals(listOf("142.250.1.95"), DohResolver(t, NetConfig()).resolve("generativelanguage.googleapis.com"))
        assertTrue(t.calls.single().url.startsWith(DohResolver.DEFAULT))
    }

    @Test
    fun cleanStripsQueryStringsAndKeysButKeepsTheWords() {
        val m = HttpErrors.clean("API key not valid (key=AIzaSyFAKEFAKEFAKEFAKEFAKE1) see https://ai.google.dev/docs?x=1 and sk-proj-abcdefghijklmnopqrstu")
        assertTrue(m, m.startsWith("API key not valid (key=…)"))
        assertTrue(m, m.contains("https://ai.google.dev/docs "))
        assertTrue(m, !m.contains("sk-proj"))
        assertTrue(HttpErrors.isContextTooLong("This model's maximum context length is 128000 tokens"))
    }
}
