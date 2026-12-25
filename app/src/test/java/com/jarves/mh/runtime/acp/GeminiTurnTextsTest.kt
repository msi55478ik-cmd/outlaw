package com.jarves.mh.runtime.acp

import com.jarves.mh.R
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F3, Gemini critic round (MY/CRITIC_GEM.md): what the person reads when a Gemini turn cannot run, and what it
 * must never contain.
 */
class GeminiTurnTextsTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val locales = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")

    private fun body(code: Int, status: String, vararg reasons: String) = JSONObject().put(
        "error",
        JSONObject().put("code", code).put("message", "Google says no").put("status", status)
            .apply { if (reasons.isNotEmpty()) put("details", JSONArray().apply { reasons.forEach { put(JSONObject().put("reason", it)) } }) },
    ).toString()

    // ---- M1: no saved key, no launch ----

    @Test fun `a key engine with no saved key does not start`() {
        val gemini = AcpEngineGemini.GEMINI
        assertTrue(AcpTurnTexts.keyMissing(gemini, null))
        assertTrue(AcpTurnTexts.keyMissing(gemini, "  "))
        assertFalse(AcpTurnTexts.keyMissing(gemini, "AIzaSyExample"))
        // An account engine (signed in by its own login) is never stopped for a missing key.
        val account = AcpEngines.all.first { it.signIn == AcpSignIn.ACCOUNT }
        assertFalse(AcpTurnTexts.keyMissing(account, null))
        // Critic R2 SHOULD-2, on purpose: every key engine (Hermes Agent and OpenClaw too) needs its key saved in Moteurs.
        val keyEngines = AcpEngines.all.filter { it.signIn == AcpSignIn.PROVIDER_KEY }.map { it.engineId }.toSet()
        assertEquals(setOf("gemini", "hermes", "openclaw"), keyEngines)
        AcpEngines.all.filter { it.signIn == AcpSignIn.PROVIDER_KEY }.forEach { assertTrue(it.engineId, AcpTurnTexts.keyMissing(it, null)) }
    }

    @Test fun `the bridge checks the key before it writes or spawns anything`() {
        val bridge = File(main, "java/com/jarves/mh/runtime/AcpRuntimeBridge.kt").readText()
        val check = bridge.indexOf("AcpTurnTexts.keyMissing(")
        assertTrue("no key check in the bridge", check > 0)
        assertTrue("key check before the home files are written", check < bridge.indexOf("AcpHomeFiles.write("))
        assertTrue("key check before the policy preflight", check < bridge.indexOf("profile.guestPreflight"))
    }

    // ---- S1: the key never reaches the chat or the notification ----

    @Test fun `failure text loses the saved key and any Google key`() {
        val saved = "my-saved-key-1234567890"
        val google = "AIza" + "B".repeat(35)
        val text = "Gemini CLI stopped unexpectedly:\nheaders { x-goog-api-key: $saved }\nretry with $google"
        val out = AcpTurnTexts.scrub(text, listOf(saved))
        assertFalse(out, out.contains(saved))
        assertFalse(out, out.contains(google))
        assertTrue(out, out.startsWith("Gemini CLI stopped unexpectedly"))
        // A short or blank « secret » never eats ordinary words.
        assertEquals("ab cd", AcpTurnTexts.scrub("ab cd", listOf("ab", "", null)))
    }

    @Test fun `the bridge scrubs every failure before it is shown`() {
        val bridge = File(main, "java/com/jarves/mh/runtime/AcpRuntimeBridge.kt").readText()
        val onFailure = bridge.substring(bridge.indexOf("}.onFailure { error ->"))
        assertTrue(onFailure.substringBefore("SessionFailed").contains("AcpTurnTexts.scrub("))
    }

    // ---- S2 / S3 / quota: reading Google's refusal honestly ----

    @Test fun `only a key problem is called a refused key`() {
        assertEquals(AcpProviderError.KEY_REFUSED, AcpProviderError.classify(body(400, "INVALID_ARGUMENT", "API_KEY_INVALID")))
        assertEquals(AcpProviderError.KEY_REFUSED, AcpProviderError.classify(body(403, "PERMISSION_DENIED", "API_KEY_SERVICE_BLOCKED")))
        assertEquals(AcpProviderError.KEY_REFUSED, AcpProviderError.classify(body(401, "UNAUTHENTICATED")))
        // The API switched off in the key's project, or a key restricted elsewhere: a new key would not help.
        assertNull(AcpProviderError.classify(body(403, "PERMISSION_DENIED", "SERVICE_DISABLED")))
        assertNull(AcpProviderError.classify(body(403, "PERMISSION_DENIED")))
        assertEquals("Google says no", AcpProviderError.message(body(403, "PERMISSION_DENIED", "SERVICE_DISABLED")))
    }

    @Test fun `Google's array form is read too`() {
        val arr = "[" + body(429, "RESOURCE_EXHAUSTED") + "]"
        assertEquals(AcpProviderError.QUOTA, AcpProviderError.classify(arr))
        assertEquals("Google says no", AcpProviderError.message(arr))
    }

    /** Gemini CLI 0.65.0 ends a spent quota with JSON-RPC error 429 and a plain sentence (captured under PRoot, 2026-10-27). */
    @Test fun `a 429 RPC error with a plain sentence is a spent quota`() {
        assertEquals(AcpProviderError.QUOTA, AcpProviderError.classify("Resource has been exhausted (e.g. check quota).", rpcCode = 429))
        assertNull(AcpProviderError.classify("Resource has been exhausted (e.g. check quota).", rpcCode = -32603))
        assertEquals(AcpProviderError.KEY_REFUSED, AcpProviderError.classify("Unauthorized", rpcCode = 401))
    }

    // ---- S4 / S5: the person's language ----

    @Test fun `each refusal maps to its own sentence`() {
        assertEquals(R.string.f3_acp_key_refused, AcpTurnTexts.providerErrorRes(AcpProviderError.KEY_REFUSED))
        assertEquals(R.string.f3_acp_quota, AcpTurnTexts.providerErrorRes(AcpProviderError.QUOTA))
    }

    @Test fun `every Gemini turn sentence exists in 7 locales with the engine name once`() {
        val keys = listOf("f3_acp_key_refused", "f3_acp_quota", "f3_acp_key_missing", "f3_acp_policy_blocked", "f3_acp_settings_unwritable")
        for (dir in locales) {
            val xml = File(main, "res/$dir/strings_f3.xml").readText()
            for (k in keys) {
                val s = Regex("""<string name="$k">(.*?)</string>""").find(xml)?.groupValues?.get(1)
                assertTrue("$dir/$k missing", s != null)
                assertEquals("$dir/$k: « $s »", 1, Regex("""%1\${'$'}s""").findAll(s!!).count())
                assertFalse("$dir/$k carries a path: « $s »", s.contains("/root") || s.contains("/etc"))
            }
        }
        // French typography: a no-break space before « : ».
        val fr = File(main, "res/values-fr/strings_f3.xml").readText()
        assertFalse("plain space before « : » in fr", Regex("""%1\${'$'}s :""").containsMatchIn(fr))
    }

    @Test fun `the bridge says preflight and settings failures in the person's language, without a path`() {
        val bridge = File(main, "java/com/jarves/mh/runtime/AcpRuntimeBridge.kt").readText()
        assertTrue(bridge.contains("R.string.f3_acp_policy_blocked"))
        assertTrue(bridge.contains("R.string.f3_acp_settings_unwritable"))
        assertFalse("a raw /root path still reaches the person", bridge.contains("\"/root/\$it\""))
    }
}
