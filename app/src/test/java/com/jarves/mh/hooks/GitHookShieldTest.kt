package com.jarves.mh.hooks

import com.jarves.mh.tools.HookEvent
import com.jarves.mh.tools.HookRule
import com.jarves.mh.tools.ToolResult
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 0.4 L8: the managed approval hook never reaches a commit — real git on the box. */
class GitHookShieldTest {
    private val tmp: File = Files.createTempDirectory("l8shield").toFile()
    private val home = File(tmp, "home").apply { mkdirs() }
    private val project = File(tmp, "workspace/demo").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hooksFile = File(project, ".agents/hooks.json")

    @After fun tearDown() { scope.cancel(); tmp.deleteRecursively() }

    private fun git(vararg args: String, dir: File = project): String {
        val p = ProcessBuilder(listOf("git", "-c", "user.name=T", "-c", "user.email=t@e.st", *args))
            .directory(dir).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue("git timed out", p.waitFor(60, TimeUnit.SECONDS))
        assertEquals("git ${args.joinToString(" ")}: $out", 0, p.exitValue())
        return out
    }

    private fun gitAvailable() = runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false)

    private fun repo(): AgyHooksRepository {
        val r = AgyHooksRepository("demo", project, { home }, ApprovalBroker(File(home, ApprovalProtocol.HOME_DIR)), scope,
            gitCleanCommand = "sh " + File(home, GitHookShield.HOME_CLEAN_SCRIPT).absolutePath)
        runBlocking { r.refresh() }
        return r
    }

    private fun initRepo() {
        git("init", "-q", "-b", "main")
        File(project, "README.md").writeText("hi\n")
        git("add", "-A"); git("commit", "-qm", "init")
    }

    @Test fun untrackedManagedOnlyFileIsExcluded() {
        assumeTrue(gitAvailable())
        initRepo()
        val r = repo()
        assertTrue(runBlocking { r.setApprovalMode(true) } is ToolResult.Ok)
        assertTrue(hooksFile.readText().contains(ApprovalProtocol.HOOK_NAME))
        assertEquals("", git("status", "--porcelain", "--untracked-files=all"))
        File(project, "app.txt").writeText("x\n")
        git("add", "-A"); git("commit", "-qm", "work")
        assertFalse(git("ls-tree", "-r", "--name-only", "HEAD").contains(".agents/hooks.json"))
        assertTrue(File(project, ".git/info/exclude").readText().contains("/.agents/hooks.json"))
        // Switching it off removes our lines again.
        assertTrue(runBlocking { r.setApprovalMode(false) } is ToolResult.Ok)
        assertFalse(File(project, ".git/info/exclude").readText().contains(GitHookShield.BEGIN))
        assertFalse(File(project, ".git/info/attributes").readText().contains(GitHookShield.FILTER))
    }

    @Test fun ownHooksAreCommittedWithoutTheManagedOne() {
        assumeTrue(gitAvailable())
        initRepo()
        val r = repo()
        assertTrue(runBlocking { r.addRule(HookRule(id = "", event = HookEvent.STOP, command = "echo done")) } is ToolResult.Ok)
        assertTrue(runBlocking { r.setApprovalMode(true) } is ToolResult.Ok)
        // The file is not excluded any more (it carries the person's hook)…
        assertTrue(git("status", "--porcelain", "--untracked-files=all").contains(".agents/hooks.json"))
        git("add", "-A"); git("commit", "-qm", "hooks")
        val committed = git("show", "HEAD:.agents/hooks.json")
        val parsed = JSONObject(committed)
        assertFalse(committed, parsed.has(ApprovalProtocol.HOOK_NAME))
        assertTrue(committed, committed.contains("echo done"))
        // …the working copy keeps the approval hook, and git sees no change.
        assertTrue(JSONObject(hooksFile.readText()).has(ApprovalProtocol.HOOK_NAME))
        assertEquals("", git("status", "--porcelain"))
    }

    @Test fun alreadyTrackedFileLosesTheManagedHookOnNextCommit() {
        assumeTrue(gitAvailable())
        initRepo()
        // An earlier Outlaw (0.4 before L8) left the hook in a committed file.
        val r = repo()
        assertTrue(runBlocking { r.setApprovalMode(true) } is ToolResult.Ok)
        File(project, ".git/info/exclude").writeText("")
        File(project, ".git/info/attributes").delete()
        git("add", "-f", ".agents/hooks.json"); git("commit", "-qm", "leak")
        assertTrue(git("show", "HEAD:.agents/hooks.json").contains(ApprovalProtocol.HOOK_NAME))
        // Opening the hooks screen (refresh) re-applies the shield; git add now stores it clean.
        repo()
        git("add", "--renormalize", ".")
        assertTrue(git("diff", "--cached", "--stat").contains("hooks.json"))
        git("commit", "-qm", "clean")
        val committed = git("show", "HEAD:.agents/hooks.json")
        assertFalse(committed, committed.contains(ApprovalProtocol.HOOK_NAME))
        JSONObject(committed)
        assertTrue(hooksFile.readText().contains(ApprovalProtocol.HOOK_NAME))
    }

    @Test fun agentCommitsInASubdirectoryProjectStayClean() {
        assumeTrue(gitAvailable())
        // The project is a folder inside a bigger repository: paths are relative to its root.
        val root = File(tmp, "workspace")
        git("init", "-q", "-b", "main", dir = root)
        File(project, "a.txt").writeText("a\n")
        val r = repo()
        assertTrue(runBlocking { r.setApprovalMode(true) } is ToolResult.Ok)
        git("add", "-A", dir = root); git("commit", "-qm", "c", dir = root)
        assertFalse(git("ls-tree", "-r", "--name-only", "HEAD", dir = root).contains("hooks.json"))
        assertTrue(File(root, ".git/info/exclude").readText().contains("/demo/.agents/hooks.json"))
    }

    @Test fun noRepositoryIsLeftAlone() {
        val r = repo()
        assertTrue(runBlocking { r.setApprovalMode(true) } is ToolResult.Ok)
        assertFalse(File(project, ".git").exists())
        assertFalse(File(tmp, ".git").exists())
    }

    @Test fun cleanScriptHandlesEveryPosition() {
        assumeTrue(gitAvailable())
        val script = File(tmp, "clean.sh").apply { writeText(GitHookShield.CLEAN_SCRIPT) }
        fun clean(input: String): String {
            val p = ProcessBuilder("sh", script.absolutePath).start()
            p.outputStream.use { it.write(input.toByteArray()) }
            val out = p.inputStream.bufferedReader().readText()
            assertTrue(p.waitFor(20, TimeUnit.SECONDS))
            return out
        }
        val managed = JSONObject().put("PreToolUse", org.json.JSONArray().put(JSONObject().put("matcher", "*")))
        val own = JSONObject().put("Stop", org.json.JSONArray().put(JSONObject().put("command", "echo hi")))
        for (order in listOf(listOf("a", ApprovalProtocol.HOOK_NAME), listOf(ApprovalProtocol.HOOK_NAME, "a"), listOf(ApprovalProtocol.HOOK_NAME))) {
            // Build in a fixed key order the way HooksJson writes it (two-space indent).
            val text = buildString {
                append("{\n")
                order.forEachIndexed { i, k ->
                    val v = (if (k == "a") own else managed).toString(2).replace("\n", "\n  ")
                    append("  \"").append(k).append("\": ").append(v)
                    append(if (i < order.size - 1) ",\n" else "\n")
                }
                append("}\n")
            }
            val out = JSONObject(clean(text))
            assertFalse(out.has(ApprovalProtocol.HOOK_NAME))
            assertEquals("a" in order, out.has("a"))
        }
        // Unknown shapes pass through.
        assertEquals("[1, 2]\n", clean("[1, 2]\n"))
        // HooksJson's own output.
        val root = JSONObject().put(ApprovalProtocol.HOOK_NAME, managed).put("mine", own)
        val out = JSONObject(clean(HooksJson.write(root)))
        assertEquals(listOf("mine"), out.keys().asSequence().toList())
    }

    @Test fun blocksAreIdempotentAndKeepOtherLines() {
        val f = File(tmp, "exclude").apply { writeText("# git ls-files --others\n*.log\n") }
        GitHookShield.writeBlock(f, listOf("/x"))
        GitHookShield.writeBlock(f, listOf("/x"))
        assertEquals(1, Regex(Regex.escape(GitHookShield.BEGIN)).findAll(f.readText()).count())
        assertTrue(f.readText().startsWith("# git ls-files --others\n*.log\n"))
        GitHookShield.writeBlock(f, emptyList())
        assertEquals("# git ls-files --others\n*.log\n", f.readText())
    }
}
