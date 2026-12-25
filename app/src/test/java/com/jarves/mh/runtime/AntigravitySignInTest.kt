package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.1.2: the sign-in loop seen on a real itel P55+ (Outlaw 0.1.1). */
class AntigravitySignInTest {
    private val signedInStartupLog = """
        W1014 00:55:54.289020      33 cache.go:135] Cache(loadCodeAssistResponse): Singleflight refresh failed: error getting token source: You are not logged into Antigravity.
        E1014 00:55:54.302954      33 errorreport.go:224] error getting token source: You are not logged into Antigravity.
        I1014 00:55:55.091252      37 server.go:3224] Auth succeeded, refreshing features and managers
    """.trimIndent()

    @Test
    fun `transient not-logged-in lines in agy's log never read as signed out`() {
        val message = antigravityFriendlyError("", signedInStartupLog)
        assertTrue(message, message != ANTIGRAVITY_SIGN_IN_ERROR)
        assertFalse(message.contains("sign-in", true))
    }

    @Test
    fun `a real agy error is shown even if the log mentions the network`() {
        assertEquals(
            "The selected Antigravity model is unavailable. Refresh models in Settings.",
            antigravityFriendlyError("invalid model: gemini-9", "dial tcp 1.2.3.4:443: connection reset by peer"),
        )
    }

    @Test
    fun `slow 4G token refresh is a network problem, not a sign-out`() {
        assertEquals(
            "Antigravity could not reach Google. Check your internet or DNS connection, then try again.",
            antigravityFriendlyError(
                "You are not logged into Antigravity",
                "keyringAuth: token validation failed due to network error: context deadline exceeded",
            ),
        )
    }

    @Test
    fun `agy's explicit sign-in message maps to the sign-in error`() {
        assertEquals(
            ANTIGRAVITY_SIGN_IN_ERROR,
            antigravityFriendlyError("Error: Please sign in to view available models."),
        )
    }

    @Test
    fun `diagnostics never keep codes, tokens or OAuth query strings`() {
        val raw = "open https://accounts.google.com/o/oauth2/auth?client_id=1&code_challenge=abc&state=xyz " +
            "code 4/0AbCdEfGhIjKlMnOpQrStUv token=ya29.secretvalue refresh_token: 1//0gAbCdEfGhIjKlMnOpQrStUvWxYz " +
            "Authorization: Bearer abc.def"
        val out = redactDiagnostic(raw)
        listOf("client_id", "code_challenge", "state=xyz", "0AbCdEf", "ya29.secret", "1//0gAb", "abc.def").forEach {
            assertFalse("$it leaked: $out", out.contains(it))
        }
        assertTrue(out.contains("https://accounts.google.com/o/oauth2/auth?…"))
        assertTrue(redactDiagnostic("agy models: exit code 0").contains("exit code 0"))
    }
}
