package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * HF126 (SEC-P5d note, 20:36Z): without `filter.outlaw-hooks.required`, a clean filter that fails makes `git add` exit 0
 * and store .agents/hooks.json UNFILTERED, managed approval hook included (the root cause of the GitHookShieldTest flake).
 * With `required = true` the add fails and nothing is staged. Real git on the box.
 */
class Hf126GitHookShieldRequiredTest {
    private val tmp: File = Files.createTempDirectory("hf126shield").toFile()
    private val project = File(tmp, "demo").apply { mkdirs() }

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun run(vararg args: String): Pair<Int, String> {
        val p = ProcessBuilder(listOf("git", "-c", "user.name=T", "-c", "user.email=t@e.st", *args)).directory(project).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue("git timed out", p.waitFor(60, TimeUnit.SECONDS))
        return p.exitValue() to out
    }

    private fun gitAvailable() = runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false)

    @Test fun aFailingCleanFilterMakesGitAddFailAndStagesNothing() {
        assumeTrue(gitAvailable())
        assertEquals(0, run("init", "-q", "-b", "main").first)
        File(project, "README.md").writeText("hi\n")
        assertEquals(0, run("add", "-A").first); assertEquals(0, run("commit", "-qm", "init").first)
        val hooks = File(project, ".agents").mkdirs().let { File(project, ".agents/hooks.json") }.apply { writeText("{\"hooks\":{\"${ApprovalProtocol.HOOK_NAME}\":[]}}\n") }
        // own = true: the file is not excluded, only the filter protects it. The clean command always fails.
        assertTrue(GitHookShield.sync(hooks, managed = true, own = true, cleanCommand = "false"))
        assertTrue(File(project, ".git/config").readText().contains("required = true"))
        val (rc, out) = run("add", ".agents/hooks.json")
        assertNotEquals("git add must fail when the clean filter fails: $out", 0, rc)
        assertEquals("", run("diff", "--cached", "--name-only").second.trim())
    }

    @Test fun anOlderSectionWithoutRequiredIsRewritten() {
        assumeTrue(gitAvailable())
        assertEquals(0, run("init", "-q", "-b", "main").first)
        val cfg = File(project, ".git/config")
        cfg.appendText("[filter \"outlaw-hooks\"]\n\tclean = sh /old/hooks-clean.sh\n")
        val hooks = File(project, ".agents").mkdirs().let { File(project, ".agents/hooks.json") }.apply { writeText("{}\n") }
        assertTrue(GitHookShield.sync(hooks, managed = true, own = true, cleanCommand = "sh /x/hooks-clean.sh"))
        val text = cfg.readText()
        assertEquals(1, Regex("\\[filter \"outlaw-hooks\"\\]").findAll(text).count())
        assertTrue(text.contains("required = true"))
    }
}
