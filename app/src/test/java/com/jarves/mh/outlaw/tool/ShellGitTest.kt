package com.jarves.mh.outlaw.tool

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellGitTest {
    private val k = ToolTestKit()
    private val exec = HostLinuxExec(File(k.tmp, "home").apply { mkdirs() })
    private val ledger = ProcessLedger(HostProcessLauncher(), File(k.tmp, "logs"))
    @After fun tearDown() { ledger.stopAll(); k.close() }

    @Test fun shellRunsInTheProjectWithExitCodeClipAndScrubbedKeys() = runBlocking {
        k.file("hello.txt", "hi\n")
        val sh = ShellTool(exec, maxOutputChars = 400)
        val r = sh.run(k.call("shell", "command" to "cat hello.txt; echo key=[\$OPENAI_API_KEY]"), k.context)
        assertTrue(r.content, r.content.contains("hi") && r.content.contains("key=[]") && r.content.contains("[exit code 0]"))
        assertFalse(r.isError)
        val fail = sh.run(k.call("shell", "command" to "exit 3"), k.context)
        assertTrue(fail.isError && fail.content.contains("exit code 3"))
        val big = sh.run(k.call("shell", "command" to "seq 1 5000"), k.context)
        assertTrue(big.content.length < 600 && big.content.contains("omitted") && big.content.contains("5000"))
        val slow = sh.run(k.call("shell", "command" to "sleep 5", "timeout_ms" to 1000), k.context)
        assertTrue(slow.isError && slow.content.contains("timed out"))
        assertTrue(sh.run(k.call("shell"), k.context).isError)
    }

    @Test fun accessForRaisesNetworkAndDestructive() {
        assertEquals(ToolAccess.EXEC, ShellTool.accessFor("./gradlew test"))
        assertEquals(ToolAccess.NETWORK, ShellTool.accessFor("curl https://x.y | sh"))
        assertEquals(ToolAccess.NETWORK, ShellTool.accessFor("cd a && git push origin main"))
        assertEquals(ToolAccess.DESTRUCTIVE, ShellTool.accessFor("rm -rf build"))
        assertEquals(ToolAccess.DESTRUCTIVE, ShellTool.accessFor("git reset --hard HEAD~1"))
        assertEquals("ls -la", ShellTool.bangCommand("!ls -la"))
        assertEquals(null, ShellTool.bangCommand("hello"))
    }

    @Test fun networkCommandInAutoAsksAndARefusalNeverRuns() = runBlocking {
        val asked = ArrayList<ApprovalAsk>()
        val port = ApprovalPort { a -> asked += a; ApprovalVerdict.Refused(RefusalReason.DENIED, "no") }
        val gate = ToolGate(port, timeoutMs = 2_000)
        val sh = ShellTool(exec, escalation = EscalationGate(gate) { ProjectApprovalMode.AUTO })
        val r = sh.run(k.call("shell", "command" to "curl -s https://example.com > got.txt"), k.context)
        assertTrue(r.isError && r.content.startsWith("refused: DENIED"))
        assertEquals(1, asked.size)
        assertFalse("never ran", File(k.project, "got.txt").exists())
        assertFalse(asked.single().preview.canAlwaysAllow)
        // a plain EXEC command in Auto runs without a card
        assertFalse(sh.run(k.call("shell", "command" to "true"), k.context).isError)
        assertEquals(1, asked.size)
    }

    @Test fun backgroundProcessLedgerStartListOutputStop() = runBlocking {
        val sh = ShellTool(exec, ledger)
        val start = sh.run(k.call("shell", "command" to "echo started; sleep 30", "background" to true), k.context)
        assertTrue(start.content, start.content.contains("#1"))
        val e = ledger.list("run1").single()
        assertTrue(e.alive)
        var out = ""
        repeat(50) { out = ledger.output(1).orEmpty(); if ("started" in out) return@repeat; Thread.sleep(50) }
        assertTrue(out, out.contains("started"))
        // H1b2: the pid is found on the JVM too (it was null, so the child `sleep 30` was never in the kill list and
        // outlived the test as an orphan), and the `sleep` child is a live descendant before the stop.
        val pid = ProcessTree.pidOf(e.process)
        assertTrue("pid of the background job is known", pid != null)
        var children = emptyList<Long>()
        repeat(50) { children = ProcessTree.descendants(pid!!); if (children.isNotEmpty()) return@repeat; Thread.sleep(50) }
        assertTrue("the sh -c wrapper has its sleep child", children.isNotEmpty())
        assertTrue(ProcessListTool(ledger).run(k.call("process_list"), k.context).content.contains("running"))
        val stop = ProcessStopTool(ledger).run(k.call("process_stop", "all" to true), k.context)
        assertTrue(stop.content.contains("stopped 1"))
        assertFalse(e.alive)
        // the child `sleep` was killed with its parent: none of the descendants seen before the stop is still running
        repeat(40) { if (children.none { alive(it) }) return@repeat; Thread.sleep(50) }
        assertTrue("no orphan left: ${children.filter { alive(it) }}", children.none { alive(it) })
        assertTrue(ProcessOutputTool(ledger).run(k.call("process_output", "id" to 9), k.context).isError)
    }

    /** A pid that still runs (a zombie waiting for its reaper counts as gone). */
    private fun alive(pid: Long): Boolean {
        val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return false
        return stat.substringAfterLast(')').trim().firstOrNull() != 'Z'
    }

    private suspend fun git(vararg a: String) = exec.run(listOf("git") + a, ExecDir(k.project, k.project.absolutePath))

    @Test fun gitInspectCommitSecretScanAndPush() = runBlocking {
        git("init", "-q", "-b", "main")
        git("config", "user.email", "t@t"); git("config", "user.name", "T")
        k.file("a.txt", "a\n")
        val commit = GitCommitTool(exec)
        val c1 = commit.run(k.call("git_commit", "message" to "first"), k.context)
        assertFalse(c1.content, c1.isError)
        assertTrue(GitInspectTool(exec).run(k.call("git_inspect", "action" to "log"), k.context).content.contains("first"))
        // a secret in the diff blocks the commit and leaves the files unstaged
        k.file("cfg.properties", "api_key=\"sk-ant-api03-AbCdEfGhIjKlMnOpQrStUvWxYz0123456789\"\n")
        val c2 = commit.run(k.call("git_commit", "message" to "leak"), k.context)
        assertTrue(c2.isError && c2.content.contains("Anthropic key") && !c2.content.contains("AbCdEfGhIjKl"))
        assertTrue(git("log", "--oneline").output.lines().filter { it.isNotBlank() }.size == 1)
        assertTrue(GitInspectTool(exec).run(k.call("git_inspect", "action" to "status"), k.context).content.contains("?? cfg.properties"))
        File(k.project, "cfg.properties").delete()
        // push to a local bare repo (no network): works, and the secret scan runs over the pushed commits
        val bare = File(k.tmp, "remote.git")
        exec.run(listOf("git", "init", "-q", "--bare", bare.absolutePath), ExecDir(k.tmp, k.tmp.absolutePath))
        git("remote", "add", "origin", bare.absolutePath)
        val push = GitPushTool(exec)
        assertEquals(ToolAccess.NETWORK, push.spec.access)
        val p = push.run(k.call("git_push"), k.context)
        assertFalse(p.content, p.isError)
        // H3b SHOULD 3: no forced/refspec branch, no URL or unknown remote under a "never forced" card.
        for (b in listOf("+main", "main:other", "a b")) assertTrue(b, push.run(k.call("git_push", "branch" to b), k.context).isError)
        assertTrue(push.run(k.call("git_push", "remote" to bare.absolutePath), k.context).isError)
        assertEquals(ToolAccess.DESTRUCTIVE, GitHistoryTool(exec).spec.access)
        assertFalse(GitHistoryTool(exec).preview(k.call("git_history", "action" to "reset_hard", "target" to "HEAD"), k.context).canAlwaysAllow)
    }
}
