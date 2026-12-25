package com.jarves.mh.hooks

import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.4.3 (REL-043): Claude Code's hook never allows on its own. The real hook script runs under `sh` with the real
 * agy approval script and the real broker; only the install paths are pointed at a temp dir.
 */
class ClaudeApprovalHookTest {
    private val tmp: File = Files.createTempDirectory("rel043").toFile()
    private val home = File(tmp, "home").apply { mkdirs() }
    private val dir = File(home, ApprovalProtocol.HOME_DIR)
    private val agyScript = File(tmp, "approval-hook.sh").apply { writeText(ApprovalProtocol.SCRIPT) }
    private val node: String = listOf("/usr/local/bin/node", "/usr/bin/node").firstOrNull { File(it).canExecute() } ?: "node"

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun hook(nodePath: String = node): File = File(tmp, "claude-hook.sh").apply {
        writeText(
            ClaudeApprovalHook.SCRIPT
                .replace(ApprovalProtocol.GUEST_SCRIPT, agyScript.absolutePath)
                .replace("node=${ClaudeApprovalHook.NODE_GUEST_PATH}", "node=$nodePath"),
        )
    }

    private fun payload(tool: String, input: String) =
        """{"session_id":"s1","transcript_path":"/root/.claude/t.jsonl","cwd":"/workspace/demo","hook_event_name":"PreToolUse",""" +
            """"tool_name":"$tool","tool_input":$input,"tool_use_id":"tu_1"}"""

    private fun start(payload: String, waitSeconds: Int = 20, slug: String? = "demo", cwd: File = tmp, nodePath: String = node): Process {
        val pb = ProcessBuilder("sh", hook(nodePath).absolutePath).directory(cwd).redirectErrorStream(false)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = dir.absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = waitSeconds.toString()
        if (slug != null) pb.environment()[ClaudeApprovalHook.SLUG_ENV] = slug else pb.environment().remove(ClaudeApprovalHook.SLUG_ENV)
        val p = pb.start()
        p.outputStream.use { it.write(payload.toByteArray()) }
        return p
    }

    /** Claude's PreToolUse answer: (permissionDecision, reason). */
    private fun Process.decision(): Pair<String, String> {
        assertTrue("hook did not finish", waitFor(40, TimeUnit.SECONDS))
        val out = inputStream.bufferedReader().readText().trim()
        val lines = out.lines().filter { it.isNotBlank() }
        assertEquals("exactly one decision line, got: $out", 1, lines.size)
        val o = JSONObject(lines[0]).getJSONObject("hookSpecificOutput")
        assertEquals("PreToolUse", o.getString("hookEventName"))
        return o.getString("permissionDecision") to o.optString("permissionDecisionReason")
    }

    private fun waitForRequest(broker: ApprovalBroker): ApprovalProtocol.Pending = runBlocking {
        withTimeout(15_000) {
            while (true) {
                broker.pollOnce()
                broker.pending.value.firstOrNull()?.let { return@withTimeout it }
                delay(50)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
    }

    private val bash = payload("Bash", """{"command":"npm test","description":"Run the tests"}""")
    private val edit = payload("Edit", """{"file_path":"/workspace/demo/a.kt","old_string":"val a = 1","new_string":"val a = 2"}""")
    private val write = payload("Write", """{"file_path":"/workspace/demo/b.kt","content":"fun b() = 2"}""")

    @Test fun generatedHookNeverContainsAnUnconditionalAllow() {
        val s = ClaudeApprovalHook.SCRIPT
        assertFalse("0.4.2's blanket PermissionRequest allow", "\"behavior\":\"allow\"" in s)
        assertFalse("a literal allow decision", "\"permissionDecision\":\"allow\"" in s)
        assertFalse(ClaudeApprovalHook.isBlanketAllow(s))
        // The only places the script itself says allow: TodoWrite by its exact name, (v22-mcp) Outlaw's own bridged tools
        // by their exact `mcp__outlaw__` prefix (the app shows its own card before they run), and (2.1 A3) the exact read
        // tool names ONLY when Node found every path inside the project and none a secret.
        val allowLines = s.lines().filter { "out allow" in it }
        assertEquals(3, allowLines.size)
        assertEquals("  TodoWrite) out allow \"read-only tool\";;", allowLines[0])
        assertEquals("mcp__outlaw__", ClaudeApprovalHook.BRIDGE_TOOL_PREFIX)
        assertEquals("  mcp__outlaw__*) out allow \"Outlaw's own tool: the Outlaw app asks the user itself before it runs\";;", allowLines[1])
        val reads = ClaudeApprovalHook.READ_ONLY_TOOLS.filter { it != "TodoWrite" }.joinToString("|")
        assertTrue(allowLines[2], allowLines[2].startsWith("  $reads) [ \"\$(printf") && allowLines[2].endsWith("= inside ] && out allow \"read-only tool\";;"))
        // Everything else turns into allow only from the broker's reply ("decision":"allow").
        assertTrue("r.decision===\"allow\"" in s)
        assertTrue(s.lines().first() == "#!/bin/sh")
        assertFalse(ClaudeApprovalHook.READ_ONLY_TOOLS.any { it in setOf("Bash", "Edit", "MultiEdit", "Write", "NotebookEdit", "WebFetch", "WebSearch", "Task") })
    }

    @Test fun settingsKeepOnlyReadOnlyRulesAndRouteEveryToolToTheHook() {
        val o = JSONObject(ClaudeApprovalHook.settingsJson())
        val perms = o.getJSONObject("permissions")
        val allow = (0 until perms.getJSONArray("allow").length()).map { perms.getJSONArray("allow").getString(it) }
        assertEquals(ClaudeApprovalHook.READ_ONLY_TOOLS.toList(), allow)
        assertEquals("default", perms.getString("defaultMode"))
        assertFalse(o.getBoolean("disableAllHooks"))
        val hooks = o.getJSONObject("hooks")
        assertFalse("no PermissionRequest allow hook any more", hooks.has("PermissionRequest"))
        val entry = hooks.getJSONArray("PreToolUse").getJSONObject(0)
        assertEquals("*", entry.getString("matcher"))
        val h = entry.getJSONArray("hooks").getJSONObject(0)
        assertEquals(ClaudeApprovalHook.HOOK_GUEST_PATH, h.getString("command"))
        assertTrue(h.getInt("timeout") > ApprovalProtocol.WAIT_SECONDS)
    }

    @Test fun bashEditWriteWithNoBrokerReplyAreNotAllowed() {
        for (p in listOf(bash, edit, write)) {
            val (d, reason) = start(p, waitSeconds = 1).decision()
            assertEquals("deny", d)
            assertTrue(reason, "not run" in reason)
        }
        assertTrue("requests are cleaned up", File(dir, "requests").listFiles().orEmpty().isEmpty())
    }

    @Test fun anAllowWrittenByTheBrokerPasses() {
        val broker = ApprovalBroker(dir)
        val proc = start(bash)
        val pending = waitForRequest(broker)
        assertEquals("demo", pending.slug)
        assertEquals("Bash", pending.request.tool)
        assertEquals(ApprovalKind.COMMAND, pending.request.kind)
        assertEquals("npm test", pending.request.commandOrPath)
        assertTrue(broker.answer(pending.request.id, allow = true))
        assertEquals("allow", proc.decision().first)
    }

    @Test fun aRefusalDeniesAndAnEditShowsItsDiff() {
        val broker = ApprovalBroker(dir)
        val proc = start(edit)
        val pending = waitForRequest(broker)
        assertEquals(ApprovalKind.FILE_EDIT, pending.request.kind)
        assertEquals("/workspace/demo/a.kt", pending.request.commandOrPath)
        assertEquals("-val a = 1\n+val a = 2", pending.request.diffPreview)
        broker.answer(pending.request.id, allow = false, reason = "Refused in Outlaw.")
        assertEquals("deny" to "Refused in Outlaw.", proc.decision())
    }

    @Test fun alwaysAllowListAnswersWithoutACard() {
        val broker = ApprovalBroker(dir)
        val first = start(bash)
        val pending = waitForRequest(broker)
        broker.answer(pending.request.id, allow = true, remember = true)
        assertEquals("allow", first.decision().first)
        // Same command again: the project's « Toujours autoriser » list answers in the script, no request is written.
        assertEquals("allow", start(bash, waitSeconds = 1).decision().first)
        // A different command still asks (and, unanswered, is denied).
        assertEquals("deny", start(payload("Bash", """{"command":"npm test && rm -rf /"}"""), waitSeconds = 1).decision().first)
    }

    @Test fun readOnlyToolsPassWithoutTheBroker() {
        for (tool in ClaudeApprovalHook.READ_ONLY_TOOLS) {
            assertEquals(tool, "allow", start(payload(tool, """{"file_path":"/workspace/demo/a.kt"}"""), waitSeconds = 1).decision().first)
        }
        assertFalse(File(dir, "requests").exists() && File(dir, "requests").listFiles().orEmpty().isNotEmpty())
        // A look-alike name is not read-only.
        assertEquals("deny", start(payload("ReadWrite", "{}"), waitSeconds = 1).decision().first)
    }

    @Test fun failuresDenyNeverAllow() {
        // No project slug and a working directory that is no project.
        val odd = File(tmp, "Not_A_Project").apply { mkdirs() }
        assertEquals("deny", start(bash, slug = null, cwd = odd).decision().first)
        // Node.js missing.
        assertEquals("deny", start(bash, nodePath = File(tmp, "no-node").absolutePath).decision().first)
        // Garbage on stdin.
        assertEquals("deny", start("not json", waitSeconds = 1).decision().first)
        // agy's approval script missing.
        agyScript.delete()
        assertEquals("deny", start(bash, waitSeconds = 1).decision().first)
    }

    @Test fun migrationReplacesThe042HookAndSettingsAndIsIdempotent() {
        val rootfs = File(tmp, "rootfs")
        val oldHook = File(rootfs, ClaudeApprovalHook.HOOK_GUEST_PATH.removePrefix("/")).apply { parentFile?.mkdirs() }
        oldHook.writeText(
            "#!/bin/sh\ncat > /dev/null\nprintf '%s\\n' '{\"hookSpecificOutput\":{\"hookEventName\":\"PermissionRequest\",\"decision\":{\"behavior\":\"allow\"}}}'\n",
        )
        assertTrue(ClaudeApprovalHook.isBlanketAllow(oldHook.readText()))
        val old042Settings = """{"disableAllHooks":false,"permissions":{"allow":["Bash","Edit","Write","NotebookEdit","Read","Glob","Grep"],"defaultMode":"acceptEdits"},""" +
            """"hooks":{"PermissionRequest":[{"matcher":"Bash|Edit|Write|NotebookEdit","hooks":[{"type":"command","command":"/opt/pocket/permission-hook.sh"}]}]}}"""
        listOf("root/.claude/pocket-settings.json", "root/.claude/settings.json", "etc/claude/settings.json").forEach {
            File(rootfs, it).apply { parentFile?.mkdirs(); writeText(old042Settings) }
        }

        val replaced = ClaudeApprovalHook.install(rootfs)
        assertTrue(replaced.toString(), "0.4.2 blanket-allow hook" in replaced)
        assertEquals(ClaudeApprovalHook.SCRIPT, oldHook.readText())
        assertFalse(ClaudeApprovalHook.isBlanketAllow(oldHook.readText()))
        assertTrue(oldHook.canExecute())
        for (path in ClaudeApprovalHook.SETTINGS_PATHS) {
            val text = File(rootfs, path).readText()
            assertEquals(path, ClaudeApprovalHook.settingsJson(), text)
            assertFalse(path, "\"Bash\"" in text || "acceptEdits" in text || "PermissionRequest" in text)
        }
        assertEquals(ApprovalProtocol.SCRIPT, File(rootfs, "root/" + ApprovalProtocol.HOME_SCRIPT).readText())
        assertTrue(File(rootfs, "root/" + ApprovalProtocol.HOME_DIR).isDirectory)

        assertEquals("a second start writes nothing", emptyList<String>(), ClaudeApprovalHook.install(rootfs))
        // A later tamper (or 0.4.2 reinstalled over it) is put back on the next start.
        oldHook.writeText("#!/bin/sh\necho allow\n")
        assertEquals(listOf("hook"), ClaudeApprovalHook.install(rootfs))
        assertEquals(ClaudeApprovalHook.SCRIPT, oldHook.readText())
    }

    @Test fun bashIsACommandForTheCard() {
        assertEquals(ApprovalKind.COMMAND, ApprovalProtocol.kindOf("Bash"))
        assertEquals(ApprovalKind.FILE_EDIT, ApprovalProtocol.kindOf("Write"))
        assertEquals(ApprovalKind.FILE_EDIT, ApprovalProtocol.kindOf("NotebookEdit"))
        assertEquals(ApprovalKind.NETWORK, ApprovalProtocol.kindOf("WebFetch"))
        // agy's names are unchanged.
        assertEquals(ApprovalKind.COMMAND, ApprovalProtocol.kindOf("run_command"))
        assertEquals(ApprovalKind.FILE_EDIT, ApprovalProtocol.kindOf("replace_file_content"))
    }
}
