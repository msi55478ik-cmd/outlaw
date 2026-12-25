package com.jarves.mh.git

import com.jarves.mh.tools.GitFileStatus
import com.jarves.mh.tools.GitSyncEvent
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.tools.ToolResult
import com.jarves.mh.tools.errorOrNull
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.HostLinuxExec
import com.jarves.mh.tools.valueOrNull
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixture parsing plus real git on the build box (temp repos, a local bare remote). */
class LinuxGitRepositoryTest {
    private val tmp: File = Files.createTempDirectory("l7git").toFile()
    private val home = File(tmp, "home").apply { mkdirs() }
    private val work = File(tmp, "work").apply { mkdirs() }
    private val exec = HostLinuxExec(home)
    private val repo = LinuxGitRepository(exec, ExecDir(work, work.absolutePath), identity = { "Awa Koné" to "awa@example.ci" })

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun sh(dir: File, vararg cmd: String): String {
        val p = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(true)
        p.environment()["HOME"] = home.absolutePath
        val proc = p.start()
        val out = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { "${cmd.joinToString(" ")}: $out" }
        return out
    }

    @Test fun parsesPorcelainV2Fixture() {
        val z = listOf(
            "# branch.oid 1234567890abcdef1234567890abcdef12345678",
            "# branch.head main",
            "# branch.upstream origin/main",
            "# branch.ab +2 -1",
            "1 M. N... 100644 100644 100644 aaa bbb src/app.kt",
            "1 .M N... 100644 100644 100644 aaa aaa README.md",
            "1 MM N... 100644 100644 100644 aaa bbb both.txt",
            "2 R. N... 100644 100644 100644 aaa aaa R100 new name.txt", "old name.txt",
            "u UU N... 100644 100644 100644 100644 aaa bbb ccc conflict.kt",
            "? notes/é todo.md",
        ).joinToString("\u0000") + "\u0000"
        val numUnstaged = GitParsing.parseNumStat("3\t1\tREADME.md\u00001\t1\tboth.txt\u0000")
        val s = GitParsing.parseStatus(z, numUnstaged, emptyMap())
        assertEquals("main", s.branch)
        assertEquals("origin/main", s.upstream)
        assertEquals(2, s.ahead)
        assertEquals(1, s.behind)
        assertTrue(s.conflicted)
        assertEquals(listOf("src/app.kt", "both.txt", "new name.txt"), s.staged.map { it.path })
        assertEquals("old name.txt", s.staged.single { it.status == GitFileStatus.RENAMED }.oldPath)
        val readme = s.unstaged.single { it.path == "README.md" }
        assertEquals(3, readme.additions)
        assertEquals(1, readme.deletions)
        assertEquals(GitFileStatus.UNTRACKED, s.unstaged.single { it.path == "notes/é todo.md" }.status)
        val detached = GitParsing.parseStatus("# branch.oid abcdef1234567\u0000# branch.head (detached)\u0000")
        assertEquals(null, detached.branch)
        assertEquals("abcdef1", detached.detachedAt)
    }

    @Test fun parsesProgressLogBranchesAndRenamedNumstat() {
        assertEquals("Receiving objects" to 45, GitParsing.parseProgress("Receiving objects:  45% (9/20), 1.2 MiB | 300 KiB/s"))
        assertEquals("Compressing objects" to 100, GitParsing.parseProgress("remote: Compressing objects: 100% (3/3), done."))
        assertEquals(null, GitParsing.parseProgress("To github.com:a/b.git"))
        val log = GitParsing.parseLog("a".repeat(40) + "\u001fFix: a|b\u001fAwa\u001f1700000000\u001e\n")
        assertEquals(1_700_000_000_000L, log.single().timeMillis)
        assertEquals("Fix: a|b", log.single().subject)
        val b = GitParsing.parseBranches("*\trefs/heads/main\n \trefs/heads/dev\n \trefs/remotes/origin/HEAD\n \trefs/remotes/origin/dev\n")
        assertEquals(listOf("main", "dev", "origin/dev"), b.map { it.name })
        assertTrue(b[0].current)
        assertTrue(b[2].remote)
        assertEquals(2, GitParsing.parseNumStat("1\t2\t\u0000old.txt\u0000new.txt\u0000").getValue("new.txt").deletions)
    }

    @Test fun classifiesTypedErrors() {
        fun k(s: String, code: Int = 1) = GitParsing.classify(s, code).kind
        assertEquals(ToolErrorKind.AUTH_REQUIRED, k("fatal: could not read Username for 'https://github.com': terminal prompts disabled"))
        assertEquals(ToolErrorKind.AUTH_REQUIRED, k("fatal: unable to access 'https://x/': The requested URL returned error: 403"))
        assertEquals(ToolErrorKind.NETWORK, k("fatal: unable to access 'https://github.com/a/b/': Could not resolve host: github.com"))
        assertEquals(ToolErrorKind.GIT_REJECTED, k(" ! [rejected]        main -> main (fetch first)\nerror: failed to push some refs"))
        assertEquals(ToolErrorKind.GIT_CONFLICT, k("CONFLICT (content): Merge conflict in a.txt\nAutomatic merge failed; fix conflicts"))
        assertEquals(ToolErrorKind.GIT_NO_REMOTE, k("fatal: No configured push destination."))
        assertEquals(ToolErrorKind.GIT_NOT_A_REPO, k("fatal: not a git repository (or any of the parent directories): .git", 128))
        assertEquals(ToolErrorKind.GIT_NOTHING_TO_COMMIT, k("On branch main\nnothing to commit, working tree clean"))
        assertEquals(ToolErrorKind.TIMEOUT, GitParsing.classify("", 124, timedOut = true).kind)
    }

    @Test fun realGitStatusDiffStageCommitLog() = runBlocking {
        assertEquals(ToolErrorKind.GIT_NOT_A_REPO, repo.status().errorOrNull()?.kind)
        sh(work, "git", "init", "-q", "-b", "main")
        File(work, "a.txt").writeText("one\n")
        var s = repo.status().valueOrNull()!!
        assertEquals("main", s.branch)
        assertFalse(s.hasRemote)
        assertEquals(GitFileStatus.UNTRACKED, s.files.single().status)
        assertTrue(repo.diff("a.txt", staged = false).valueOrNull()!!.contains("+one"))
        // Unborn branch: unstage falls back to rm --cached.
        s = repo.stage(listOf("a.txt")).valueOrNull()!!
        assertEquals(GitFileStatus.ADDED, s.staged.single().status)
        s = repo.unstage(listOf("a.txt")).valueOrNull()!!
        assertTrue(s.staged.isEmpty())
        repo.stage(listOf("a.txt"))
        assertTrue(repo.log().valueOrNull()!!.isEmpty())
        val c = repo.commit("Premier commit").valueOrNull()
        assertNotNull(c)
        assertEquals("Premier commit", c!!.subject)
        assertEquals("Awa Koné", c.author)
        assertEquals(ToolErrorKind.GIT_NOTHING_TO_COMMIT, repo.commit("vide").errorOrNull()?.kind)
        File(work, "a.txt").writeText("one\ntwo\n")
        s = repo.status().valueOrNull()!!
        val m = s.unstaged.single()
        assertEquals(GitFileStatus.MODIFIED, m.status)
        assertEquals(1, m.additions)
        repo.stage(listOf("a.txt"))
        assertTrue(repo.diff("a.txt", staged = true).valueOrNull()!!.contains("+two"))
        repo.commit("Deuxième")
        assertEquals(listOf("Deuxième", "Premier commit"), repo.log(10).valueOrNull()!!.map { it.subject })
        assertEquals(2, repo.state.value.history.size)
        sh(work, "git", "branch", "dev")
        assertEquals(setOf("main", "dev"), repo.branches().valueOrNull()!!.map { it.name }.toSet())
        assertEquals("dev", repo.checkout("dev").valueOrNull()!!.branch)
    }

    @Test fun realGitPushPullWithProgressAndTypedFailures() = runBlocking {
        val bare = File(tmp, "remote.git").apply { mkdirs() }
        sh(bare, "git", "init", "-q", "--bare", "-b", "main")
        sh(work, "git", "init", "-q", "-b", "main")
        sh(work, "git", "config", "user.email", "me@example.ci")
        sh(work, "git", "config", "user.name", "Me")
        // No remote: push fails as NO_REMOTE before running anything.
        File(work, "a.txt").writeText("a\n")
        repo.stage(listOf("a.txt")); repo.commit("a")
        val noRemote = repo.push().toList()
        assertEquals(ToolErrorKind.GIT_NO_REMOTE, (noRemote.last() as GitSyncEvent.Failed).error.kind)
        sh(work, "git", "remote", "add", "origin", bare.absolutePath)
        // First push has no upstream: pushed with -u to the first remote.
        val pushed = repo.push().toList()
        assertTrue(pushed.first() is GitSyncEvent.Progress)
        val done = pushed.last() as GitSyncEvent.Done
        assertEquals("origin/main", done.status.upstream)
        assertEquals(0, done.status.ahead)
        // Someone else pushes; our push is rejected, then pull merges it.
        val other = File(tmp, "other")
        sh(tmp, "git", "clone", "-q", bare.absolutePath, other.absolutePath)
        sh(other, "git", "-c", "user.email=o@x", "-c", "user.name=O", "commit", "-q", "--allow-empty", "-m", "theirs")
        sh(other, "git", "push", "-q")
        File(work, "b.txt").writeText("b\n")
        repo.stage(listOf("b.txt")); repo.commit("ours")
        val rejected = repo.push().toList().last() as GitSyncEvent.Failed
        assertEquals(ToolErrorKind.GIT_REJECTED, rejected.error.kind)
        assertEquals(ToolErrorKind.GIT_REJECTED, repo.state.value.error?.kind)
        repo.dismissError()
        val pulled = repo.pull().toList().last()
        assertTrue("pull: $pulled", pulled is GitSyncEvent.Done)
        assertTrue(repo.state.value.history.any { it.subject == "theirs" })
        assertTrue(repo.push().toList().last() is GitSyncEvent.Done)
        // Conflict on pull.
        File(other, "c.txt").writeText("theirs\n")
        sh(other, "git", "pull", "-q", "--no-rebase")
        sh(other, "git", "add", "c.txt"); sh(other, "git", "-c", "user.email=o@x", "-c", "user.name=O", "commit", "-q", "-m", "c theirs"); sh(other, "git", "push", "-q")
        File(work, "c.txt").writeText("ours\n")
        repo.stage(listOf("c.txt")); repo.commit("c ours")
        val conflict = repo.pull().toList().last() as GitSyncEvent.Failed
        assertEquals(ToolErrorKind.GIT_CONFLICT, conflict.error.kind)
        assertTrue(repo.status().valueOrNull()!!.conflicted)
    }

    @Test fun unavailableLinuxIsTyped() = runBlocking {
        exec.installed = false
        assertEquals(ToolErrorKind.RUNTIME_UNAVAILABLE, repo.status().errorOrNull()?.kind)
        assertTrue(repo.pull().toList().single() is GitSyncEvent.Failed)
        Unit
    }
}
