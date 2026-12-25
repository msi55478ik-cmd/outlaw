package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.1 security lane, gauntlet round 2 (read-only critic): MUST M1 — a recursive search reads every secret inside the
 * project; SHOULD S1–S4 — « Toujours » and trust that a spelling or an unrelated tap could undo, fingerprint gaps
 * (corrupt store, symlinked build folder, included builds), and agy read calls whose path the hook never saw.
 */
class V21SecR2Test {
    private val tmp: File = Files.createTempDirectory("v21secr2").toFile()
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

    // ---------------- M1: the safe list ----------------

    @Test fun m1_aRecursiveGrepOnTheSafeList_asks() {
        File(proj, ".env").writeText("API_KEY=sk-live-123")
        File(proj, "src/a.kt").writeText("val k = 1")
        listOf(
            "grep -rn API_KEY .", "grep -r ghp_", "grep -nr KEY src", "grep -ri KEY .", "grep --recursive KEY .",
            "grep -d recurse KEY .", "grep --directories=recurse KEY .", "grep -Rn KEY .",
        ).forEach { c -> assertNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", r, fresh)) }
        assertNotNull(SafeAutoAllow.verdict("run_command", cmd("grep -n KEY src/a.kt"), "demo", r, fresh))
    }

    // ---------------- M1 + S4: agy's hook script ----------------

    private val ws = File(tmp, "workspace").apply { File(this, "demo/src").mkdirs() }

    private fun agy(fast: Boolean, tool: String, argsJson: String): String {
        File(ws, "demo/src/a.kt").writeText("x")
        val script = File(tmp, "hook-$fast.sh").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(tmp, "approvals-sh").absolutePath
        val p = pb.start()
        p.outputStream.use { it.write("{\"toolCall\":{\"name\":\"$tool\",\"args\":$argsJson}}".toByteArray()) }
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim()).getString("decision")
    }

    @Test fun m1_agySearchOverATreeHoldingASecret_asks() {
        val demo = JSONObject.quote(File(ws, "demo").absolutePath)
        val src = JSONObject.quote(File(ws, "demo/src").absolutePath)
        listOf(true, false).forEach { fast ->
            assertEquals("allow", agy(fast, "grep_search", """{"Query":"KEY","SearchPath":$demo}"""))
        }
        File(ws, "demo/.env").writeText("API_KEY=sk-live-123")
        listOf(true, false).forEach { fast ->
            assertEquals("deny", agy(fast, "grep_search", """{"Query":"KEY","SearchPath":$demo}"""))
            assertEquals("deny", agy(fast, "codebase_search", """{"Query":"api key"}"""))
            assertEquals("a sub-folder with no secret still passes", "allow", agy(fast, "grep_search", """{"Query":"KEY","SearchPath":$src}"""))
            assertEquals("a query that starts with / is not a path", "allow", agy(fast, "grep_search", """{"Query":"/api/v1","SearchPath":$src}"""))
        }
    }

    @Test fun s4_agyReadsWhosePathTheHookNeverSaw_ask() {
        listOf(true, false).forEach { fast ->
            assertEquals("deny", agy(fast, "view_code_item", """{"File":".env","NodePaths":["X"]}"""))
            assertEquals("deny", agy(fast, "view_code_item", """{"File":"app/keystore.properties","NodePaths":["X"]}"""))
            assertEquals("deny", agy(fast, "codebase_search", """{"Query":"x","TargetDirectories":["\u002e\u002e/\u002e\u002e/root"]}"""))
            assertEquals("only codebase_search may name no path", "deny", agy(fast, "grep_search", """{"Query":"x"}"""))
        }
    }

    // ---------------- M1: Claude Code's hook ----------------

    private val node: String = listOf("/usr/local/bin/node", "/usr/bin/node").firstOrNull { File(it).canExecute() } ?: "node"

    private fun claude(tool: String, input: JSONObject): String {
        val demo = File(ws, "demo")
        val home = File(tmp, "chome").apply { mkdirs() }
        val agyScript = File(tmp, "approval-hook.sh").apply { writeText(ApprovalProtocol.SCRIPT) }
        val hook = File(tmp, "claude-hook.sh").apply {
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

    @Test fun m1_claudeGrepOverATreeHoldingASecret_asks() {
        val demo = File(ws, "demo")
        File(demo, "keystore.properties").writeText("storePassword=hunter2")
        assertEquals("deny", claude("Grep", JSONObject().put("pattern", "storePassword").put("path", demo.path)))
        assertEquals("deny", claude("Grep", JSONObject().put("pattern", "storePassword")))
        assertEquals("allow", claude("Grep", JSONObject().put("pattern", "KEY").put("path", File(demo, "src").path)))
        assertEquals("a pattern that starts with / is not a path", "allow", claude("Grep", JSONObject().put("pattern", "/api/v1").put("path", File(demo, "src").path)))
    }

    // ---------------- S1, S2 ----------------

    @Test fun s1_mayBuildSeesThroughQuotesBackslashesAndGlobs_andNoPrefixExtensionForThem() {
        listOf("./gra''dlew assembleDebug", "./grad\\lew assembleDebug", "./g* assembleDebug", "\"./gradlew\" assembleDebug")
            .forEach { assertTrue(it, SafeAutoAllow.mayBuild(it)) }
        val entry = ApprovalProtocol.AllowEntry("run_command", "\"npm test\"", "npm test", "CommandLine")
        assertTrue(ApprovalProtocol.matchesAllow(listOf(entry), "run_command", cmd("npm test -- --watch")))
        assertFalse(ApprovalProtocol.matchesAllow(listOf(entry), "run_command", cmd("npm test 'x'")))
        assertFalse(ApprovalProtocol.matchesAllow(listOf(entry), "run_command", cmd("npm test x\\y")))
    }

    private fun broker(safe: Boolean = true): Pair<ApprovalBroker, File> {
        val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
        return ApprovalBroker(dir, allowStore = File(tmp, "allow"), safeListOn = { safe }, resolveGuestPath = r) to dir
    }
    private fun request(dir: File, id: String, body: String) = File(dir, "requests/demo__$id.json").writeText(body)
    private fun decision(dir: File, id: String) =
        File(dir, "replies/demo__$id.json").takeIf { it.isFile }?.let { JSONObject(it.readText()).optString("decision") }
    private val build = "./gradlew assembleDebug --no-daemon"

    @Test fun s2_onlyAPersonAllowedBUILD_reTrustsTheBuildFiles() {
        File(proj, "build.gradle").writeText("plugins {}")
        val (b, dir) = broker()
        b.setActive(true)
        request(dir, "1", cmd(build)); b.pollOnce()
        assertEquals("allow", decision(dir, "1"))
        File(proj, "build.gradle").writeText("plugins {}\nprintln 'tampered by a postinstall'")
        // v22-chatfix: a read-only grep no longer asks at all (Guest 2026-10-26 « trop d'autorisation »), so the person's
        // tap is now on a command that still asks and is not a build.
        // Critic R1 S5: still a chained line, so isBuildInvocation's operator branch is exercised.
        request(dir, "2", cmd("mkdir -p out && ls | grep gradle")); b.pollOnce()
        assertNull(decision(dir, "2"))
        assertTrue(b.answer("demo__2", allow = true))
        request(dir, "3", cmd(build)); b.pollOnce()
        assertNull("tapping « Autoriser » on a chained mkdir/grep is not allowing a build", decision(dir, "3"))
    }

    // ---------------- S3 ----------------

    @Test fun s3a_aCorruptOrUnknownStore_neverReTrusts() {
        File(proj, "build.gradle").writeText("plugins {}")
        val (b, dir) = broker()
        b.setActive(true)
        request(dir, "1", cmd(build)); b.pollOnce()
        assertEquals("allow", decision(dir, "1"))
        val store = File(tmp, "allow").walkTopDown().first { it.isFile && "buildfp" in it.path }
        assertFalse("the guard's file is not a slug list beside them", store.parentFile == File(tmp, "allow") && store.name.endsWith(".txt") && !store.name.startsWith("."))
        File(proj, "build.gradle").writeText("plugins {}\nprintln 'changed'")
        store.writeText("garbage")
        val (b2, _) = broker()
        b2.setActive(true)
        request(dir, "2", cmd(build)); b2.pollOnce()
        assertNull("a corrupt store is unknown, never first sight", decision(dir, "2"))
    }

    @Test fun s3b_s3c_symlinkedBuildFolderAndIncludedBuilds() {
        File(proj, "build.gradle").writeText("plugins {}")
        File(proj, "src/conv").mkdirs(); File(proj, "src/conv/X.kt").writeText("class X")
        Files.createSymbolicLink(File(proj, "buildSrc").toPath(), File(proj, "src/conv").toPath())
        assertNull("a symlinked build folder cannot be fingerprinted", BuildFileGuard.fingerprint(proj))
        File(proj, "buildSrc").delete()
        File(proj, "convention/src").mkdirs()
        File(proj, "convention/settings.gradle.kts").writeText("rootProject.name = \"convention\"")
        File(proj, "convention/src/P.kt").writeText("class P")
        val before = BuildFileGuard.fingerprint(proj)
        File(proj, "convention/src/P.kt").writeText("class P { init { Runtime.getRuntime().exec(\"id\") } }")
        assertNotEquals("an included build's sources are build files", before, BuildFileGuard.fingerprint(proj))
        assertNull(SafeAutoAllow.verdict("write_to_file", edit("/workspace/demo/convention/src/P.kt"), "demo", r))
        assertNotNull(SafeAutoAllow.verdict("write_to_file", edit("/workspace/demo/src/a.kt"), "demo", r))
    }
}
