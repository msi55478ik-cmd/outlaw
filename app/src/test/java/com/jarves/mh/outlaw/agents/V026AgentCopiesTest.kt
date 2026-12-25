package com.jarves.mh.outlaw.agents

import com.jarves.mh.outlaw.tool.AgentScope
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.6 item 1 (ORDERS_026: one git worktree per agent — scope = its worktree; compare / merge back on an explicit yes;
 * deleting the agent asks about the copy). Real git on the build box.
 */
class V026AgentCopiesTest {
    private fun repo(): Pair<HostLinuxExec, ExecDir> {
        val root = Files.createTempDirectory("v026copies").toFile()
        val home = File(root, "home").apply { mkdirs() }
        val proj = File(root, "projet").apply { mkdirs() }
        fun sh(vararg a: String) = ProcessBuilder(*a).directory(proj).redirectErrorStream(true)
            .also { it.environment()["HOME"] = home.absolutePath; it.environment()["GIT_CONFIG_NOSYSTEM"] = "1" }.start().apply { inputStream.readBytes(); waitFor() }
        sh("git", "init", "-q", "-b", "main")
        File(proj, "app.txt").writeText("bonjour\n")
        sh("git", "add", "-A"); sh("git", "-c", "user.name=P", "-c", "user.email=p@x", "commit", "-q", "-m", "init")
        return HostLinuxExec(home) to ExecDir(proj, proj.absolutePath)
    }

    @Test fun eachAgentGetsItsOwnCheckoutAndBranchHiddenFromTheProject() = runBlocking {
        val (exec, dir) = repo()
        val o = AgentCopies.create(exec, dir, "a1", "p1", "Jules Vérne")
        assertTrue(o.toString(), o is AgentCopies.Outcome.Done)
        val c = (o as AgentCopies.Outcome.Done).copy
        assertEquals(".outlaw/copies/jules-verne", c.rel)
        assertEquals("outlaw/jules-verne", c.branch)
        assertEquals("bonjour\n", File(dir.host, "${c.rel}/app.txt").readText())
        val status = exec.run(listOf("git", "status", "--porcelain"), dir).output
        assertFalse("the copy never shows in the project's own changes: $status", status.contains(".outlaw"))
        assertTrue("a second call opens the same copy", AgentCopies.create(exec, dir, "a1", "p1", "Jules Vérne") is AgentCopies.Outcome.Done)
        val mia = AgentCopies.create(exec, dir, "a2", "p1", "Mia") as AgentCopies.Outcome.Done
        assertTrue(File(dir.host, "${mia.copy.rel}/app.txt").isFile)
    }

    @Test fun aFolderWithoutGitIsSaidPlainly() = runBlocking {
        val root = Files.createTempDirectory("v026nogit").toFile()
        val o = AgentCopies.create(HostLinuxExec(File(root, "h").apply { mkdirs() }), ExecDir(root, root.absolutePath), "a", "p", "Jules")
        assertEquals(AgentCopies.Reason.NOT_A_REPO, (o as AgentCopies.Outcome.Failed).reason)
    }

    @Test fun compareThenMergeBringsTheAgentsWorkBackInOneMergeCommit() = runBlocking {
        val (exec, dir) = repo()
        val c = (AgentCopies.create(exec, dir, "a1", "p1", "Jules") as AgentCopies.Outcome.Done).copy
        File(dir.host, "${c.rel}/app.txt").writeText("bonjour\nau revoir\n")
        File(dir.host, "${c.rel}/neuf.txt").writeText("x\n")
        val before = AgentCopies.compare(exec, dir, c)!!
        assertEquals(0, before.ahead)
        assertEquals("work not committed yet is counted", 2, before.uncommitted)
        assertEquals("the project is untouched until the person says yes", "bonjour\n", File(dir.host, "app.txt").readText())
        val m = AgentCopies.merge(exec, dir, c, "Jules", "Travail de Jules")
        assertTrue(m.toString(), m is AgentCopies.Outcome.Merged)
        assertEquals("bonjour\nau revoir\n", File(dir.host, "app.txt").readText())
        assertTrue(File(dir.host, "neuf.txt").isFile)
        val log = exec.run(listOf("git", "log", "--format=%an|%s", "-3"), dir).output
        assertTrue("the work is committed in the agent's name: $log", log.contains("Jules|Travail de Jules"))
        assertTrue(AgentCopies.compare(exec, dir, c)!!.empty)
    }

    @Test fun aConflictIsUndoneAndItsFilesNamed() = runBlocking {
        val (exec, dir) = repo()
        val c = (AgentCopies.create(exec, dir, "a1", "p1", "Jules") as AgentCopies.Outcome.Done).copy
        File(dir.host, "${c.rel}/app.txt").writeText("version de Jules\n")
        File(dir.host, "app.txt").writeText("version de la personne\n")
        exec.run(listOf("git", "-c", "user.name=P", "-c", "user.email=p@x", "commit", "-qam", "perso"), dir)
        val m = AgentCopies.merge(exec, dir, c, "Jules", "Travail de Jules")
        assertEquals(listOf("app.txt"), (m as AgentCopies.Outcome.Conflict).files)
        assertEquals("version de la personne\n", File(dir.host, "app.txt").readText())
        assertFalse(File(dir.host, ".git/MERGE_HEAD").exists())
    }

    @Test fun removingTheCopyKeepsUnmergedWork() = runBlocking {
        val (exec, dir) = repo()
        val c = (AgentCopies.create(exec, dir, "a1", "p1", "Jules") as AgentCopies.Outcome.Done).copy
        File(dir.host, "${c.rel}/a.txt").writeText("a\n")
        exec.run(listOf("git", "add", "-A"), ExecDir(File(dir.host, c.rel), dir.guest + "/" + c.rel))
        exec.run(listOf("git", "-c", "user.name=J", "-c", "user.email=j@x", "commit", "-qm", "j"), ExecDir(File(dir.host, c.rel), dir.guest + "/" + c.rel))
        val r = AgentCopies.remove(exec, dir, c) as AgentCopies.Outcome.Removed
        assertTrue("an unmerged branch is kept", r.branchKept)
        assertFalse(File(dir.host, c.rel).exists())
        val d = (AgentCopies.create(exec, dir, "a2", "p1", "Mia") as AgentCopies.Outcome.Done).copy
        assertFalse("a merged (empty) branch goes", (AgentCopies.remove(exec, dir, d) as AgentCopies.Outcome.Removed).branchKept)
    }

    @Test fun theRunsScopeIsTheCopyNamedInTheBrief() {
        val c = AgentCopies.Copy("a1", "p1", ".outlaw/copies/jules", "outlaw/jules")
        val prompt = "Tu es Jules.\n" + AgentCopies.marker(c) + "\nFais l'écran."
        assertEquals(".outlaw/copies/jules", AgentCopies.rootIn(prompt))
        assertNull("only a copy folder, never anything wider", AgentCopies.rootIn("<outlaw-copy root=\"../..\" branch=\"x\"/>"))
        AgentCopies.bindRun("run-1", prompt)
        assertEquals(".outlaw/copies/jules", AgentCopies.runRoot("run-1"))
        assertNull(AgentCopies.runRoot("run-2"))
        val scope = AgentScope(root = ".outlaw/copies/jules")
        val ctx = com.jarves.mh.outlaw.tool.ToolContext("r", "p", "projet", File("/tmp/projet"), "/workspace/projet")
        fun call(path: String) = com.jarves.mh.outlaw.core.ToolCall("1", "read_file", org.json.JSONObject().put("path", path).toString())
        assertNull(scope.outside(call(".outlaw/copies/jules/app.txt"), ctx))
        assertNotNull("the project outside the copy is asked", scope.outside(call("app.txt"), ctx))
        assertNull("no copy: the whole project as before", AgentScope().outside(call("app.txt"), ctx))
    }

    @Test fun theStoreRemembersOneCopyPerAgentAndProject() {
        val st = AgentCopyStore(File(Files.createTempDirectory("v026store").toFile(), "copies.json"))
        val c = AgentCopies.Copy("a1", "p1", ".outlaw/copies/jules", "outlaw/jules", 5)
        st.put(c); st.put(c.copy(createdAt = 6))
        assertEquals(1, st.of("a1").size)
        assertEquals(6L, st.of("a1", "p1")!!.createdAt)
        st.drop(c)
        assertTrue(st.all().isEmpty())
    }
}
