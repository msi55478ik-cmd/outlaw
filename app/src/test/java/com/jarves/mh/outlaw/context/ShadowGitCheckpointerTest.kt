package com.jarves.mh.outlaw.context

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShadowGitCheckpointerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun project(): File = File(tmp.root, "proj").apply { mkdirs() }

    private fun put(dir: File, path: String, text: String) = File(dir, path).apply { parentFile?.mkdirs() }.writeText(text)

    @Test
    fun snapshotRewindRoundTripNeverTouchesThePersonsGit() = runBlocking {
        assumeTrue(ContextTestSupport.hasGit())
        val dir = ContextTestSupport.repo(project(), mapOf("src/A.kt" to "class A", "README.md" to "v1"))
        val personLog = ContextTestSupport.git(dir, "log", "--oneline").second
        put(dir, "node_modules/dep/index.js", "dep v1")
        val personStatusBefore = ContextTestSupport.git(dir, "status", "--porcelain").second
        val c = ContextTestSupport.ctx(dir)
        val cp = ShadowGitCheckpointer(File(tmp.root, "shadow"))

        val first = cp.snapshot(c, "avant l'étape 1")
        assertTrue(first.id.startsWith(ShadowGitCheckpointer.GIT_PREFIX))
        // The agent edits, creates and deletes; a dependency folder changes too (not ours to restore).
        put(dir, "src/A.kt", "class A { fun broken() }")
        put(dir, "src/new/B.kt", "class B")
        File(dir, "README.md").delete()
        put(dir, "node_modules/dep/index.js", "dep v2")
        val second = cp.snapshot(c, "avant l'étape 2")
        assertEquals(listOf("A\tsrc/new/B.kt", "D\tREADME.md", "M\tsrc/A.kt").sorted(), cp.diff(c, first).sorted())
        assertTrue(cp.patch(c, first).contains("+class A { fun broken() }"))

        val changed = cp.restore(c, first)
        assertEquals(listOf("README.md", "src/A.kt", "src/new/B.kt"), changed)
        assertEquals("class A", File(dir, "src/A.kt").readText())
        assertEquals("v1", File(dir, "README.md").readText())
        assertFalse(File(dir, "src/new/B.kt").exists())
        assertFalse("empty folder left by the created file is pruned", File(dir, "src/new").exists())
        assertEquals("dep v2", File(dir, "node_modules/dep/index.js").readText())
        // The person's own repository is exactly as before.
        assertEquals(personLog, ContextTestSupport.git(dir, "log", "--oneline").second)
        assertEquals(personStatusBefore, ContextTestSupport.git(dir, "status", "--porcelain").second)

        // Newest first, and the rewind saved « avant retour » so it can be undone.
        val list = cp.list(c)
        assertEquals(3, list.size)
        assertTrue(list.first().label.startsWith("avant retour"))
        assertTrue(second.id in list.map { it.id })
        cp.restore(c, list.first())
        assertEquals("class A { fun broken() }", File(dir, "src/A.kt").readText())
        assertTrue(File(dir, "src/new/B.kt").isFile)
        assertFalse(File(dir, "README.md").exists())
    }

    @Test
    fun aFileTheShadowNeverStoredIsNeverDeleted() = runBlocking {
        assumeTrue(ContextTestSupport.hasGit())
        val dir = project()
        put(dir, "a.txt", "1")
        val c = ContextTestSupport.ctx(dir)
        val cp = ShadowGitCheckpointer(File(tmp.root, "shadow"))
        val ref = cp.snapshot(c, "one")
        put(dir, "build/out.bin", "generated")
        put(dir, "a.txt", "2")
        assertEquals(listOf("a.txt"), cp.restore(c, ref))
        assertEquals("1", File(dir, "a.txt").readText())
        assertEquals("generated", File(dir, "build/out.bin").readText())
    }

    @Test
    fun withoutGitTheCheckpointStoreTakesOver() = runBlocking {
        val noGit = object : GitExec {
            override suspend fun available(): Boolean = false
            override suspend fun run(args: List<String>, cwd: File, gitDir: File?, workTree: File?, env: Map<String, String>): GitResult =
                error("must not run git")
        }
        val dir = project()
        put(dir, "a.txt", "one")
        val c = ContextTestSupport.ctx(dir)
        val cp = ShadowGitCheckpointer(File(tmp.root, "shadow"), git = noGit)
        val ref = cp.snapshot(c, "before")
        assertTrue(ref.id.startsWith(ShadowGitCheckpointer.STORE_PREFIX))
        put(dir, "a.txt", "two")
        put(dir, "b.txt", "new")
        assertEquals(listOf(ref.id), cp.list(c).map { it.id })
        val changed = cp.restore(c, ref)
        assertTrue(changed.containsAll(listOf("a.txt", "b.txt")))
        assertEquals("one", File(dir, "a.txt").readText())
        assertFalse(File(dir, "b.txt").exists())
    }

    @Test
    fun slugsAreSafe() {
        assertEquals("my_app_.x", ShadowGitCheckpointer.safeSlug("my app/.x"))
        assertEquals("project", ShadowGitCheckpointer.safeSlug("..."))
    }

    /** RV-H5 S3: an index.lock left by a killed git does not turn every later checkpoint into the fallback store. */
    @Test
    fun aStaleIndexLockIsCleared() = runBlocking {
        assumeTrue(ContextTestSupport.hasGit())
        val dir = project()
        put(dir, "a.txt", "1")
        val c = ContextTestSupport.ctx(dir)
        val cp = ShadowGitCheckpointer(File(tmp.root, "shadow"))
        val first = cp.snapshot(c, "one")
        assertTrue(first.id.startsWith(ShadowGitCheckpointer.GIT_PREFIX))
        File(cp.gitDir(c), "index.lock").writeText("")
        put(dir, "a.txt", "2")
        val second = cp.snapshot(c, "two")
        assertTrue(second.id, second.id.startsWith(ShadowGitCheckpointer.GIT_PREFIX))
        assertEquals(listOf("a.txt"), cp.restore(c, first))
        assertEquals("1", File(dir, "a.txt").readText())
    }
}
