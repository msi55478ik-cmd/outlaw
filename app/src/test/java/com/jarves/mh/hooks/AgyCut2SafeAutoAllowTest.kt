package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AGYCUT2 (1.4.2, Guest's decision 2026-10-24): « Demander » lets Outlaw's FIXED safe list through without a card while
 * « Mode strict » is off; everything else still asks, and with « Mode strict » on nothing passes.
 */
class AgyCut2SafeAutoAllowTest {
    private val tmp: File = Files.createTempDirectory("safe-list").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private fun cmd(c: String) = JSONObject().put("toolCall", JSONObject().put("name", "run_command").put("args", JSONObject().put("CommandLine", c).put("Cwd", "/workspace/demo"))).toString()
    private fun edit(tool: String, path: String) = JSONObject().put("toolCall", JSONObject().put("name", tool).put("args", JSONObject().put("TargetFile", path).put("CodeContent", "x"))).toString()

    @Test fun readOnlyCommandsAndTheDebugBuildPass() {
        listOf(
            "ls", "ls -la /workspace/demo", "find . -name '*.kt'", "cat app/build.gradle", "head -n 40 README.md", "tail -n 100 build.log",
            "grep -n \"TODO\" app/src/Main.kt", "git status", "git diff --stat", "git log --oneline -20",
            "gradle assembleDebug", "./gradlew assembleDebug --offline", "outlaw-build", "outlaw-build assembleDebug",
            "timeout 15m gradle -Dorg.gradle.jvmargs= --no-daemon --max-workers=2 --init-script=/root/.gradle/init.d/outlaw-android.gradle assembleDebug --console=plain",
        ).forEach { c ->
            assertTrue(c, SafeAutoAllow.isSafeCommand(c))
            // 2.1 (L1/A1/A3): judged with the app's resolver (real paths) and the build-file guard (no build file changed).
            File(tmp, "host-demo").mkdirs()
            assertNotNull(c, SafeAutoAllow.verdict("run_command", cmd(c), "demo", resolver()) { true })
        }
    }

    @Test fun chainingRedirectionSubstitutionAndEverythingElseAsk() {
        listOf(
            "ls; rm -rf /", "ls && rm -rf x", "cat a | sh", "cat a > b", "cat < /etc/passwd", "echo `id`", "ls $(pwd)", "ls \$HOME",
            "ls\nrm x", "rm -rf build", "mv a b", "cp a b", "chmod +x a", "curl https://x", "npm install", "python3 x.py", "sh x.sh",
            "find . -delete", "find . -exec rm {} ;", "find . -execdir sh -c x", "find . -fprint out",
            "git push", "git checkout .", "git -c core.pager=sh log", "git diff --output=/root/x", "git log --ext-diff", "git reset --hard",
            "gradle clean assembleDebug", "gradle installDebug", "gradle -I evil.gradle assembleDebug", "./gradlew", "outlaw-build clean",
            "timeout 5m rm -rf x", "timeout abc ls", "sudo ls", "cat 'unbalanced", "ls \\; rm x", "",
        ).forEach { c -> assertFalse(c, SafeAutoAllow.isSafeCommand(c)) }
        assertNull(SafeAutoAllow.verdict("run_command", cmd("rm -rf /workspace/demo"), "demo"))
        assertNull(SafeAutoAllow.verdict("run_command", cmd("rm -rf /workspace/demo"), "demo", resolver()) { true })
    }

    @Test fun editsPassOnlyInsideTheActiveProject() {
        // 2.1 (L1): containment is judged on the real path, so the app's resolver is required.
        File(tmp, "host-demo").mkdirs()
        val r = resolver()
        assertNotNull(SafeAutoAllow.verdict("write_to_file", edit("write_to_file", "/workspace/demo/app/src/Main.kt"), "demo", r))
        assertNotNull(SafeAutoAllow.verdict("replace_file_content", edit("replace_file_content", "/workspace/demo/README.md"), "demo", r))
        listOf(
            "/workspace/other/a.kt", "/workspace/demo/../other/a.kt", "/root/.bashrc", "app/Main.kt", "/workspace/demo",
            "/workspace/demo/.git/config", "/workspace/demo/.agents/hooks.json", "/workspace/demo/.outlaw/x", "/workspace/demo/sub/.git/hooks/pre-commit",
        ).forEach { p -> assertNull(p, SafeAutoAllow.verdict("write_to_file", edit("write_to_file", p), "demo")); assertNull(p, SafeAutoAllow.verdict("write_to_file", edit("write_to_file", p), "demo", r)) }
        assertNull("a delete always asks", SafeAutoAllow.verdict("delete_file", edit("delete_file", "/workspace/demo/a.kt"), "demo", r))
        assertNull("network asks", SafeAutoAllow.verdict("read_url_content", JSONObject().put("toolCall", JSONObject().put("name", "read_url_content").put("args", JSONObject().put("Url", "https://x"))).toString(), "demo"))
        assertNull("an MCP tool asks", SafeAutoAllow.verdict("mcp_github_create_issue", edit("mcp_github_create_issue", "/workspace/demo/a"), "demo"))
    }

    private fun broker(strictOff: Boolean): Pair<ApprovalBroker, File> {
        val dir = File(tmp, "approvals-$strictOff").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
        File(tmp, "host-demo").mkdirs()
        // 2.1 (L1): the app always passes its resolver; without one nothing is safe-listed.
        return ApprovalBroker(dir, allowStore = File(tmp, "allow-$strictOff"), safeListOn = { strictOff }, resolveGuestPath = resolver()) to dir
    }

    private fun request(dir: File, id: String, body: String) = File(dir, "requests/demo__$id.json").writeText(body)
    private fun reply(dir: File, id: String) = File(dir, "replies/demo__$id.json").takeIf { it.isFile }?.let { JSONObject(it.readText()) }

    @Test fun brokerAllowsTheSafeListOnlyWhileStrictModeIsOff() {
        val (b, dir) = broker(strictOff = true)
        request(dir, "1", cmd("git status")); request(dir, "2", cmd("rm -rf build")); request(dir, "3", edit("write_to_file", "/workspace/demo/a.kt"))
        b.pollOnce()
        assertEquals("allow", reply(dir, "1")?.optString("decision")); assertEquals(AllowSource.SAFE_LIST.reason, reply(dir, "1")?.optString("reason"))
        assertEquals("allow", reply(dir, "3")?.optString("decision"))
        assertNull("rm asks: no reply, a card", reply(dir, "2"))
        assertEquals(listOf("demo__2"), b.pending.value.map { it.request.id })
        b.stop()

        val (strict, sdir) = broker(strictOff = false)
        request(sdir, "1", cmd("git status")); request(sdir, "3", edit("write_to_file", "/workspace/demo/a.kt"))
        strict.pollOnce()
        assertNull("Mode strict: even git status asks", reply(sdir, "1"))
        assertEquals(setOf("demo__1", "demo__3"), strict.pending.value.map { it.request.id }.toSet())
        strict.stop()
    }

    @Test fun aSafeRequestIsAnsweredTheMomentTheHookAsks() {
        // The verdict itself: well under 1 ms.
        val body = cmd("git status")
        File(tmp, "host-demo").mkdirs()
        val r = resolver()
        assertNotNull(SafeAutoAllow.verdict("run_command", body, "demo", r))
        repeat(200) { SafeAutoAllow.verdict("run_command", body, "demo", r) }
        val n = 2_000
        val t0 = System.nanoTime()
        repeat(n) { SafeAutoAllow.verdict("run_command", body, "demo", r) }
        val perCallUs = (System.nanoTime() - t0) / 1_000.0 / n
        assertTrue("verdict took $perCallUs µs", perCallUs < 1_000.0)
        // End to end through the app's channel: the hook's WAIT triggers the judgement at once (no poll wait).
        val (b, dir) = broker(strictOff = true)
        request(dir, "9", body)
        val sha = OwnedRequests.sha256(body)
        val t1 = System.nanoTime()
        val answer = ApprovalChannel.decide("demo__9", 5_000L, sha)
        val ms = (System.nanoTime() - t1) / 1_000_000
        assertEquals("allow", JSONObject(answer!!.trim()).optString("decision"))
        assertTrue("answered in $ms ms", ms < 200)
        b.stop()
    }

    @Test fun aSafeListAllowIsNeverAPersonsYes() {
        assertFalse(AllowSource.SAFE_LIST.byPerson)
        assertFalse(AllowSource.ALWAYS_LIST.byPerson)
        assertTrue(AllowSource.CARD_TAP.byPerson && AllowSource.UNLOCKED_NOTIFICATION.byPerson)
    }

    // ---- Guest 11:27Z: Outlaw's harness folders (/workspace/outlaw-harness/, /workspace/<slug>/.outlaw-harness/) ----

    /** Guest paths resolved the way the app does: /workspace/<x>/… → a host folder per <x> (here under [tmp]). */
    private fun resolver(): (String) -> File? = { p ->
        val parts = p.removePrefix("/").split('/')
        if (parts.size < 2 || parts[0] != "workspace") null else File(File(tmp, "host-${parts[1]}"), parts.drop(2).joinToString("/"))
    }

    private fun harnessSetup(): File {
        val h = File(tmp, "host-outlaw-harness").apply { mkdirs() }
        File(h, "prompts").mkdirs(); File(h, "prompts/system.md").writeText("x")
        File(tmp, "host-demo/.outlaw-harness").mkdirs()
        File(tmp, "outside").mkdirs()
        return h
    }

    private fun runIn(cwd: String, c: String) = JSONObject().put("toolCall", JSONObject().put("name", "run_command").put("args", JSONObject().put("CommandLine", c).put("Cwd", cwd))).toString()

    @Test fun insideTheHarnessFolder_editsAndReadOnlyCommandsPass() {
        harnessSetup()
        val r = resolver()
        listOf("/workspace/outlaw-harness/prompts/system.md", "/workspace/outlaw-harness/new/skill.md", "/workspace/demo/.outlaw-harness/notes.md").forEach { p ->
            assertNotNull(p, SafeAutoAllow.verdict("write_to_file", edit("write_to_file", p), "demo", r))
        }
        // 2.1 A2 (audit MUST): only read-only argv, run inside, with every operand resolved inside, passes.
        listOf("cat system.md", "ls -la", "grep -n x system.md", "cat /workspace/outlaw-harness/prompts/system.md").forEach { c ->
            assertNotNull(c, SafeAutoAllow.verdict("run_command", runIn("/workspace/outlaw-harness/prompts", c), "demo", r))
        }
        // What passed before 2.1 now asks: an interpreter can build any path at run time, rm and cp write.
        listOf("npm test", "rm -rf build", "python3 eval.py --all", "cp prompts/system.md prompts/system.bak").forEach { c ->
            assertNull(c, SafeAutoAllow.verdict("run_command", runIn("/workspace/outlaw-harness/prompts", c), "demo", r))
        }
    }

    @Test fun anEscapeByDotDotOrASymlinkAsksAsUsual() {
        val h = harnessSetup()
        val r = resolver()
        java.nio.file.Files.createSymbolicLink(File(h, "escape").toPath(), File(tmp, "outside").toPath())
        listOf(
            "/workspace/outlaw-harness/../demo/a.kt", "/workspace/outlaw-harness/escape/a.kt", "/workspace/outlaw-harnessX/a.kt",
            "/workspace/outlaw-harness/.agents/hooks.json", "/workspace/outlaw-harness/.git/config", "/workspace/demo/.outlaw-harness/../.agents/hooks.json",
        ).forEach { p -> assertNull(p, SafeAutoAllow.verdict("write_to_file", edit("write_to_file", p), "demo", r)) }
        listOf(
            "/workspace/outlaw-harness/escape" to "npm test", "/workspace/outlaw-harness/../demo" to "npm test",
            "/workspace/outlaw-harness" to "rm -rf ../demo", "/workspace/outlaw-harness" to "rm -rf /workspace/demo",
            "/workspace/outlaw-harness" to "cp ~/.ssh/id_rsa leak", "/workspace/outlaw-harness" to "echo \$HOME", "/workspace/outlaw-harness" to "cp /root/.outlaw/approval-hook.sh x",
        ).forEach { (cwd, c) -> assertNull("$cwd :: $c", SafeAutoAllow.verdict("run_command", runIn(cwd, c), "demo", r)) }
        assertNull("no resolver, no harness rule", SafeAutoAllow.verdict("run_command", runIn("/workspace/outlaw-harness", "npm test"), "demo"))
    }

    @Test fun modeStrictTurnsTheHarnessRuleOffToo() {
        harnessSetup()
        val dir = File(tmp, "approvals-h").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
        var strict = true
        val b = ApprovalBroker(dir, allowStore = File(tmp, "allow-h"), safeListOn = { !strict }, resolveGuestPath = resolver())
        request(dir, "h1", runIn("/workspace/outlaw-harness", "cat prompts/system.md"))
        b.pollOnce()
        assertNull("Mode strict on: a card", reply(dir, "h1"))
        strict = false
        request(dir, "h2", runIn("/workspace/outlaw-harness", "cat prompts/system.md"))
        b.pollOnce()
        assertEquals("allow", reply(dir, "h2")?.optString("decision"))
        b.stop()
    }
}
