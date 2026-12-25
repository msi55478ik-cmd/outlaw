package com.jarves.mh.outlaw.provider.codec

import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.WireFixtures
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * ARCH-H item 22 (LT-6): a chat-completions call to api.openai.com carries max_completion_tokens (OpenAI's reasoning
 * models refuse max_tokens); every other OpenAI-compatible server keeps max_tokens. Runs the real buildCall body.
 * UNVERIFIED against the live OpenAI API (from its published reference).
 */
class ArchHOpenAiMaxCompletionTokensTest {
    private fun body(config: ProviderConfig): JSONObject =
        JSONObject(requireNotNull(OpenAiChatCodec(config.id).buildCall(WireFixtures.request(), config, "k", ToolNaming.IDENTITY).body))

    @Test
    fun openAisOwnHostGetsMaxCompletionTokens() {
        val b = body(ProviderConfig(ProviderId.OPENAI_COMPATIBLE, "gpt-5.1", "k", baseUrl = "https://api.openai.com"))
        assertEquals(WireFixtures.request().maxOutputTokens, b.getInt("max_completion_tokens"))
        assertFalse(b.has("max_tokens"))
    }

    @Test
    fun otherCompatibleServersKeepMaxTokens() {
        for (config in listOf(
            ProviderConfig(ProviderId.DEEPSEEK, "deepseek-chat", "k"),
            ProviderConfig(ProviderId.OPENROUTER, "openai/gpt-5.1", "k"),
            ProviderConfig(ProviderId.OPENAI_COMPATIBLE, "llama", "k", baseUrl = "http://127.0.0.1:8080"),
            ProviderConfig(ProviderId.OPENAI_COMPATIBLE, "x", "k", baseUrl = "https://api.openai.com.evil.example"),
        )) {
            val b = body(config)
            assertEquals(config.baseUrl, WireFixtures.request().maxOutputTokens, b.getInt("max_tokens"))
            assertFalse(config.baseUrl, b.has("max_completion_tokens"))
        }
    }
}
