package com.jarves.mh.outlaw.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ProviderModelsTest {
    @Test
    fun parsesGeminiListKeepingGenerateContentModels() {
        val body = """{"models":[
            {"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash","inputTokenLimit":1048576,"supportedGenerationMethods":["generateContent","countTokens"],"thinking":true},
            {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
            {"name":"models/gemini-3-pro-preview","displayName":"Gemini 3 Pro","supportedGenerationMethods":["generateContent"]}]}"""
        val t = FakeTransport(FakeAnswer(200, body))
        val r = ProviderModels(t).list(ProviderId.GEMINI, ProviderId.GEMINI.defaultBaseUrl, WireFixtures.FAKE_KEY) as ModelListResult.Ok
        assertEquals(listOf("gemini-2.5-flash", "gemini-3-pro-preview"), r.models.map { it.id })
        assertEquals(1048576L, r.models[0].inputTokenLimit)
        assertEquals(WireFixtures.FAKE_KEY, t.calls.single().headers["x-goog-api-key"])
    }

    @Test
    fun openRouterFreeModelsAreFlaggedAndNonChatModelsDropped() {
        val body = """{"data":[{"id":"deepseek/deepseek-chat:free","name":"DeepSeek free","context_length":64000,"pricing":{"prompt":"0","completion":"0"}},
            {"id":"anthropic/claude-sonnet-4.5","name":"Claude Sonnet","pricing":{"prompt":"0.000003","completion":"0.000015"}},
            {"id":"openai/text-embedding-3-small"}]}"""
        val r = ProviderModels(FakeTransport(FakeAnswer(200, body))).list(ProviderId.OPENROUTER, ProviderId.OPENROUTER.defaultBaseUrl, "x") as ModelListResult.Ok
        assertEquals(2, r.models.size)
        assertTrue(r.models[0].free)
        assertEquals(false, r.models[1].free)
    }

    @Test
    fun keyCheckStatuses() {
        fun status(a: FakeAnswer) = ProviderModels(FakeTransport(a)).list(ProviderId.DEEPSEEK, ProviderId.DEEPSEEK.defaultBaseUrl, "x")
        assertEquals(KeyStatus.INVALID, (status(FakeAnswer(401, """{"error":{"message":"Authentication Fails"}}""")) as ModelListResult.Failed).status)
        assertEquals(KeyStatus.NO_QUOTA, (status(FakeAnswer(402, """{"error":{"message":"Insufficient Balance"}}""")) as ModelListResult.Failed).status)
        assertEquals(KeyStatus.UNREACHABLE, (status(FakeAnswer(0, "", throwOnOpen = IOException("dns"))) as ModelListResult.Failed).status)
        assertTrue(status(FakeAnswer(429, "{}")) is ModelListResult.Ok)
    }

    /** RV-H1b2 MUST 1b: only a provider answer that names the KEY makes it INVALID; the network's or the account's 401/403 never do. */
    @Test
    fun aKeyIsInvalidOnlyWhenTheProviderRejectsTheKeyItself() {
        fun status(id: ProviderId, a: FakeAnswer) =
            (ProviderModels(FakeTransport(a)).list(id, id.defaultBaseUrl, "x") as ModelListResult.Failed).status
        // the key itself
        assertEquals(KeyStatus.INVALID, status(ProviderId.OPENAI, FakeAnswer(401, """{"error":{"message":"Incorrect API key provided: sk-xx.","type":"invalid_request_error","code":"invalid_api_key"}}""")))
        assertEquals(KeyStatus.INVALID, status(ProviderId.ANTHROPIC, FakeAnswer(401, """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""")))
        assertEquals(KeyStatus.INVALID, status(ProviderId.GEMINI, FakeAnswer(400, """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}""")))
        assertEquals(KeyStatus.INVALID, status(ProviderId.OPENROUTER, FakeAnswer(401, """{"error":{"message":"No auth credentials found","code":401}}""")))
        // not the key: captive portal / carrier proxy page, region block, org permission, API not enabled
        assertEquals(KeyStatus.UNREACHABLE, status(ProviderId.OPENAI, FakeAnswer(401, "<html><body>Connectez-vous au Wi-Fi</body></html>")))
        assertEquals(KeyStatus.UNREACHABLE, status(ProviderId.DEEPSEEK, FakeAnswer(403, "Forbidden")))
        assertEquals(KeyStatus.UNREACHABLE, status(ProviderId.OPENAI, FakeAnswer(403, """{"error":{"code":"unsupported_country_region_territory","message":"Country, region, or territory not supported","type":"request_forbidden"}}""")))
        assertEquals(KeyStatus.UNREACHABLE, status(ProviderId.ANTHROPIC, FakeAnswer(403, """{"type":"error","error":{"type":"permission_error","message":"Your API key does not have permission to use the specified resource."}}""")))
        assertEquals(KeyStatus.UNREACHABLE, status(ProviderId.GEMINI, FakeAnswer(403, """{"error":{"code":403,"message":"Generative Language API has not been used in project 123 before or it is disabled.","status":"PERMISSION_DENIED","details":[{"reason":"SERVICE_DISABLED"}]}}""")))
    }
}
