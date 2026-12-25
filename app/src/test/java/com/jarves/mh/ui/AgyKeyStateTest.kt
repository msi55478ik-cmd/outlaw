package com.jarves.mh.ui

import com.jarves.mh.runtime.AntigravityAuthState
import com.jarves.mh.runtime.AntigravityAuthStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FL6: key mode as the screens and the launcher see it (pure). */
class AgyKeyStateTest {
    private val signedOut = AppUiState(antigravityAuth = AntigravityAuthState(status = AntigravityAuthStatus.SIGNED_OUT))

    @Test fun `key mode makes agy ready without touching the Google auth state`() {
        assertFalse(signedOut.agyReady)
        val key = signedOut.copy(agyKey = AgyKeyUi(active = true, savedHint = "abcd"))
        assertTrue(key.agyReady)
        assertEquals(AntigravityAuthStatus.SIGNED_OUT, key.antigravityAuth.status)
        // The chat sees a ready agent (no Google banner, sending allowed).
        assertEquals(AntigravityAuthStatus.SIGNED_IN, key.agyAuthForChat.status)
        // A saved key with the mode off changes nothing (never switched on by itself).
        val saved = signedOut.copy(agyKey = AgyKeyUi(active = false, savedHint = "abcd"))
        assertFalse(saved.agyReady)
        assertEquals(AntigravityAuthStatus.SIGNED_OUT, saved.agyAuthForChat.status)
    }

    @Test fun `Google mode is untouched by a key`() {
        val google = AppUiState(antigravityAuth = AntigravityAuthState(status = AntigravityAuthStatus.SIGNED_IN, accountEmail = "a@b.c"))
        assertTrue(google.agyReady)
        assertEquals("a@b.c", google.agyAuthForChat.accountEmail)
    }

    @Test fun `model sync in key mode, a Google-only model falls back to agy's default`() {
        assertEquals("", agyLaunchModel("claude-opus-5-5-high", keyMode = true))
        assertEquals("", agyLaunchModel("gpt-oss-120b-medium", keyMode = true))
        assertEquals("gemini-3.8-flash-high", agyLaunchModel("gemini-3.8-flash-high", keyMode = true))
        assertEquals("", agyLaunchModel("", keyMode = true))
        assertEquals("claude-opus-5-5-high", agyLaunchModel("claude-opus-5-5-high", keyMode = false))
    }

    @Test fun `a Google account refusal opens the Gemini key route`() {
        // AGY-FIX: on a 403 "Verify your account" the key row is open, not collapsed.
        assertTrue(agyKeyAfterRefusal(AgyKeyUi()).expanded)
        val open = AgyKeyUi(expanded = true, savedHint = "abcd")
        assertEquals(open, agyKeyAfterRefusal(open))
        // Key mode already on: nothing to open (the active row shows instead).
        val active = AgyKeyUi(active = true, savedHint = "abcd")
        assertEquals(active, agyKeyAfterRefusal(active))
    }
}
