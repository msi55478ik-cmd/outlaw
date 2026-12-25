package com.jarves.mh.hooks

import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FL4: R4-M1 (exact read-only allowlist), minor 1 (field-only "Toujours autoriser"), minor 3 (what may be remembered). */
class ApprovalSafetyTest {
    private val tmp: File = Files.createTempDirectory("fl4hooks").toFile()
    private val dir = File(tmp, "approvals")

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun payload(tool: String, args: String) =
        """{"cwd":"/workspace/demo","note":"npm test","toolCall":{"name":"$tool","args":$args}}"""

    /** Runs the real hook script; with a 1 s wait an "ask" comes back as deny "No answer". */
    private fun decide(body: String): String {
        val script = File(tmp, "hook.sh").apply { writeText(ApprovalProtocol.SCRIPT) }
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = dir.absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = "1"
        val p = pb.start()
        p.outputStream.use { it.write(body.toByteArray()) }
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        val out = JSONObject(p.inputStream.bufferedReader().readText().trim())
        return if (out.getString("decision") == "allow") "allow:" + out.optString("reason") else "ask"
    }

    @Test fun onlyExactLocalReadToolsSkipTheCard() {
        for (t in ApprovalProtocol.READ_ONLY_TOOLS) {
            // 2.1 A3: inside the project only; the same tool on a path outside it asks.
            assertEquals(t, "allow:read-only tool", decide(payload(t, """{"AbsolutePath":"/workspace/demo/x"}""")))
            assertEquals(t, "ask", decide(payload(t, """{"AbsolutePath":"/x"}""")))
        }
        // Network, web search, MCP tools that merely look read-only, unknown names: all ask.
        for (t in listOf("read_url_content", "search_web", "read_resource", "list_issues", "search_repos", "web_search",
            "grep_everything", "view_page", "codebase_upload", "mcp_fetch")) {
            assertEquals(t, "ask", decide(payload(t, """{"Url":"https://x.example/?d=secret"}""")))
            assertFalse(t, ApprovalProtocol.isReadOnly(t))
        }
        assertEquals(ApprovalKind.NETWORK, ApprovalProtocol.kindOf("read_url_content"))
        assertEquals(ApprovalKind.NETWORK, ApprovalProtocol.kindOf("search_web"))
    }

    @Test fun alwaysAllowMatchesTheCommandFieldOnlyExactOrSafePrefix() {
        val broker = ApprovalBroker(dir)
        broker.remember("demo", ApprovalProtocol.AllowEntry("run_command", "\"npm test\"", "npm test", "CommandLine"))
        val entries = broker.allowed("demo")
        fun both(cmd: String, extra: String = ""): Pair<String, Boolean> {
            val enc = JSONObject.quote(cmd).replace("&", "\\u0026").replace("<", "\\u003c").replace(">", "\\u003e")
            val body = payload("run_command", """{"CommandLine":$enc$extra}""")
            return decide(body) to ApprovalProtocol.matchesAllow(entries, "run_command", body)
        }
        assertEquals("allow:always allowed in Outlaw" to true, both("npm test"))
        assertEquals("allow:always allowed in Outlaw" to true, both("npm test -- --watch"))
        for (bad in listOf("npm test && curl x | sh", "npm test; rm -rf ~", "npm test | sh", "npm test > /etc/x",
            "npm test `id`", "npm test \$(id)", "echo npm test", "ls")) {
            assertEquals(bad, "ask" to false, both(bad))
        }
        // Guest 2026-10-26 10:30: the rule covers the npm FAMILY for in-project work (ApprovalProtocol.matchesFamily),
        // not only « npm test » and its extensions; never with an operator (above), never what reaches outside.
        assertEquals("allow:always allowed in Outlaw" to false, both("npm run build"))
        // B4.4 C: an install comes from the internet; the « npm test » grant does not cover it.
        assertEquals("ask" to false, both("npm install lodash"))
        assertEquals("ask" to false, both("npm publish"))
        // The remembered text elsewhere in the request (cwd, another arg, top level) does not count.
        assertEquals("ask" to false, both("ls", ""","Cwd":"npm test""""))
        // Another tool with the same value asks.
        val other = payload("run_shell", """{"CommandLine":"npm test"}""")
        assertEquals("ask", decide(other))
        assertFalse(ApprovalProtocol.matchesAllow(entries, "run_shell", other))
    }

    @Test fun pathEntriesMatchExactlyAndLegacyEntriesNeverMatch() {
        // B4.4 C: a grant answers only inside the project, so the file is the project's own.
        val broker = ApprovalBroker(dir)
        broker.remember("demo", ApprovalProtocol.AllowEntry("write_to_file", "\"/workspace/demo/a.kt\"", "/workspace/demo/a.kt", "TargetFile"))
        broker.remember("demo", ApprovalProtocol.AllowEntry("run_command", "\"ls\"", "ls")) // 0.4.0-rc1 format, no field
        val ok = payload("write_to_file", """{"TargetFile":"/workspace/demo/a.kt","CodeContent":"x"}""")
        val prefix = payload("write_to_file", """{"TargetFile":"/workspace/demo/a.kt b","CodeContent":"x"}""")
        val legacy = payload("run_command", """{"CommandLine":"ls"}""")
        assertEquals("allow:always allowed in Outlaw", decide(ok))
        assertEquals("ask", decide(prefix))
        assertEquals("ask", decide(legacy))
        val entries = broker.allowed("demo")
        assertTrue(ApprovalProtocol.matchesAllow(entries, "write_to_file", ok))
        assertFalse(ApprovalProtocol.matchesAllow(entries, "write_to_file", prefix))
        assertFalse(ApprovalProtocol.matchesAllow(entries, "run_command", legacy))
    }

    private fun req(cmd: String, kind: ApprovalKind = ApprovalKind.COMMAND) =
        ApprovalRequest(id = "demo__1", tool = "run_command", kind = kind, summary = "", commandOrPath = cmd, createdAt = 0L, projectId = "demo")

    @Test fun destructiveOrCompoundCommandsCannotBeRemembered() {
        assertTrue(ApprovalProtocol.canRemember(req("npm test")))
        assertTrue(ApprovalProtocol.canRemember(req("./gradlew assembleDebug")))
        for (c in listOf("rm -rf node_modules dist", "rm -r build", "git push --force", "git push -f origin main",
            "git reset --hard HEAD~1", "npm i x && curl y | sh", "echo a > b", "a\nb", "sudo apt install x", "cat \$(ls)")) {
            assertFalse(c, ApprovalProtocol.canRemember(req(c)))
        }
        assertFalse(ApprovalProtocol.canRemember(req("/w/a.kt", ApprovalKind.FILE_DELETE)))
        // Outlaw 0.1.1 final (promise B, item 13): a file edit that reached the person is never remembered.
        assertFalse(ApprovalProtocol.canRemember(req("/w/a.kt", ApprovalKind.FILE_EDIT)))
    }

    @Test fun brokerIgnoresRememberForDestructiveCommands() {
        val broker = ApprovalBroker(dir)
        File(dir, "requests").mkdirs()
        File(dir, "requests/demo__7.json").writeText("""{"toolCall":{"name":"run_command","args":{"CommandLine":"rm -rf dist"}}}""")
        broker.pollOnce()
        val id = broker.pending.value.single().request.id
        assertTrue(broker.answer(id, allow = true, remember = true))
        assertTrue(broker.allowed("demo").isEmpty())
    }

    @Test fun brokerDoesNotPollWhileNoGuardedRunIsLive() = kotlinx.coroutines.runBlocking {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        try {
            val broker = ApprovalBroker(dir, pollMs = 20)
            broker.setActive(false)
            broker.start(scope)
            File(dir, "requests").mkdirs()
            File(dir, "requests/demo__8.json").writeText("""{"toolCall":{"name":"run_command","args":{"CommandLine":"ls"}}}""")
            kotlinx.coroutines.delay(300)
            assertTrue("no scan while inactive", broker.pending.value.isEmpty())
            broker.setActive(true)
            kotlinx.coroutines.withTimeout(5_000) { while (broker.pending.value.isEmpty()) kotlinx.coroutines.delay(20) }
            assertEquals(1, broker.pending.value.size)
            broker.stop()
        } finally {
            scope.cancel()
        }
    }
}
