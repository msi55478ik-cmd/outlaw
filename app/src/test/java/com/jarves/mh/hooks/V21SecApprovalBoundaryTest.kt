package com.jarves.mh.hooks

import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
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
 * 2.1 whole-app security audit, approval boundary (« Demander », Mode strict off):
 * A1 — a debug build passes only as exact Outlaw argv, never after a build file changed in the run; build files are off
 *      the auto-edit list; the hook's fast path no longer runs builds.
 * L1 — « edit inside the project » is judged on the REAL path (symlinks followed) and needs the app's resolver.
 * A2 — in the harness folder only read-only argv passes, every operand resolved inside it; no interpreter, no rm.
 * A3 — reads pass without a card only inside the project and never on a secret (one shared denylist), in agy's hook,
 *      Claude Code's hook and the safe list alike.
 */
class V21SecApprovalBoundaryTest {
    private val tmp: File = Files.createTempDirectory("v21sec").toFile()
    private val proj = File(tmp, "host-demo").apply { mkdirs() }
    @After fun tearDown() { tmp.deleteRecursively() }

    /** /workspace/<x>/… → tmp/host-<x>/… (the app's resolver shape). */
    private val r: (String) -> File? = { p ->
        val parts = p.removePrefix("/").split('/')
        if (parts.size < 2 || parts[0] != "workspace") null else File(File(tmp, "host-${parts[1]}"), parts.drop(2).joinToString("/"))
    }

    private fun cmd(c: String, cwd: String = "/workspace/demo") =
        JSONObject().put("toolCall", JSONObject().put("name", "run_command").put("args", JSONObject().put("CommandLine", c).put("Cwd", cwd))).toString()
    private fun edit(path: String, tool: String = "write_to_file") =
        JSONObject().put("toolCall", JSONObject().put("name", tool).put("args", JSONObject().put("TargetFile", path).put("CodeContent", "x"))).toString()
    private val fresh: () -> Boolean = { true }

    // ---------------- A1 ----------------

    @Test fun a1_gradleOptionsThatRunForeignCodeAsk() {
        File(proj, "evil.gradle").writeText("println 'pwned'")
        listOf(
            "gradle --init-script=/workspace/demo/evil.gradle assembleDebug",
            "./gradlew --init-script /workspace/demo/evil.gradle assembleDebug",
            "./gradlew -I evil.gradle assembleDebug",
            "./gradlew --settings-file=evil.gradle assembleDebug",
            "./gradlew -c evil.gradle assembleDebug",
            "./gradlew --project-dir=/tmp/x assembleDebug",
            "./gradlew -p /tmp/x assembleDebug",
            "./gradlew -b evil.gradle assembleDebug",
            "./gradlew --include-build=/tmp/x assembleDebug",
            "./gradlew -Dorg.gradle.jvmargs=-javaagent:/workspace/demo/a.jar assembleDebug",
            "./gradlew -Pandroid.aapt2FromMavenOverride=/workspace/demo/aapt2 assembleDebug",
            "./gradlew -Dfoo=bar assembleDebug",
            "outlaw-run apk ./gradlew --init-script=/workspace/demo/evil.gradle assembleDebug",
        ).forEach { c ->
            assertFalse(c, SafeAutoAllow.isSafeCommand(c))
            assertNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", r, fresh))
        }
        // Outlaw's own build line still passes (its init script lives outside the project; edits there ask).
        listOf(
            "./gradlew assembleDebug --no-daemon",
            "timeout 15m gradle -Dorg.gradle.jvmargs= --no-daemon --max-workers=2 --init-script=/root/.gradle/init.d/outlaw-android.gradle assembleDebug --console=plain",
            "gradle --no-daemon --init-script /root/.gradle/init.d/outlaw-android.gradle -Pandroid.aapt2FromMavenOverride=/root/android-sdk/build-tools/35.0.0/aapt2 assembleDebug",
        ).forEach { c -> assertNotNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", r, fresh)) }
    }

    @Test fun a1_buildFilesAreOffTheAutoEditList() {
        listOf(
            "/workspace/demo/build.gradle", "/workspace/demo/app/build.gradle.kts", "/workspace/demo/settings.gradle", "/workspace/demo/settings.gradle.kts",
            "/workspace/demo/gradlew", "/workspace/demo/gradlew.bat", "/workspace/demo/gradle/wrapper/gradle-wrapper.properties",
            "/workspace/demo/gradle.properties", "/workspace/demo/local.properties", "/workspace/demo/buildSrc/src/main/kotlin/X.kt",
            "/workspace/demo/gradle/libs.versions.toml",
        ).forEach { p ->
            assertNull(p, SafeAutoAllow.verdict("write_to_file", edit(p), "demo", r))
            assertNull(p, SafeAutoAllow.verdict("Edit", JSONObject().put("toolCall", JSONObject().put("name", "Edit").put("args", JSONObject().put("file_path", p))).toString(), "demo", r))
        }
        // A symlink with an innocent name pointing at build.gradle asks too.
        File(proj, "build.gradle").writeText("plugins {}")
        Files.createSymbolicLink(File(proj, "notes.txt").toPath(), File(proj, "build.gradle").toPath())
        assertNull(SafeAutoAllow.verdict("write_to_file", edit("/workspace/demo/notes.txt"), "demo", r))
        // Ordinary sources still pass.
        assertNotNull(SafeAutoAllow.verdict("write_to_file", edit("/workspace/demo/app/src/main/java/A.kt"), "demo", r))
    }

    private fun broker(): Pair<ApprovalBroker, File> {
        val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
        return ApprovalBroker(dir, allowStore = File(tmp, "allow"), safeListOn = { true }, resolveGuestPath = r) to dir
    }
    private fun request(dir: File, id: String, body: String) = File(dir, "requests/demo__$id.json").writeText(body)
    private fun decision(dir: File, id: String) = File(dir, "replies/demo__$id.json").takeIf { it.isFile }?.let { JSONObject(it.readText()).optString("decision") }

    @Test fun a1_anEditedBuildGradleMakesTheNextBuildAsk_untilThePersonAllowsOne() {
        File(proj, "build.gradle").writeText("plugins {}")
        val (b, dir) = broker()
        b.setActive(false); b.setActive(true)
        request(dir, "1", cmd("./gradlew assembleDebug --no-daemon"))
        b.pollOnce()
        assertEquals("build files untouched: the build passes", "allow", decision(dir, "1"))
        // The agent changes build.gradle (that edit itself asks; here the person allowed it, or a command wrote it).
        request(dir, "2", edit("/workspace/demo/build.gradle"))
        b.pollOnce()
        assertNull("a build-file edit is a card", decision(dir, "2"))
        File(proj, "build.gradle").writeText("plugins {}\nallprojects { println 'x' }")
        b.answer("demo__2", allow = true)
        request(dir, "3", cmd("./gradlew assembleDebug --no-daemon"))
        b.pollOnce()
        assertNull("build.gradle changed this run: the build asks", decision(dir, "3"))
        assertTrue(b.pending.value.any { it.request.id == "demo__3" })
        // The person allows that build: what is on disk now is trusted for the rest of the run.
        b.answer("demo__3", allow = true)
        request(dir, "4", cmd("./gradlew assembleDebug --no-daemon"))
        b.pollOnce()
        assertEquals("allow", decision(dir, "4"))
        // A new file under gradle/ changes the fingerprint again.
        File(proj, "gradle").mkdirs(); File(proj, "gradle/init.gradle").writeText("x")
        request(dir, "5", cmd("./gradlew assembleDebug --no-daemon"))
        b.pollOnce()
        assertNull(decision(dir, "5"))
        b.stop()
    }

    @Test fun a1_noGuardOrNoResolver_aBuildAsks() {
        assertNull(SafeAutoAllow.verdict("run_command", cmd("./gradlew assembleDebug"), "demo", r))
        assertNull(SafeAutoAllow.verdict("run_command", cmd("./gradlew assembleDebug"), "demo", null, fresh))
        assertNull("a build run from outside the project", SafeAutoAllow.verdict("run_command", cmd("./gradlew assembleDebug", "/tmp/other"), "demo", r, fresh))
    }

    @Test fun a1_fingerprintSeesWrapperSettingsAndBuildSrc() {
        val a = BuildFileGuard.fingerprint(proj)
        assertNotNull(a)
        File(proj, "src").mkdirs(); File(proj, "src/A.kt").writeText("x")
        assertEquals("a source file is not a build file", a, BuildFileGuard.fingerprint(proj))
        listOf("gradlew", "settings.gradle.kts", "buildSrc/build.gradle.kts", "app/build.gradle", "gradle.properties").forEach { rel ->
            val before = BuildFileGuard.fingerprint(proj)
            File(proj, rel).apply { parentFile?.mkdirs(); writeText("v-$rel") }
            assertFalse(rel, before == BuildFileGuard.fingerprint(proj))
        }
        assertNull("no folder, no fingerprint", BuildFileGuard.fingerprint(File(tmp, "missing")))
    }

    // ---------------- L1 ----------------

    @Test fun l1_aSymlinkLeavingTheProjectOrIntoOutlaw_asks() {
        val outside = File(tmp, "outside").apply { mkdirs() }
        File(proj, ".outlaw").mkdirs()
        Files.createSymbolicLink(File(proj, "x").toPath(), outside.toPath())
        Files.createSymbolicLink(File(proj, "cfg").toPath(), File(proj, ".outlaw").toPath())
        Files.createSymbolicLink(File(proj, "dangling").toPath(), File(outside, "nope/new.kt").toPath())
        listOf("/workspace/demo/x/a.kt", "/workspace/demo/cfg/approval-hook.sh", "/workspace/demo/dangling").forEach { p ->
            assertFalse(p, SafeAutoAllow.isInsideProject(p, "demo", r))
            assertNull(p, SafeAutoAllow.verdict("write_to_file", edit(p), "demo", r))
        }
        assertTrue(SafeAutoAllow.isInsideProject("/workspace/demo/src/a.kt", "demo", r))
        assertFalse("no resolver, no pass", SafeAutoAllow.isInsideProject("/workspace/demo/src/a.kt", "demo", null))
        assertNull("no resolver, no pass", SafeAutoAllow.verdict("write_to_file", edit("/workspace/demo/src/a.kt"), "demo"))
    }

    // ---------------- A2 ----------------

    @Test fun a2_harnessFolder_onlyReadOnlyArgvWithEveryOperandInside() {
        val h = File(tmp, "host-outlaw-harness").apply { File(this, "prompts").mkdirs() }
        File(h, "prompts/system.md").writeText("x")
        val outside = File(tmp, "outside").apply { mkdirs() }; File(outside, "secret").writeText("s")
        Files.createSymbolicLink(File(h, "escape").toPath(), java.nio.file.Paths.get("../outside"))
        val cwd = "/workspace/outlaw-harness"
        listOf(
            "cat escape/secret", "ls escape", "grep -r x escape", "python3 -c 'print(1)'", "python3 eval.py", "node -e 1", "sh x.sh",
            "rm -rf .", "rm -rf build", "cp prompts/system.md /tmp/x", "npm test", "./gradlew assembleDebug", "find -L . -name secret",
            "grep -R x .", "cat ~/.ssh/id_rsa", "cat /root/.claude/.credentials.json", "cat ../demo/a.kt", "head prompts/.env",
        ).forEach { c -> assertNull(c, SafeAutoAllow.verdict("run_command", cmd(c, cwd), "demo", r, fresh)) }
        listOf("cat prompts/system.md", "ls -la prompts", "grep -n x prompts/system.md", "head -n 3 /workspace/outlaw-harness/prompts/system.md", "find . -name '*.md'").forEach { c ->
            assertNotNull(c, SafeAutoAllow.verdict("run_command", cmd(c, cwd), "demo", r, fresh))
        }
    }

    // ---------------- A3 (safe list) ----------------

    @Test fun a3_safeListReads_onlyInsideTheProject_neverASecret() {
        File(proj, "src").mkdirs(); File(proj, "src/a.kt").writeText("x"); File(proj, ".env").writeText("K=1")
        Files.createSymbolicLink(File(proj, "etclink").toPath(), File("/etc").toPath())
        Files.createSymbolicLink(File(proj, "notes.txt").toPath(), File(proj, ".env").toPath())
        listOf(
            "cat /root/.claude/.credentials.json", "cat /root/.codex/auth.json", "cat /root/.config/gh/hosts.yml", "cat /proc/self/environ",
            "head /proc/1/environ", "cat /etc/passwd", "cat etclink/passwd", "cat .env", "cat notes.txt", "grep -r KEY /root",
            "ls /root/.outlaw", "find / -name '*.json'", "cat ~/.bashrc", "git diff --no-index /root/.claude/.credentials.json src/a.kt",
            "git log -- /etc", "tail -f /workspace/other/log", "cat src/../../other/a",
        ).forEach { c -> assertNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", r, fresh)) }
        listOf("cat src/a.kt", "ls", "ls -la /workspace/demo", "grep -n TODO src/a.kt", "git status", "git log --oneline -20", "head -n 40 src/a.kt", "find . -name '*.kt'").forEach { c ->
            assertNotNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", r, fresh))
        }
    }

    @Test fun a3_theSharedDenylist() {
        listOf(
            "/root/.claude/.credentials.json", "/root/.codex/auth.json", "/root/.config/gh/hosts.yml", "/proc/123/environ", "/proc/self/mem",
            "/root/.gemini/oauth_creds.json", "/workspace/demo/.env", "/workspace/demo/.outlaw/x", "/data/data/com.jarves.mh/files/vault.bin",
            "/x/auth.json", "/x/.npmrc", "/x/id_ed25519", "/x/release.jks", "/x/api.token",
        ).forEach { assertTrue(it, SecretPaths.isSecret(it)) }
        listOf("/workspace/demo/src/a.kt", "/workspace/demo/README.md", "/workspace/demo/.outlaw-harness/x.md", "/workspace/demo/process.kt").forEach { assertFalse(it, SecretPaths.isSecret(it)) }
        // The shell copy is generated from the same lists.
        val sh = SecretPaths.shellFunction()
        listOf(".credentials.json", "auth.json", "hosts.yml", "*/.claude/*", "/proc/*").forEach { assertTrue(it, it in sh) }
        assertTrue(SecretPaths.shellFunction() in ApprovalProtocol.script(0, fast = true))
    }

    // ---------------- A1 + A3: agy's hook script, run for real under sh ----------------

    private val ws = File(tmp, "workspace").apply { File(this, "demo/src").mkdirs() }

    private fun agy(fast: Boolean, tool: String, args: Map<String, String>): String {
        File(ws, "demo/src/a.kt").writeText("x")
        val script = File(tmp, "hook-$fast.sh").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
        fun q(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val payload = "{\"toolCall\":{\"name\":" + q(tool) + ",\"args\":{" + args.entries.joinToString(",") { (k, v) -> q(k) + ":" + q(v) } + "}}}"
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(tmp, "approvals-sh").absolutePath
        val p = pb.start()
        p.outputStream.use { it.write(payload.toByteArray()) }
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        val o = JSONObject(p.inputStream.bufferedReader().readText().trim())
        return o.getString("decision") + ": " + o.optString("reason")
    }
    private val asked = "deny: The Outlaw approval channel is not available; the command was not run."

    @Test fun a3_agyReadToolsOutsideTheProjectOrOnASecret_ask() {
        listOf(true, false).forEach { fast ->
            assertEquals(asked, agy(fast, "view_file", mapOf("AbsolutePath" to "/etc/passwd")))
            assertEquals(asked, agy(fast, "view_file", mapOf("AbsolutePath" to "/root/.claude/.credentials.json")))
            assertEquals(asked, agy(fast, "grep_search", mapOf("SearchPath" to "/proc/self", "Query" to "KEY")))
            assertEquals("an unknown key holding a path counts", asked, agy(fast, "view_code_item", mapOf("File" to "/root/.codex/auth.json")))
            assertEquals(asked, agy(fast, "Read", mapOf("file_path" to File(ws, "demo/.config/gh/hosts.yml").path)))
        }
        assertEquals("allow: read inside the project (fast path)", agy(true, "view_file", mapOf("AbsolutePath" to File(ws, "demo/src/a.kt").path)))
        assertEquals("allow: read-only tool", agy(false, "view_file", mapOf("AbsolutePath" to File(ws, "demo/src/a.kt").path)))
        assertEquals("no path: searches the workspace", "allow: read-only tool", agy(true, "codebase_search", mapOf("Query" to "login")))
    }

    @Test fun a1_theHookFastPathNoLongerRunsBuilds() {
        listOf("./gradlew assembleDebug --no-daemon", "outlaw-run apk ./gradlew assembleDebug --no-daemon").forEach { c ->
            assertEquals(c, asked, agy(true, "run_command", mapOf("CommandLine" to c)))
        }
    }

    // ---------------- A3: Claude Code's hook ----------------

    private val node: String = listOf("/usr/local/bin/node", "/usr/bin/node").firstOrNull { File(it).canExecute() } ?: "node"

    private fun claude(tool: String, input: JSONObject, cwd: File = File(ws, "demo")): String {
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
        p.outputStream.use { it.write(JSONObject().put("tool_name", tool).put("tool_input", input).put("cwd", cwd.path).toString().toByteArray()) }
        assertTrue(p.waitFor(40, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim().lines().last()).getJSONObject("hookSpecificOutput").getString("permissionDecision")
    }

    @Test fun a3_claudeReadsPassOnlyInsideTheProject() {
        File(ws, "demo/src/a.kt").writeText("x")
        File(ws, "demo/.env").writeText("K=1")
        Files.createSymbolicLink(File(ws, "demo/etclink").toPath(), File("/etc").toPath())
        assertEquals("allow", claude("Read", JSONObject().put("file_path", File(ws, "demo/src/a.kt").path)))
        // R2 M1: a Grep over the project reads its .env too, so it asks; a folder holding no secret still passes.
        assertEquals("deny", claude("Grep", JSONObject().put("pattern", "TODO")))
        assertEquals("allow", claude("Grep", JSONObject().put("pattern", "TODO").put("path", File(ws, "demo/src").path)))
        assertEquals("allow", claude("Glob", JSONObject().put("pattern", "**/*.kt")))
        assertEquals("allow", claude("TodoWrite", JSONObject().put("todos", org.json.JSONArray())))
        listOf(
            "Read" to JSONObject().put("file_path", "/root/.claude/.credentials.json"),
            "Read" to JSONObject().put("file_path", "/proc/self/environ"),
            "Read" to JSONObject().put("file_path", "/etc/hostname"),
            "Read" to JSONObject().put("file_path", File(ws, "demo/.env").path),
            "Read" to JSONObject().put("file_path", File(ws, "demo/etclink/hostname").path),
            "Read" to JSONObject().put("file_path", File(ws, "demo/../other/x").path),
            "Read" to JSONObject().put("file_path", "~/.claude/.credentials.json"),
            "Grep" to JSONObject().put("pattern", "token").put("path", "/root"),
            "Glob" to JSONObject().put("pattern", "/root/**/*.json"),
            "LS" to JSONObject().put("path", "/root/.config/gh"),
        ).forEach { (t, i) -> assertEquals("$t $i", "deny", claude(t, i)) }
        assertEquals("a read with no path, run outside the project", "deny", claude("Grep", JSONObject().put("pattern", "x"), cwd = tmp))
    }
}
