package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F4 « Réinitialiser Linux »: the root goes, the projects stay, no link is followed, errors are reported. */
class LinuxResetTest {
    private val files: File = Files.createTempDirectory("lxreset").toFile()
    private val runtime = File(files, "runtime").apply { mkdirs() }
    private val rootfs = File(runtime, "ubuntu")
    private val workspaces = File(files, "workspaces").apply { mkdirs() }
    private val project = File(workspaces, "p1").apply { mkdirs(); File(this, "main.kt").writeText("fun main() {}") }

    @After fun tearDown() {
        files.walkBottomUp().forEach { it.setWritable(true) }
        files.deleteRecursively()
    }

    private fun fakeRoot() {
        File(rootfs, "usr/bin").mkdirs()
        File(rootfs, "usr/bin/bash").writeText("bin")
        File(rootfs, "root/.claude").mkdirs()
        File(rootfs, "root/.claude/credentials.json").writeText("{}")
        File(rootfs, ".pocket-runtime-ready").writeText("1")
        // links an agent could leave in the root: to a project, to a project file, to the workspaces folder
        File(rootfs, "root/projects").mkdirs()
        Files.createSymbolicLink(File(rootfs, "root/projects/p1").toPath(), project.toPath())
        Files.createSymbolicLink(File(rootfs, "root/main-link.kt").toPath(), File(project, "main.kt").toPath())
        Files.createSymbolicLink(File(rootfs, "ws").toPath(), workspaces.toPath())
    }

    @Test fun theRootIsDeletedTheProjectsAndLinkedFilesAreKept() {
        fakeRoot()
        var stopped = 0
        val seen = mutableListOf<Pair<Int, Int>>()
        val r = LinuxReset(runtime, rootfs, listOf(workspaces)) { stopped++; 0 }.reset { d, t -> seen += d to t }
        assertTrue(r.toString(), r is LinuxReset.Outcome.Done)
        assertEquals("processes are stopped before anything is deleted", 1, stopped)
        assertFalse(rootfs.exists())
        assertTrue("nothing is left aside", runtime.listFiles().orEmpty().isEmpty())
        assertEquals("fun main() {}", File(project, "main.kt").readText())
        assertTrue(workspaces.isDirectory)
        val (lastDone, lastTotal) = seen.last()
        assertTrue(lastTotal > 0 && lastDone == lastTotal)
    }

    @Test fun aKeptFolderInsideTheRootRefusesAndDeletesNothing() {
        fakeRoot()
        val inside = File(rootfs, "root/keep").apply { mkdirs() }
        var stopped = 0
        val r = LinuxReset(runtime, rootfs, listOf(workspaces, inside)) { stopped++; 0 }.reset()
        assertTrue(r.toString(), r is LinuxReset.Outcome.Refused)
        assertEquals(0, stopped)
        assertTrue(File(rootfs, "usr/bin/bash").isFile)
    }

    @Test fun aRootThatIsALinkIsRefused() {
        val elsewhere = File(files, "elsewhere").apply { mkdirs(); File(this, "x").writeText("x") }
        Files.createSymbolicLink(rootfs.toPath(), elsewhere.toPath())
        val r = LinuxReset(runtime, rootfs, listOf(workspaces)) { 0 }.reset()
        assertTrue(r.toString(), r is LinuxReset.Outcome.Refused)
        assertTrue(File(elsewhere, "x").isFile)
    }

    @Test fun aReadOnlyFolderIsEmptiedInOneGo() {
        fakeRoot()
        // Go's module cache, npm and pip leave folders without the owner's write bit (critic F4 M3).
        val locked = File(rootfs, "root/go/pkg/mod/x").apply { mkdirs(); File(this, "f").writeText("f") }
        locked.setWritable(false)
        locked.parentFile!!.setWritable(false)
        val r = LinuxReset(runtime, rootfs, listOf(workspaces)) { 0 }.reset()
        assertTrue(r.toString(), r is LinuxReset.Outcome.Done)
        assertTrue(runtime.listFiles().orEmpty().isEmpty())
        assertTrue(File(project, "main.kt").isFile)
    }

    @Test fun aDeleteThatStopsHalfwayIsReportedAndTheNextResetFinishesIt() {
        fakeRoot()
        val first = LinuxReset(runtime, rootfs, listOf(workspaces)) { 0 }
        var calls = 0
        first.delete = { p -> if (++calls == 3) throw java.io.IOException("disk error") else java.nio.file.Files.delete(p) }
        val r1 = first.reset()
        assertTrue(r1.toString(), r1 is LinuxReset.Outcome.Partial)
        assertFalse("the half-deleted root is no longer where an installed Linux is looked for", rootfs.exists())
        assertTrue(File(project, "main.kt").isFile)
        val r2 = LinuxReset(runtime, rootfs, listOf(workspaces)) { 0 }.reset()
        assertTrue(r2.toString(), r2 is LinuxReset.Outcome.Done)
        assertTrue(runtime.listFiles().orEmpty().isEmpty())
    }

    @Test fun noRootIsNotAnError() {
        val r = LinuxReset(runtime, rootfs, listOf(workspaces)) { 0 }.reset()
        assertEquals(LinuxReset.Outcome.Done(0), r)
    }

    /** Critic F4 S5: a refusal keeps its reason, so the person reads why (the card had dropped it). */
    @Test fun aRefusalSaysWhy() {
        fakeRoot()
        val inside = File(rootfs, "root/keep").apply { mkdirs() }
        val overlap = LinuxReset(runtime, rootfs, listOf(workspaces, inside)) { 0 }.reset()
        assertEquals(LinuxReset.Why.OVERLAP, (overlap as LinuxReset.Outcome.Refused).why)
        rootfs.deleteRecursively()
        Files.createSymbolicLink(rootfs.toPath(), File(files, "elsewhere").apply { mkdirs() }.toPath())
        val link = LinuxReset(runtime, rootfs, listOf(workspaces)) { 0 }.reset()
        assertEquals(LinuxReset.Why.LINK, (link as LinuxReset.Outcome.Refused).why)
    }

    /** Critic F4 R2 S-3: a process that could not be stopped refuses the reset before anything is moved or erased. */
    @Test fun aProcessStillAliveRefusesAndErasesNothing() {
        fakeRoot()
        val r = LinuxReset(runtime, rootfs, listOf(workspaces)) { 1 }.reset()
        assertEquals(LinuxReset.Why.STILL_RUNNING, (r as LinuxReset.Outcome.Refused).why)
        assertTrue(File(rootfs, "usr/bin/bash").isFile)
        val unknown = LinuxReset(runtime, rootfs, listOf(workspaces)) { -1 }.reset()
        assertTrue(unknown is LinuxReset.Outcome.Refused)
    }

    /** Critic F4 R2 N-4: a folder without its read and search bits (not only write) is emptied too. */
    @Test fun aFolderWithoutReadOrSearchIsEmptied() {
        org.junit.Assume.assumeTrue("permissions are ignored for root", System.getProperty("user.name") != "root")
        fakeRoot()
        val shut = File(rootfs, "root/.cache/x").apply { mkdirs(); File(this, "f").writeText("f") }
        shut.setReadable(false, false); shut.setExecutable(false, false); shut.setWritable(false, false)
        val r = LinuxReset(runtime, rootfs, listOf(workspaces)) { 0 }.reset()
        assertTrue(r.toString(), r is LinuxReset.Outcome.Done)
        assertTrue(runtime.listFiles().orEmpty().isEmpty())
    }
}
