package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.2-C security, round 2, from the R10 code critic (S1-r10, N3-r10). Sec R4 S1 was closed only for the literal `cwd`
 * key: a search that names no path searches what the CLI searches (the session cwd for Claude's Grep, the project for
 * agy's codebase_search), never a folder a model-written key points at. Red on f85f8e7c: each `ask` case below was
 * allowed there (the walk only saw `src/`, the `.env` sits at the project root). Fast path ON and OFF.
 * Not verified: whether Claude Code or agy accept an unknown key in these tool inputs at all (the reachability).
 */
class V22SecR10Test {
    private val tmp: File = Files.createTempDirectory("v22secr10").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private val ws = File(tmp, "workspace").apply { File(this, "demo/src").mkdirs() }
    private val demo = File(ws, "demo")
    private val src = File(demo, "src")
    private fun q(f: File) = JSONObject.quote(f.absolutePath)

    private fun agy(fast: Boolean, tool: String, argsJson: String): String {
        File(src, "a.kt").writeText("x")
        val script = File(tmp, "hook-$fast.sh").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(tmp, "approvals-sh").absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = "1"
        val p = pb.start()
        p.outputStream.use { it.write("{\"toolCall\":{\"name\":\"$tool\",\"args\":$argsJson}}".toByteArray()) }
        assertTrue(p.waitFor(30, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim().lines().last()).getString("decision")
    }

    private val node: String = listOf("/usr/local/bin/node", "/usr/bin/node").firstOrNull { File(it).canExecute() } ?: "node"

    /** Claude Code's hook, forwarding to agy's script exactly as the app installs it. */
    private fun claude(fast: Boolean, tool: String, input: JSONObject): String {
        File(src, "a.kt").writeText("x")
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

    @Test fun claudeGrepWithNoPathSearchesTheSessionCwdWhateverKeyNamesAFolder() {
        File(demo, ".env").writeText("API_KEY=sk-live-123")
        for (fast in listOf(true, false)) for (key in listOf("Cwd", "CWD", "dir", "directory", "root")) {
            assertEquals("Claude Grep {$key: src}, fast=$fast", "deny", claude(fast, "Grep", JSONObject().put("pattern", "KEY").put(key, src.path)))
        }
        // A `path` nested in another value, or written inside the pattern, is not Grep's own `path` argument.
        for (fast in listOf(true, false)) {
            assertEquals("nested path, fast=$fast", "deny",
                claude(fast, "Grep", JSONObject().put("pattern", "KEY").put("opts", JSONObject().put("path", src.path)).put("x", src.path)))
            assertEquals("a path inside the pattern, fast=$fast", "deny",
                claude(fast, "Grep", JSONObject().put("pattern", "\"path\":\"${src.path}\"").put("dir", src.path)))
        }
        // The same key routed straight to the sh (the forwarder's request shape): the session cwd is searched too.
        for (fast in listOf(true, false)) {
            assertEquals("sh Grep {Cwd: src} with the forwarder's cwd, fast=$fast", "deny",
                agyWithSessionCwd(fast, """{"pattern":"KEY","Cwd":${q(src)}}"""))
        }
    }

    @Test fun agyGrepSearchAndCodebaseSearchIgnoreAModelCwd() {
        File(demo, ".env").writeText("API_KEY=sk-live-123")
        for (fast in listOf(true, false)) {
            assertEquals("grep_search {cwd: src}, fast=$fast", "deny", agy(fast, "grep_search", """{"Query":"KEY","cwd":${q(src)}}"""))
            assertEquals("codebase_search {cwd: src}, fast=$fast", "deny", agy(fast, "codebase_search", """{"Query":"KEY","cwd":${q(src)}}"""))
            assertEquals("codebase_search {Cwd: src}, fast=$fast", "deny", agy(fast, "codebase_search", """{"Query":"KEY","Cwd":${q(src)}}"""))
            // Added after red2 (checked by hand on f85f8e7c's generated script: allowed there): none of agy's path keys.
            assertEquals("grep_search {dir: src}, fast=$fast", "deny", agy(fast, "grep_search", """{"Query":"KEY","dir":${q(src)}}"""))
            assertEquals("codebase_search {TargetDirectories: [], Cwd: src}, fast=$fast", "deny",
                agy(fast, "codebase_search", """{"Query":"KEY","TargetDirectories":[],"Cwd":${q(src)}}"""))
        }
    }

    @Test fun aCleanProjectStillPasses() {
        for (fast in listOf(true, false)) {
            assertEquals("Claude Grep, no path, fast=$fast", "allow", claude(fast, "Grep", JSONObject().put("pattern", "KEY")))
            assertEquals("Claude Grep path src, fast=$fast", "allow", claude(fast, "Grep", JSONObject().put("pattern", "KEY").put("path", src.path)))
            assertEquals("grep_search SearchPath, fast=$fast", "allow", agy(fast, "grep_search", """{"Query":"KEY","SearchPath":${q(demo)}}"""))
            assertEquals("codebase_search, no folder, fast=$fast", "allow", agy(fast, "codebase_search", """{"Query":"KEY"}"""))
            assertEquals("codebase_search TargetDirectories src, fast=$fast", "allow",
                agy(fast, "codebase_search", """{"Query":"KEY","TargetDirectories":[${q(src)}]}"""))
        }
        // A secret elsewhere does not block a search that names a clean folder (the named folder is what is searched).
        File(demo, ".env").writeText("API_KEY=sk-live-123")
        assertEquals("allow", claude(true, "Grep", JSONObject().put("pattern", "KEY").put("path", src.path)))
        assertEquals("allow", agy(true, "codebase_search", """{"Query":"KEY","TargetDirectories":[${q(src)}]}"""))
    }

    /** N3-r10: the exact depth boundary, sh and node agreeing: an entry at depth WALK_DEPTH passes, one level deeper asks. */
    @Test fun theWalkDepthBoundaryIsExact() {
        val atLimit = File(demo, (1 until SecretPaths.WALK_DEPTH).joinToString("/") { "d$it" }).apply { mkdirs() }
        File(atLimit, "x.kt").writeText("x") // depth WALK_DEPTH below the project
        for (fast in listOf(true, false)) {
            assertEquals("agy at the limit, fast=$fast", "allow", agy(fast, "grep_search", """{"Query":"x","SearchPath":${q(demo)}}"""))
            assertEquals("Claude at the limit, fast=$fast", "allow", claude(fast, "Grep", JSONObject().put("pattern", "x").put("path", demo.path)))
        }
        val past = File(atLimit, "d${SecretPaths.WALK_DEPTH}").apply { mkdirs() }
        File(past, "x.kt").writeText("x") // depth WALK_DEPTH + 1
        for (fast in listOf(true, false)) {
            assertEquals("agy one past, fast=$fast", "deny", agy(fast, "grep_search", """{"Query":"x","SearchPath":${q(demo)}}"""))
            assertEquals("Claude one past, fast=$fast", "deny", claude(fast, "Grep", JSONObject().put("pattern", "x").put("path", demo.path)))
        }
    }

    /** The request shape Claude's forwarder writes (engine claude, the session cwd in args.cwd), sent to the sh directly. */
    private fun agyWithSessionCwd(fast: Boolean, argsJson: String): String {
        File(src, "a.kt").writeText("x")
        val script = File(tmp, "hook-s-$fast.sh").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(tmp, "approvals-s").absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = "1"
        val p = pb.start()
        val args = JSONObject(argsJson).put("cwd", demo.absolutePath)
        p.outputStream.use { it.write("{\"engine\":\"claude\",\"toolCall\":{\"name\":\"Grep\",\"args\":$args}}".toByteArray()) }
        assertTrue(p.waitFor(30, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim().lines().last()).getString("decision")
    }
}
