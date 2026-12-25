package com.jarves.mh.cloud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** v22-ag « Ordinateur cloud »: the Gemini API Antigravity agent client, against a fake server. */
class AgyCloudClientTest {
    @get:Rule val tmp = TemporaryFolder()

    private val KEY = "AIzaTESTKEY0123456789abcdefghijklmn"

    /** Answers recorded by the real API on 2026-10-26 (shapes cut down). */
    private val RUN = """{"id":"v1_abc","status":"completed","usage":{"total_tokens":23080},"environment_id":"426de79f9c66",
        "steps":[{"type":"code_execution_call","arguments":{"language":"bash","code":"uname -a"}},
        {"type":"code_execution_result","result":"Linux"},{"type":"model_output","content":[{"type":"text","text":"Linux 4.19 gVisor"}]}],
        "object":"interaction","environment":"remote","agent":"antigravity-preview-09-2026"}"""

    class Call(val method: String, val url: String, val headers: Map<String, String>, val body: String?)

    inner class Fake(val answers: MutableList<Pair<Int, String>>) : CloudTransport {
        val calls = ArrayList<Call>()
        var fail: IOException? = null
        override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse {
            fail?.let { throw it }
            calls += Call(method, url, headers, body?.toString(Charsets.UTF_8))
            val (c, b) = answers.removeAt(0)
            return CloudResponse(c) { b.byteInputStream() }
        }
        override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean): CloudResponse {
            calls += Call("PUT", url, headers, "<${file.length()} bytes>")
            val (c, b) = answers.removeAt(0)
            return CloudResponse(c) { b.byteInputStream() }
        }
    }

    private fun client(f: Fake, key: String? = KEY) = AgyCloudClient({ key }, f)

    @Test fun runPostsTheManagedAgentWithAFreshVmAndABudget() {
        val f = Fake(mutableListOf(200 to RUN))
        val r = client(f).run("hello", null, 300_000L)
        val c = f.calls.single()
        assertEquals("POST", c.method)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/interactions", c.url)
        assertEquals(KEY, c.headers["x-goog-api-key"])
        val b = JSONObject(c.body!!)
        assertEquals("antigravity-preview-09-2026", b.getString("agent"))
        assertEquals("remote", b.getString("environment"))
        assertEquals(300_000L, b.getJSONObject("agent_config").getLong("max_total_tokens"))
        assertEquals("antigravity", b.getJSONObject("agent_config").getString("type"))
        assertFalse(b.has("background"))
        assertEquals("426de79f9c66", r.environmentId)
        assertEquals("Linux 4.19 gVisor", r.text)
        assertEquals(listOf("uname -a"), r.commands)
        assertEquals(23080L, r.totalTokens)
        assertTrue(r.ok && r.done)
        assertFalse(KEY in c.url)
    }

    @Test fun reuseAndBackgroundAskForStore() {
        val f = Fake(mutableListOf(200 to """{"id":"v1_x","status":"in_progress","environment_id":"env1"}"""))
        val r = client(f).run("go", "env1", 50L, background = true)
        val b = JSONObject(f.calls.single().body!!)
        assertEquals("env1", b.getString("environment"))
        assertTrue(b.getBoolean("background") && b.getBoolean("store"))
        assertEquals(10_000L, b.getJSONObject("agent_config").getLong("max_total_tokens")) // floor
        assertFalse(r.done)
    }

    @Test fun noKeyNeverTouchesTheNetwork() {
        val f = Fake(mutableListOf())
        val e = assertThrows(CloudException::class.java) { client(f, key = "  ").run("x", null, 100_000L) }
        assertEquals(CloudError.NO_KEY, e.error)
        assertTrue(f.calls.isEmpty())
    }

    @Test fun errorsAreNamedAndTheKeyIsScrubbed() {
        fun err(code: Int, body: String, env: Boolean = false): CloudException {
            val f = Fake(mutableListOf(code to body))
            return assertThrows(CloudException::class.java) {
                if (env) client(f).files("env1") else client(f).run("x", null, 100_000L)
            }
        }
        assertEquals(CloudError.BAD_KEY, err(400, """{"error":{"message":"API key not valid. key=$KEY"}}""").error)
        assertFalse(KEY in err(400, """{"error":{"message":"API key not valid. key=$KEY"}}""").detail)
        assertEquals(CloudError.QUOTA, err(429, """{"error":{"status":"RESOURCE_EXHAUSTED"}}""").error)
        // A 404 on a file path is the file, never « the VM is gone » (the VM id must not be forgotten on a guess).
        assertEquals(CloudError.NOT_FOUND, err(404, """{"error":{"message":"Requested entity was not found."}}""", env = true).error)
        assertEquals(CloudError.API_CHANGED, err(404, "{}").error)
        assertEquals(CloudError.API_CHANGED, err(400, """{"error":{"message":"Invalid value at 'agent'"}}""").error)
        assertEquals(CloudError.SERVER, err(503, "unavailable").error)
        val f = Fake(mutableListOf()).apply { fail = IOException("timeout") }
        assertEquals(CloudError.NETWORK, assertThrows(CloudException::class.java) { client(f).run("x", null, 1L) }.error)
    }

    @Test fun anExpiredVmReadsAsGoneNotAsAnError() {
        val f = Fake(mutableListOf(404 to """{"error":{"message":"Requested entity was not found.","code":"not_found"}}"""))
        assertNull(client(f).environment("426de79f9c66"))
        val g = Fake(mutableListOf(200 to """{"id":"e","status":"active","last_accessed":"2026-10-26T12:56:57Z","file_count":"4","size_bytes":"32"}"""))
        val env = client(g).environment("e")!!
        assertEquals(CloudVmState.ACTIVE, env.state)
        assertEquals(4L, env.fileCount)
        assertEquals(CloudVmState.SLEEPING, env.copy(status = "idle").state)
    }

    @Test fun filesListDownloadAndUploadUseTheDocumentedPaths() {
        val list = """{"files":[{"name":"workspace","path":"workspace","type":"DIRECTORY"},
            {"name":"hello.txt","path":"workspace/hello.txt","type":"FILE","size_bytes":"10"}]}"""
        val f = Fake(mutableListOf(200 to list, 200 to "outlaw ok\n", 200 to """{"files":[]}""", 200 to "{}"))
        val c = client(f)
        val files = c.files("env1")
        assertEquals(listOf(CloudFile("workspace", true, 0), CloudFile("workspace/hello.txt", false, 10)), files)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/environments/env1/files?recursive=true", f.calls[0].url)
        val dest = File(tmp.root, "cloud/hello.txt")
        assertEquals(10L, c.download("env1", "workspace/hello.txt", dest))
        assertEquals("outlaw ok\n", dest.readText())
        assertEquals("https://generativelanguage.googleapis.com/v1beta/environments/env1/files/workspace/hello.txt?alt=media", f.calls[1].url)
        val up = tmp.newFile("a b.txt").apply { writeText("bonjour") }
        c.upload("env1", "workspace/a b.txt", up)
        assertEquals("https://generativelanguage.googleapis.com/upload/v1beta/environments/env1/files/workspace/a%20b.txt?overwrite=true", f.calls[2].url)
        c.upload("env1", "workspace/project/", up, extract = true)
        assertEquals("https://generativelanguage.googleapis.com/upload/v1beta/environments/env1/files/workspace/project/?extract=true&overwrite=true", f.calls[3].url)
        assertEquals("application/x-tar", f.calls[3].headers["Content-Type"])
    }

    @Test fun aDownloadPastTheCapIsRefusedAndLeavesNothing() {
        val f = Fake(mutableListOf(200 to "x".repeat(100)))
        val dest = File(tmp.root, "cloud/big.bin")
        val e = assertThrows(CloudException::class.java) { client(f).download("env1", "big.bin", dest, maxBytes = 10) }
        assertEquals(CloudError.TOO_BIG, e.error)
        assertFalse(dest.exists())
        assertTrue(dest.parentFile!!.listFiles()!!.isEmpty())
    }

    @Test fun pathsCannotEscape() {
        listOf("../etc/passwd", "workspace/../../x", "", "a/./b", "a\u0000b").forEach { p ->
            assertThrows(p, IllegalArgumentException::class.java) { CloudPaths.remote(p) }
        }
        assertThrows(IllegalArgumentException::class.java) { client(Fake(mutableListOf())).files("../x") }
        val root = tmp.newFolder("proj")
        assertEquals(File(root, "cloud/app-debug.apk").canonicalFile, CloudPaths.localTarget(root, "workspace/project/build/app-debug.apk", false))
        assertEquals(File(root, "cloud/bashrc").canonicalFile, CloudPaths.localTarget(root, "/root/.bashrc", false))
        assertEquals(File(root, "cloud/renders.tar").canonicalFile, CloudPaths.localTarget(root, "workspace/renders/", true))
    }

    @Test fun deleteIgnoresAnAlreadyGoneVm() {
        val f = Fake(mutableListOf(404 to """{"error":{"message":"Requested entity was not found.","code":"not_found"}}"""))
        client(f).delete("env1")
        assertEquals("DELETE", f.calls.single().method)
    }

    @Test fun aBare404OnTheVmIsNotReadAsExpired() {
        val f = Fake(mutableListOf(404 to "<html>gone</html>"))
        val e = assertThrows(CloudException::class.java) { client(f).environment("env1") }
        assertEquals(CloudError.API_CHANGED, e.error)
    }
}
