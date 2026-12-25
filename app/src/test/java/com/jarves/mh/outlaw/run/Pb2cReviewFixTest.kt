package com.jarves.mh.outlaw.run

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** PB2c: RV-PB2 MUST-1 and SHOULDs 1-3. Every test here fails on pb2 @3bd2524. */
class Pb2cReviewFixTest {

    @get:Rule val tmp = TemporaryFolder()

    /** MUST-1: an `&&` inside quotes (another program's argument) is never cut out — the whole command runs. */
    @Test fun mustOne_quotedOrEscapedCommands_runWhole() {
        listOf(
            "ssh box \"cd app && npm ci && make\"",
            "docker run img sh -c 'cd /a && npm ci && npm test'",
            "echo \"x && npm ci && y\"",
            "npm ci && echo a\\ b",
            "npm ci && echo \$HOME",
        ).forEach { assertNull(it, EnvSnapshot.splitInstall(it)) }
        assertEquals(EnvSnapshot.Companion.InstallSplit("npm ci", "npm test"), EnvSnapshot.splitInstall("npm ci && npm test"))
    }

    /** SHOULD-1: a cd before an install points at a folder the restore did not cover. */
    @Test fun shouldOne_cdBeforeAnInstall_runsWhole() {
        assertNull(EnvSnapshot.splitInstall("cd web && npm ci"))
        assertNull(EnvSnapshot.splitInstall("pushd web && npm ci && npm test"))
        assertNull(EnvSnapshot.splitInstall("npm ci && cd web && npm ci"))
        assertEquals(EnvSnapshot.Companion.InstallSplit("npm ci", "cd web && npm test"), EnvSnapshot.splitInstall("npm ci && cd web && npm test"))
    }

    /** SHOULD-1: `npm install -D typescript` adds a package — not a plain install, never skipped on 4G. */
    @Test fun shouldOne_installWithAPackageAnywhere_isNotAPlainInstall() {
        listOf("npm install -D typescript", "npm i --save-dev @types/node", "pnpm install -D vite", "npm install --prefix web")
            .forEach { assertFalse(it, EnvSnapshot.isInstall(it)); assertNull(it, EnvSnapshot.splitInstall(it)) }
        listOf("npm install", "npm install --no-audit", "npm ci --omit=dev", "npm i && npm test", "pnpm install --frozen-lockfile", "cd app && npm i")
            .forEach { assertTrue(it, EnvSnapshot.isInstall(it)) }
    }

    /** SHOULD-2: a word delivered while its run was retired leaves no stale mark that would retire the run's next words. */
    @Test fun shouldTwo_deliveredWhileRetired_leavesNoStaleRetireMark() = runBlocking {
        val q = OfflineQueue(File(tmp.root, "offline.json"))
        q.enqueue("r", "c", "one")
        assertEquals(1, q.flush { q.retire("r", false); true })
        assertTrue(q.items.value.isEmpty())
        assertTrue(q.undelivered.value.isEmpty())
        q.enqueue("r", "c", "two")
        assertEquals(0, q.flush { false })
        assertEquals(listOf("two"), q.items.value.map { it.text })
        assertTrue(q.undelivered.value.isEmpty())
    }

    /** SHOULD-3: forget() deletes the store without following a link out of it. */
    @Test fun shouldThree_forget_doesNotFollowALinkOutOfTheStore() {
        val root = File(tmp.root, "store")
        val env = EnvSnapshot(root)
        val p = nodeProject("a")
        assertTrue(env.capture(p))
        val keep = outsideFile()
        Files.createSymbolicLink(File(storeOf(root, p), "link").toPath(), keep.parentFile!!.toPath())
        env.forget(p)
        assertFalse(env.hasSnapshot(p))
        assertTrue(keep.isFile)
    }

    /** SHOULD-3: sweepOrphans() follows no link, and keeps a project whose volume is not there right now. */
    @Test fun shouldThree_sweepOrphans_noFollow_andKeepsAnUnmountedProject() {
        val root = File(tmp.root, "store")
        val env = EnvSnapshot(root)
        val gone = nodeProject("gone")
        val ext = nodeProject("ext")
        assertTrue(env.capture(gone)); assertTrue(env.capture(ext))
        val goneStore = storeOf(root, gone)
        val extStore = storeOf(root, ext)
        val keep = outsideFile()
        Files.createSymbolicLink(File(goneStore, "link").toPath(), keep.parentFile!!.toPath())
        File(extStore, EnvSnapshot.PROJECT_FILE).writeText("/nonexistent-volume-pb2c/ext")
        assertTrue(gone.deleteRecursively())
        env.sweepOrphans()
        assertFalse(goneStore.exists())
        assertTrue(keep.isFile)
        assertTrue(extStore.isDirectory)
    }

    private fun outsideFile(): File = File(File(tmp.root, "outside").apply { mkdirs() }, "keep.txt").apply { writeText("k") }

    private fun storeOf(root: File, p: File): File = root.listFiles().orEmpty().first { d ->
        File(d, EnvSnapshot.PROJECT_FILE).let { it.isFile && it.readText().trim().endsWith("/" + p.name) }
    }

    private fun nodeProject(name: String): File {
        val p = File(tmp.root, name).apply { mkdirs() }
        File(p, "package-lock.json").writeText("""{"name":"$name"}""")
        File(p, "node_modules/dep").apply { mkdirs() }.let { File(it, "i.js").writeText(name) }
        return p
    }
}
