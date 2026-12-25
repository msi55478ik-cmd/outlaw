package com.jarves.mh.runtime

import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import java.net.Socket
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-1: the OpenRouter routing gateway listens on 127.0.0.1, which any app on the phone can reach.
 * It must forward only requests that present the key the engine was launched with, like LocalFormatGateway.
 */
class Arch1OpenRouterGatewayCallerTest {

    /** Sends a request to a fresh gateway and returns the HTTP status line. */
    private fun status(path: String, headers: List<String>): String {
        val gateway = OpenRouterRoutingGateway(
            ProviderProfile(kind = ProviderKind.LLM_ROUTER, openRouterProviderOrder = "anthropic"),
            apiKey = KEY,
        ).start()
        try {
            val port = gateway.url.substringAfterLast(':').toInt()
            return Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5_000
                val request = "POST $path HTTP/1.1\r\nHost: 127.0.0.1\r\n" +
                    headers.joinToString("") { "$it\r\n" } + "\r\n"
                socket.getOutputStream().apply { write(request.toByteArray()); flush() }
                socket.getInputStream().bufferedReader().readLine().orEmpty()
            }
        } finally {
            gateway.close()
        }
    }

    @Test
    fun foreignCallerWithoutKeyIsRefused() {
        val line = status("/v1/messages", listOf("Content-Length: 0"))
        assertTrue(line, line.contains(" 401 "))
    }

    @Test
    fun foreignCallerWithWrongKeyIsRefused() {
        val line = status("/v1/messages", listOf("Authorization: Bearer wrong-key", "Content-Length: 0"))
        assertTrue(line, line.contains(" 401 "))
        val line2 = status("/v1/messages", listOf("x-api-key: wrong-key", "Content-Length: 0"))
        assertTrue(line2, line2.contains(" 401 "))
    }

    @Test
    fun tokenCountingIsRefusedWithoutKeyToo() {
        val line = status("/v1/messages/count_tokens", listOf("Content-Length: 0"))
        assertTrue(line, line.contains(" 401 "))
    }

    @Test
    fun engineKeyAsBearerPassesTheCallerCheck() {
        // Claude Code sends ANTHROPIC_AUTH_TOKEN as a bearer and an empty x-api-key for OpenRouter.
        val line = status("/v1/messages", listOf("x-api-key: ", "Authorization: Bearer $KEY", "Content-Length: 2000000000"))
        assertTrue(line, line.contains(" 413 "))
    }

    @Test
    fun engineKeyAsApiKeyHeaderPassesTheCallerCheck() {
        val line = status("/v1/messages", listOf("x-api-key: $KEY", "Content-Length: 2000000000"))
        assertTrue(line, line.contains(" 413 "))
    }

    private companion object {
        const val KEY = "test-openrouter-key"
    }
}
