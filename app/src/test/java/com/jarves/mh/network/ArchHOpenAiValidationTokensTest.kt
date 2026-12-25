package com.jarves.mh.network

import com.jarves.mh.model.ProviderProtocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** ARCH-H item 22 (LT-6): the key check against api.openai.com sends max_completion_tokens; other hosts keep max_tokens. UNVERIFIED live. */
class ArchHOpenAiValidationTokensTest {
    @Test
    fun keyCheckUsesTheFieldTheHostTakes() {
        val client = ProviderApiClient()
        val openai = JSONObject(client.validationBody("gpt-5.1", ProviderProtocol.OPENAI_CHAT, baseUrl = "https://api.openai.com/v1"))
        assertEquals(8, openai.getInt("max_completion_tokens"))
        assertFalse(openai.has("max_tokens"))
        val other = JSONObject(client.validationBody("m", ProviderProtocol.OPENAI_CHAT, baseUrl = "https://api.deepseek.com"))
        assertEquals(8, other.getInt("max_tokens"))
        assertFalse(other.has("max_completion_tokens"))
    }
}
