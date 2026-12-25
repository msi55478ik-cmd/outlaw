package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ProjectApprovalMode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F3 (Gemini lane): a refused key ends the turn with an honest, short error — never Google's raw JSON, never a
 * hang. acp_bad_key.jsonl is a REAL capture of Gemini CLI 0.65.0 `--acp` run under Termux PRoot on the build box
 * (2026-10-27), its API stand-in answering what Google answers a bad key (400, API_KEY_INVALID). Red before the fix:
 * the turn failed with « Gemini CLI: {"error":{"code":400,… ».
 */
class GeminiSignInErrorTest {
    /** Plays the captured CLI back: each request gets the answer the real CLI gave to that method. */
    private class Replay(name: String) : AcpTransport {
        private val answers = HashMap<String, JSONObject>()
        private val out = LinkedBlockingQueue<String>()
        init {
            val lines = checkNotNull(javaClass.classLoader?.getResource("gemini/$name")) { "missing $name" }.readText().lines()
            val methodOfId = HashMap<Int, String>()
            lines.filter { it.startsWith(">> ") }.map { JSONObject(it.removePrefix(">> ")) }.filter { it.has("id") && it.has("method") }
                .forEach { methodOfId[it.getInt("id")] = it.getString("method") }
            lines.filter { it.startsWith("<< ") }.map { JSONObject(it.removePrefix("<< ")) }.filter { it.has("id") && !it.has("method") }
                .forEach { r -> methodOfId[r.getInt("id")]?.let { answers[it] = r } }
        }
        override fun writeLine(line: String) {
            val m = JSONObject(line)
            if (m.has("id") && m.has("method")) answers[m.getString("method")]?.let { out.put(JSONObject(it.toString()).put("id", m.get("id")).toString()) }
        }
        override fun readLine(): String? = out.poll(5, TimeUnit.SECONDS)
        override fun close() {}
    }

    private fun turn(): AcpTurnResult {
        val gate = AcpPermissionGate(
            Files.createTempDirectory("gem-signin").toFile(), "p", "gemini", { ProjectApprovalMode.DEMANDER }, waitMs = 50L, pollMs = 10L,
            readOnlyTools = AcpEngineGemini.READ_ONLY_TOOLS,
        )
        return runBlocking {
            AcpTurnRunner(AcpEngineGemini.GEMINI, Replay("acp_bad_key.jsonl"), gate, { ProjectApprovalMode.DEMANDER }, emit = {}).run("/workspace/p", "Dis bonjour")
        }
    }

    @Test fun `a refused key is named as such, not as Google's JSON`() {
        val r = turn()
        assertFalse(r.completed)
        assertEquals(AcpProviderError.KEY_REFUSED, r.providerError)
        val failure = r.failure.orEmpty()
        assertFalse("raw JSON reached the chat: $failure", failure.contains("{\"error\""))
        assertTrue(failure, failure.contains("API key not valid"))
    }

    @Test fun `Google's error kinds are read from the body`() {
        fun body(code: Int, status: String, reason: String?) = JSONObject().put("error", JSONObject().put("code", code).put("message", "m").put("status", status)
            .apply { reason?.let { put("details", org.json.JSONArray().put(JSONObject().put("reason", it))) } }).toString()
        assertEquals(AcpProviderError.KEY_REFUSED, AcpProviderError.classify(body(400, "INVALID_ARGUMENT", "API_KEY_INVALID")))
        // Critic S2: a 403 that does not name the key (API switched off in its project) keeps Google's own sentence.
        assertEquals(AcpProviderError.KEY_REFUSED, AcpProviderError.classify(body(403, "PERMISSION_DENIED", "API_KEY_SERVICE_BLOCKED")))
        assertEquals(null, AcpProviderError.classify(body(403, "PERMISSION_DENIED", null)))
        assertEquals(AcpProviderError.QUOTA, AcpProviderError.classify(body(429, "RESOURCE_EXHAUSTED", null)))
        assertEquals(null, AcpProviderError.classify("plain words"))
        assertEquals("m", AcpProviderError.message(body(400, "INVALID_ARGUMENT", null)))
    }

    @Test fun `the chat says it in the person's language, in 7 locales`() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val bridge = File(main, "java/com/jarves/mh/runtime/AcpRuntimeBridge.kt").readText()
        // Critic S5: the mapping itself is behaviour-tested in GeminiTurnTextsTest; here, that the bridge goes through it.
        assertTrue(bridge.contains("AcpTurnTexts.providerErrorRes(result.providerError)"))
        for (dir in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val xml = File(main, "res/$dir/strings_f3.xml").readText()
            assertTrue(dir, xml.contains("name=\"f3_acp_key_refused\"") && xml.contains("name=\"f3_acp_quota\""))
        }
    }
}
