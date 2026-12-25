package com.jarves.mh.runtime

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** FL6: agy's Gemini API-key mode — settings.json switch, env injection, key shape, error typing. */
class AgyKeyModeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key = "AIzaSyD-" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6q"

    @Test fun `turning key mode on adds modelProvider and keeps the person's keys`() {
        val current = """{"theme":"dark","mcpServers":{"fs":{"command":"npx"}},"autoUpdate":false}"""
        val next = JSONObject(AgyKeyMode.mergedSettings(current, keyMode = true)!!)
        assertEquals("gemini", next.getString("modelProvider"))
        assertEquals("dark", next.getString("theme"))
        assertEquals("npx", next.getJSONObject("mcpServers").getJSONObject("fs").getString("command"))
        assertFalse(next.getBoolean("autoUpdate"))
    }

    @Test fun `turning key mode off removes only our modelProvider`() {
        val next = JSONObject(AgyKeyMode.mergedSettings("""{"modelProvider":"gemini","theme":"dark"}""", keyMode = false)!!)
        assertFalse(next.has("modelProvider"))
        assertEquals("dark", next.getString("theme"))
        // Someone else's provider is not ours to remove.
        assertNull(AgyKeyMode.mergedSettings("""{"modelProvider":"vertex"}""", keyMode = false))
    }

    @Test fun `no change needed returns null, a missing file becomes a fresh object`() {
        assertNull(AgyKeyMode.mergedSettings("""{"modelProvider":"gemini"}""", keyMode = true))
        assertNull(AgyKeyMode.mergedSettings(null, keyMode = false))
        assertEquals("gemini", JSONObject(AgyKeyMode.mergedSettings(null, keyMode = true)!!).getString("modelProvider"))
        assertEquals("gemini", JSONObject(AgyKeyMode.mergedSettings("  ", keyMode = true)!!).getString("modelProvider"))
    }

    @Test fun `a broken settings file is left alone when off, backed up and replaced when on`() {
        val dir = tmp.newFolder("antigravity-cli")
        val file = File(dir, "settings.json").apply { writeText("{ not json") }
        assertTrue(AgyKeyMode.writeSettingsFile(file, keyMode = false))
        assertEquals("{ not json", file.readText())
        assertTrue(AgyKeyMode.writeSettingsFile(file, keyMode = true))
        assertTrue(AgyKeyMode.isKeyModeIn(file.readText()))
        assertEquals("{ not json", File(dir, "settings.json.outlaw-backup").readText())
    }

    @Test fun `the write is atomic and switching back never touches the Google credential`() {
        val root = tmp.newFolder("rootfs")
        val settings = AgyKeyMode.settingsFile(root)
        settings.parentFile!!.mkdirs()
        val credential = File(settings.parentFile, "oauth_creds.json").apply { writeText("{\"refresh\":\"x\"}") }
        settings.writeText("""{"theme":"dark"}""")
        assertTrue(AgyKeyMode.writeSettings(root, keyMode = true))
        assertTrue(AgyKeyMode.isKeyModeIn(settings.readText()))
        assertTrue(AgyKeyMode.writeSettings(root, keyMode = false))
        assertFalse(AgyKeyMode.isKeyModeIn(settings.readText()))
        assertEquals("dark", JSONObject(settings.readText()).getString("theme"))
        assertTrue(credential.isFile)
        assertEquals(listOf("oauth_creds.json", "settings.json"), settings.parentFile!!.list()!!.sorted())
        assertEquals("/root/.gemini/antigravity-cli/settings.json", "/" + settings.relativeTo(root).path)
    }

    @Test fun `the key rides agy's env only in key mode, cleaned`() {
        assertEquals(mapOf("GEMINI_API_KEY" to key), AgyKeyMode.environment(keyMode = true, key = " \"$key\"\n"))
        assertEquals(emptyMap<String, String>(), AgyKeyMode.environment(keyMode = false, key = key))
        assertEquals(emptyMap<String, String>(), AgyKeyMode.environment(keyMode = true, key = null))
        assertEquals(emptyMap<String, String>(), AgyKeyMode.environment(keyMode = true, key = "   "))
    }

    @Test fun `key shape and hint`() {
        assertTrue(AgyKeyMode.looksLikeGeminiKey(key))
        assertTrue(AgyKeyMode.looksLikeGeminiKey("  $key "))
        assertFalse(AgyKeyMode.looksLikeGeminiKey("sk-ant-123"))
        assertEquals(key.takeLast(4), AgyKeyMode.hint(key))
        assertNull(AgyKeyMode.hint("short"))
    }

    @Test fun `key errors are typed from agy's words`() {
        fun c(s: String, timedOut: Boolean = false) = AgyKeyMode.classify(s, timedOut)
        assertEquals(AgyKeyMode.KeyError.INVALID_KEY, c("""AGY_ERROR: {"status":"INVALID_ARGUMENT","code":400,"message":"API key not valid. Please pass a valid API key."}"""))
        assertEquals(AgyKeyMode.KeyError.INVALID_KEY, c("reason: API_KEY_INVALID"))
        assertEquals(AgyKeyMode.KeyError.QUOTA, c("""AGY_ERROR: {"status":"RESOURCE_EXHAUSTED","code":429}"""))
        assertEquals(AgyKeyMode.KeyError.REGION, c("FAILED_PRECONDITION: User location is not supported for the API use."))
        assertEquals(AgyKeyMode.KeyError.PERMISSION, c("""AGY_ERROR: {"status":"PERMISSION_DENIED","code":403}"""))
        assertEquals(AgyKeyMode.KeyError.NETWORK, c("dial tcp: lookup generativelanguage.googleapis.com: no such host"))
        assertEquals(AgyKeyMode.KeyError.TIMEOUT, c("", timedOut = true))
        assertEquals(AgyKeyMode.KeyError.UNKNOWN, c("something odd"))
        assertTrue(AgyKeyMode.probeSucceeded(0, "ok"))
        assertFalse(AgyKeyMode.probeSucceeded(3, "ok"))
        assertFalse(AgyKeyMode.probeSucceeded(0, "AGY_ERROR: {}"))
    }

    @Test fun `the key never survives redaction, shape, env line, link and registered value`() {
        val log = "env GEMINI_API_KEY=$key\nPOST https://generativelanguage.googleapis.com/v1/models?key=$key\nraw $key end"
        val out = redactDiagnostic(log)
        assertFalse(out, key in out)
        assertFalse(out, key.drop(4) in out)
        // A key in a shape the patterns don't know is cut once the app has registered it.
        val odd = "gk_" + "x".repeat(30)
        DiagnosticSecrets.register(odd)
        try {
            assertEquals("agy said … twice …", redactDiagnostic("agy said $odd twice $odd"))
        } finally {
            DiagnosticSecrets.forget(odd)
        }
        // Google verification links (FL5) stay whole.
        val link = "https://accounts.google.com/signin/continue?sarp=1&plt=AKgnsbt"
        assertTrue(redactDiagnostic("open $link").contains(link))
    }
}
