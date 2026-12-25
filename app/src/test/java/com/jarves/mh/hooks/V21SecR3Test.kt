package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 2.1 security lane, gauntlet round 3 (read-only critic): M1 — with « Mode strict » OFF (the hook's fast path ON, Guest's
 * setting) Claude Code's Grep and Gemini's searches were fast-allowed without the secret walk; M2 — GNU grep accepts
 * abbreviated long options (`--rec`, `--dir=recurse`); M3 — the walk called trees clean it never looked at (a pruned
 * start folder, depth past the limit, a failed find); S1 — Outlaw's own `.outlaw/` / `.claude/` folders must not make
 * every search ask; S2 — a deep non-build tree must not block builds; S3 — a link to a secret below a searched folder.
 * Every hook case runs with the fast path ON and OFF.
 */
class V21SecR3Test {
    private val tmp: File = Files.createTempDirectory("v21secr3").toFile()
    @After fun tearDown() { tmp.walkBottomUp().forEach { it.setReadable(true); it.setExecutable(true) }; tmp.deleteRecursively() }

    private val ws = File(tmp, "workspace").apply { File(this, "demo/src").mkdirs() }
    private val demo = File(ws, "demo")
    private fun q(f: File) = JSONObject.quote(f.absolutePath)

    private fun agy(fast: Boolean, tool: String, argsJson: String): String {
        File(demo, "src/a.kt").writeText("x")
        val script = File(tmp, "hook-$fast.sh").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(tmp, "approvals-sh").absolutePath
        val p = pb.start()
        p.outputStream.use { it.write("{\"toolCall\":{\"name\":\"$tool\",\"args\":$argsJson}}".toByteArray()) }
        assertTrue(p.waitFor(30, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim()).getString("decision")
    }

    private val node: String = listOf("/usr/local/bin/node", "/usr/bin/node").firstOrNull { File(it).canExecute() } ?: "node"

    /** Claude Code's hook, forwarding to agy's script exactly as the app installs it (fast path ON or OFF). */
    private fun claude(fast: Boolean, tool: String, input: JSONObject): String {
        val home = File(tmp, "chome").apply { mkdirs() }
        val agyScript = File(tmp, "approval-hook-$fast.sh").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
        val hook = File(tmp, "claude-hook-$fast.sh").apply {
            writeText(ClaudeApprovalHook.SCRIPT.replace(ApprovalProtocol.GUEST_SCRIPT, agyScript.absolutePath).replace("node=${ClaudeApprovalHook.NODE_GUEST_PATH}", "node=$node"))
        }
        val pb = ProcessBuilder("sh", hook.absolutePath).directory(demo)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(home, "approvals").absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = "1"
        pb.environment()["OUTLAW_WS_ROOT"] = ws.absolutePath
        pb.environment()[ClaudeApprovalHook.SLUG_ENV] = "demo"
        val p = pb.start()
        p.outputStream.use { it.write(JSONObject().put("tool_name", tool).put("tool_input", input).put("cwd", demo.path).toString().toByteArray()) }
        assertTrue(p.waitFor(40, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim().lines().last()).getJSONObject("hookSpecificOutput").getString("permissionDecision")
    }

    private val both = listOf(true, false)

    @Test fun m1_withTheFastPathOn_everySearchToolStillWalks() {
        File(demo, ".env").writeText("API_KEY=sk-live-123")
        both.forEach { fast ->
            assertEquals("Grep path, fast=$fast", "deny", agy(fast, "Grep", """{"pattern":"KEY","path":${q(demo)},"cwd":${q(demo)}}"""))
            assertEquals("Grep cwd only, fast=$fast", "deny", agy(fast, "Grep", """{"pattern":"KEY","cwd":${q(demo)}}"""))
            assertEquals("search_file_content, fast=$fast", "deny", agy(fast, "search_file_content", """{"pattern":"KEY","path":${q(demo)}}"""))
            assertEquals("read_many_files, fast=$fast", "deny", agy(fast, "read_many_files", """{"paths":[${q(demo)}]}"""))
            assertEquals("grep_search, fast=$fast", "deny", agy(fast, "grep_search", """{"Query":"KEY","SearchPath":${q(demo)}}"""))
            assertEquals("Claude Grep, fast=$fast", "deny", claude(fast, "Grep", JSONObject().put("pattern", "KEY").put("path", demo.path)))
            assertEquals("Claude Grep no path, fast=$fast", "deny", claude(fast, "Grep", JSONObject().put("pattern", "KEY")))
            // A clean folder still passes: on the fast path in agy's script, and in Claude Code's own check either way.
            if (fast) assertEquals("a clean folder still passes", "allow", agy(true, "Grep", """{"pattern":"KEY","path":${q(File(demo, "src"))}}"""))
            assertEquals("allow", claude(fast, "Grep", JSONObject().put("pattern", "KEY").put("path", File(demo, "src").path)))
            assertEquals("a file read still passes, fast=$fast", "allow", claude(fast, "Read", JSONObject().put("file_path", File(demo, "src/a.kt").path)))
        }
    }

    // ---------------- M2 ----------------

    private val r: (String) -> File? = { p ->
        val parts = p.removePrefix("/").split('/')
        if (parts.size < 2 || parts[0] != "workspace") null else File(File(tmp, "host-${parts[1]}"), parts.drop(2).joinToString("/"))
    }
    private fun cmd(c: String) =
        JSONObject().put("toolCall", JSONObject().put("name", "run_command").put("args", JSONObject().put("CommandLine", c).put("Cwd", "/workspace/demo"))).toString()

    @Test fun m2_abbreviatedGrepLongOptionsAsk() {
        File(tmp, "host-demo/src").mkdirs(); File(tmp, "host-demo/.env").writeText("K=1"); File(tmp, "host-demo/src/a.kt").writeText("x")
        listOf(
            "grep --rec KEY .", "grep --recur KEY .", "grep --recursiv KEY .", "grep --dir=recurse KEY .", "grep --di=recurse KEY .",
            "grep --direc=recurse KEY .", "grep --deref KEY .", "grep --dereference KEY .", "grep --dereference-rec KEY .", "grep --include=*.kt KEY .",
        ).forEach { c -> assertNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", r) { true }) }
        listOf("grep --line-number KEY src/a.kt", "grep --ignore-case --count KEY src/a.kt", "grep -n KEY src/a.kt")
            .forEach { c -> assertNotNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", r) { true }) }
    }

    // ---------------- M3, S3 ----------------

    @Test fun m3_theWalkNeverCallsCleanATreeItDidNotSee() {
        File(demo, "build/intermediates").mkdirs(); File(demo, "build/intermediates/prod.env").writeText("K=1")
        var deep = File(demo, "deep"); repeat(14) { deep = File(deep, "d$it") }; deep.mkdirs(); File(deep, ".env").writeText("K=1")
        File(demo, "links").mkdirs(); File(tmp, "outside.env").writeText("K=1")
        Files.createSymbolicLink(File(demo, "links/notsecret").toPath(), File("../../../outside.env").toPath())
        both.forEach { fast ->
            assertEquals("a pruned start folder, fast=$fast", "deny", agy(fast, "grep_search", """{"Query":"K","SearchPath":${q(File(demo, "build"))}}"""))
            assertEquals("too deep is cannot-tell, fast=$fast", "deny", agy(fast, "grep_search", """{"Query":"K","SearchPath":${q(File(demo, "deep"))}}"""))
            assertEquals("a link to a secret, fast=$fast", "deny", agy(fast, "grep_search", """{"Query":"K","SearchPath":${q(File(demo, "links"))}}"""))
            assertEquals("Claude, too deep, fast=$fast", "deny", claude(fast, "Grep", JSONObject().put("pattern", "K").put("path", File(demo, "deep").path)))
            assertEquals("Claude, pruned start, fast=$fast", "deny", claude(fast, "Grep", JSONObject().put("pattern", "K").put("path", File(demo, "build").path)))
        }
    }

    @Test fun m3c_anUnreadableSubFolderIsCannotTell() {
        assumeTrue("needs a non-root user", System.getProperty("user.name") != "root")
        val locked = File(demo, "locked").apply { mkdirs() }
        File(locked, "x.txt").writeText("x")
        assumeTrue(locked.setReadable(false, false) && locked.setExecutable(false, false))
        both.forEach { fast -> assertEquals("fast=$fast", "deny", agy(fast, "grep_search", """{"Query":"K","SearchPath":${q(demo)}}""")) }
    }

    // ---------------- S1 (critic R3): Outlaw's own folders ----------------

    @Test fun s1_outlawsOwnProjectFoldersDoNotMakeEverySearchAsk() {
        File(demo, ".outlaw/rules").mkdirs(); File(demo, ".outlaw/rules/x.md").writeText("rule")
        File(demo, ".claude/skills").mkdirs(); File(demo, ".claude/skills/s.md").writeText("skill")
        File(demo, "src/id_mapper.kt").writeText("x")
        both.forEach { fast ->
            assertEquals("fast=$fast", "allow", agy(fast, "codebase_search", """{"Query":"x"}"""))
            assertEquals("fast=$fast", "allow", claude(fast, "Grep", JSONObject().put("pattern", "x")))
        }
        File(demo, ".claude/.credentials.json").writeText("{}")
        both.forEach { fast ->
            assertEquals("a real credential file below still asks, fast=$fast", "deny", agy(fast, "codebase_search", """{"Query":"x"}"""))
            assertEquals("fast=$fast", "deny", claude(fast, "Grep", JSONObject().put("pattern", "x")))
        }
    }

    // ---------------- S2 (critic R3): BuildFileGuard ----------------

    @Test fun s2_aDeepNonBuildTreeDoesNotBlockBuilds() {
        val proj = File(tmp, "proj").apply { mkdirs() }
        File(proj, "build.gradle").writeText("plugins {}")
        var deep = File(proj, "docs"); repeat(30) { deep = File(deep, "d$it") }; deep.mkdirs(); File(deep, "x.md").writeText("x")
        assertNotNull(BuildFileGuard.fingerprint(proj))
    }
}
