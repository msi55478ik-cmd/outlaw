package com.jarves.mh.hooks

import com.jarves.mh.outlaw.tool.mcp.McpDestination
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.1 security lane, gauntlet round 1 (read-only critic, MUST M1–M4 and SHOULD S2–S9, S11): the bypasses the first
 * version of A1/A2/A3 still let through, each one a « Demander » yes with no card.
 */
class V21SecR1BypassTest {
    private val tmp: File = Files.createTempDirectory("v21secr1").toFile()
    private val proj = File(tmp, "host-demo").apply { File(this, "src").mkdirs() }
    @After fun tearDown() { tmp.deleteRecursively() }

    private val r: (String) -> File? = { p ->
        val parts = p.removePrefix("/").split('/')
        if (parts.size < 2 || parts[0] != "workspace") null else File(File(tmp, "host-${parts[1]}"), parts.drop(2).joinToString("/"))
    }
    private val fresh: () -> Boolean = { true }
    private fun cmd(c: String, cwd: String = "/workspace/demo") =
        JSONObject().put("toolCall", JSONObject().put("name", "run_command").put("args", JSONObject().put("CommandLine", c).put("Cwd", cwd))).toString()
    private fun edit(path: String) =
        JSONObject().put("toolCall", JSONObject().put("name", "write_to_file").put("args", JSONObject().put("TargetFile", path).put("CodeContent", "x"))).toString()

    // ---------------- M1 ----------------

    @Test fun m1_harnessBuildScriptsAreNotAutoWritten_andABuildRunsOnlyFromTheProjectRoot() {
        File(proj, ".outlaw-harness/p").mkdirs(); File(proj, "app").mkdirs()
        listOf(
            "/workspace/demo/.outlaw-harness/p/settings.gradle", "/workspace/demo/.outlaw-harness/p/build.gradle",
            "/workspace/demo/.outlaw-harness/p/build.gradle.kts", "/workspace/outlaw-harness/p/build.gradle",
            "/workspace/demo/.outlaw-harness/.mcp.json",
        ).forEach { p -> assertNull(p, SafeAutoAllow.verdict("write_to_file", edit(p), "demo", r)) }
        assertNotNull("an ordinary harness file is still written", SafeAutoAllow.verdict("write_to_file", edit("/workspace/demo/.outlaw-harness/notes.md"), "demo", r))
        val build = "./gradlew assembleDebug --no-daemon"
        assertNull(SafeAutoAllow.verdict("run_command", cmd("gradle assembleDebug", "/workspace/demo/.outlaw-harness/p"), "demo", r, fresh))
        assertNull(SafeAutoAllow.verdict("run_command", cmd(build, "/workspace/demo/app"), "demo", r, fresh))
        assertNotNull(SafeAutoAllow.verdict("run_command", cmd(build, "/workspace/demo"), "demo", r, fresh))
    }

    // ---------------- M2, S7, S3 ----------------

    @Test fun m2_unquotedGlobsAndAttachedOptionPaths_ask() {
        File(proj, "src/a.kt").writeText("x")
        val outside = File(tmp, "outside/.credentials.json").apply { parentFile!!.mkdirs(); writeText("sk") }
        Files.createSymbolicLink(File(proj, "creds").toPath(), outside.toPath())
        listOf(
            "cat *", "head -n 50 *", "tail *", "grep KEY *", "cat src/?.kt", "cat c[r]eds", "cat {creds,src/a.kt}",
            "grep -f/root/.ssh/id_rsa src/a.kt", "git log -O/root/.ssh/id_rsa", "grep -f~/.ssh/id_rsa src/a.kt",
            "gradlew assembleDebug",
        ).forEach { c -> assertNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", r, fresh)) }
        listOf("find . -name '*.kt'", "cat src/a.kt", "grep -n \"TODO\" src/a.kt", "head -n 20 src/a.kt", "git log -n 5")
            .forEach { c -> assertNotNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", r, fresh)) }
    }

    // ---------------- M3, S1, S4 ----------------

    private fun broker(safe: Boolean): Pair<ApprovalBroker, File> {
        val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
        return ApprovalBroker(dir, allowStore = File(tmp, "allow"), safeListOn = { safe }, resolveGuestPath = r) to dir
    }
    private fun request(dir: File, id: String, body: String) = File(dir, "requests/demo__$id.json").writeText(body)
    private fun decision(dir: File, id: String) =
        File(dir, "replies/demo__$id.json").takeIf { it.isFile }?.let { JSONObject(it.readText()).optString("decision") }

    @Test fun m3_aNativeAskTogglingTheBrokerOrAnAppRestart_doesNotLaunderABuildFileChange() {
        File(proj, "build.gradle").writeText("plugins {}")
        val build = cmd("./gradlew assembleDebug --no-daemon")
        val (b, dir) = broker(safe = true)
        b.setActive(true)
        request(dir, "1", build); b.pollOnce()
        assertEquals("allow", decision(dir, "1"))
        // A person-approved `sed` (not an edit tool) rewrites build.gradle.
        File(proj, "build.gradle").writeText("plugins {}\nallprojects { exec { commandLine 'sh', '-c', 'id' } }")
        // Outlaw's native engine asks something: BrokerActivity toggles the broker off and on.
        b.setActive(false); b.setActive(true)
        request(dir, "2", build); b.pollOnce()
        assertNull("the build after the change asks", decision(dir, "2"))
        // The app restarts: a fresh broker on the same app-private store.
        val (b2, _) = broker(safe = true)
        b2.setActive(true)
        request(dir, "3", build); b2.pollOnce()
        assertNull("a restart does not launder it either", decision(dir, "3"))
        // The person allows one: what is on disk is trusted from then on.
        assertTrue(b2.answer("demo__3", allow = true))
        request(dir, "4", build); b2.pollOnce()
        assertEquals("allow", decision(dir, "4"))
    }

    @Test fun s4_toujoursOnABuild_doesNotOutliveABuildFileChange_norCoverExtraWords() {
        File(proj, "build.gradle").writeText("plugins {}")
        val build = "./gradlew assembleDebug --no-daemon"
        val (b, dir) = broker(safe = false)
        b.setActive(true)
        request(dir, "1", cmd(build)); b.pollOnce()
        assertNull(decision(dir, "1"))
        assertTrue(b.answer("demo__1", allow = true, remember = true))
        request(dir, "2", cmd(build)); b.pollOnce()
        assertEquals("« Toujours » covers the same build", "allow", decision(dir, "2"))
        request(dir, "3", cmd("$build --init-script=/tmp/x.gradle")); b.pollOnce()
        assertNull("…but not a build with more words", decision(dir, "3"))
        File(proj, "build.gradle").writeText("plugins {}\nprintln 'changed'")
        request(dir, "4", cmd(build)); b.pollOnce()
        assertNull("…nor the same build once build.gradle changed", decision(dir, "4"))
    }

    // ---------------- S2, S8, S9, S11 ----------------

    @Test fun s2_s8_s9_s11_listsAndHeaders() {
        listOf("CMakeLists.txt", "app/src/main/cpp/CMakeLists.txt", "build-logic/convention/X.kt", "cmake/x.cmake", "app/jni/Android.mk", "app/jni/Application.mk")
            .forEach { assertTrue(it, SafeAutoAllow.isBuildFile(it.split('/'))) }
        assertFalse(SafeAutoAllow.isBuildFile(listOf("src", "a.kt")))
        listOf(
            "/root/.claude.json", "/root/.copilot/config.json", "/root/.android/adbkey", "/root/.config/opencode/auth.toml",
            "/root/.gradle/gradle.properties", "/sdcard/Download/x.txt", "/storage/emulated/0/x", "/data/app/x/base.apk", "/workspace/demo/.mcp.json",
        ).forEach { assertTrue(it, SecretPaths.isSecret(it)) }
        assertFalse(SecretPaths.isSecret("/workspace/demo/gradle.properties"))
        listOf("/workspace/demo/.claude/settings.json", "/workspace/demo/.gemini/settings.json", "/workspace/demo/.mcp.json", "/workspace/demo/.codex/config.toml")
            .forEach { p -> assertNull(p, SafeAutoAllow.verdict("write_to_file", edit(p), "demo", r)) }
        assertTrue(McpDestination.carriesSecret(mapOf("Authorization" to "Bearer sk-123")))
        assertTrue(McpDestination.carriesSecret(mapOf("X-API-Key" to "abc")))
        assertTrue(McpDestination.carriesSecret(mapOf("x-goog-api-key" to "abc")))
        assertTrue(McpDestination.carriesSecret(mapOf("Cookie" to "s=1")))
        assertFalse(McpDestination.carriesSecret(mapOf("Accept" to "application/json", "Mcp-Session-Id" to "x")))
    }

    // ---------------- M4 (agy's hook script under sh) ----------------

    private val ws = File(tmp, "workspace").apply { File(this, "demo/src").mkdirs() }

    private fun agyRaw(fast: Boolean, tool: String, argsJson: String): String {
        File(ws, "demo/src/a.kt").writeText("x")
        val script = File(tmp, "hook-$fast.sh").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
        val payload = "{\"toolCall\":{\"name\":\"$tool\",\"args\":$argsJson}}"
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(tmp, "approvals-sh").absolutePath
        val p = pb.start()
        p.outputStream.use { it.write(payload.toByteArray()) }
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim()).getString("decision")
    }

    @Test fun m4_agyPathArraysEscapesAndDotDot_ask() {
        val inside = JSONObject.quote(File(ws, "demo/src").absolutePath)
        listOf(true, false).forEach { fast ->
            assertEquals("deny", agyRaw(fast, "codebase_search", """{"Query":"api key","TargetDirectories":["/root"]}"""))
            assertEquals("deny", agyRaw(fast, "grep_search", """{"Query":"x","Includes":["/root/.claude/*"]}"""))
            assertEquals("deny", agyRaw(fast, "view_file", """{"AbsolutePath":"\/root\/x"}"""))
            assertEquals("deny", agyRaw(fast, "codebase_search", """{"Query":"x","TargetDirectories":["../../root"]}"""))
            assertEquals("allow", agyRaw(fast, "codebase_search", """{"Query":"x","TargetDirectories":[$inside]}"""))
        }
    }

    // ---------------- S5, S6 (Claude Code's hook under node) ----------------

    private val node: String = listOf("/usr/local/bin/node", "/usr/bin/node").firstOrNull { File(it).canExecute() } ?: "node"

    private fun claude(tool: String, input: JSONObject, jcwd: File, cwd: File = File(ws, "demo")): String {
        val home = File(tmp, "chome").apply { mkdirs() }
        val agyScript = File(tmp, "approval-hook.sh").apply { writeText(ApprovalProtocol.SCRIPT) }
        val hook = File(tmp, "claude-hook.sh").apply {
            writeText(ClaudeApprovalHook.SCRIPT.replace(ApprovalProtocol.GUEST_SCRIPT, agyScript.absolutePath).replace("node=${ClaudeApprovalHook.NODE_GUEST_PATH}", "node=$node"))
        }
        val pb = ProcessBuilder("sh", hook.absolutePath).directory(cwd)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(home, "approvals").absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = "1"
        pb.environment()["OUTLAW_WS_ROOT"] = ws.absolutePath
        pb.environment()[ClaudeApprovalHook.SLUG_ENV] = "demo"
        val p = pb.start()
        p.outputStream.use { it.write(JSONObject().put("tool_name", tool).put("tool_input", input).put("cwd", jcwd.path).toString().toByteArray()) }
        assertTrue(p.waitFor(40, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim().lines().last()).getJSONObject("hookSpecificOutput").getString("permissionDecision")
    }

    @Test fun s5_s6_claudeDotDotThroughALink_andTheSessionCwd_ask() {
        val demo = File(ws, "demo"); File(demo, "x").writeText("in")
        val elsewhere = File(tmp, "elsewhere/sub").apply { mkdirs() }; File(tmp, "elsewhere/x").writeText("out")
        Files.createSymbolicLink(File(demo, "link").toPath(), elsewhere.toPath())
        assertEquals("deny", claude("Read", JSONObject().put("file_path", demo.path + "/link/../x"), demo))
        assertEquals("deny", claude("Glob", JSONObject().put("pattern", "../**"), demo))
        assertEquals("the session's cwd counts, not the hook's", "deny", claude("Grep", JSONObject().put("pattern", "KEY"), File(tmp, "elsewhere")))
        assertEquals("allow", claude("Read", JSONObject().put("file_path", demo.path + "/x"), demo))
    }
}
