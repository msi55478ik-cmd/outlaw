package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FL4 minors 4, 5, 6: the health check is the commit point; an interrupted upgrade is health-checked; richer checks. */
class RootfsCommitTest {
    private fun layout(block: (rootfs: File, staging: File, backup: File) -> Unit) {
        val dir = Files.createTempDirectory("fl4-rootfs").toFile()
        try {
            val runtime = dir.resolve("runtime").apply { mkdirs() }
            block(runtime.resolve("ubuntu").apply { mkdirs() }, runtime.resolve("ubuntu.installing"), runtime.resolve("ubuntu.repair-backup"))
        } finally {
            dir.walkBottomUp().forEach { it.setWritable(true) }
            dir.deleteRecursively()
        }
    }

    private fun valid(d: File) {
        d.resolve("usr/bin/bash").apply { parentFile!!.mkdirs(); writeText("bash") }
        d.resolve(".valid").writeText("yes")
    }

    private fun isValid(d: File) = d.resolve("usr/bin/bash").isFile && d.resolve(".valid").isFile

    private val homeOnly: (File, File) -> List<String> = { _, _ -> listOf("root") }

    @Test fun aBackupThatCannotBeFullyDeletedNeverRollsBackTheHealthyNewRoot() = layout { rootfs, staging, backup ->
        valid(rootfs)
        rootfs.resolve("old-marker").writeText("old")
        rootfs.resolve("root/user.txt").apply { parentFile!!.mkdirs(); writeText("home") }
        val stuck = rootfs.resolve("var/stuck").apply { mkdirs(); resolve("f").writeText("x") }
        stuck.setWritable(false) // a partial delete of the old root
        valid(staging)
        staging.resolve("new-marker").writeText("new")

        RootfsRepair.swap(rootfs, staging, backup, ::isValid, homeOnly) { null }

        assertTrue(rootfs.resolve("new-marker").isFile)
        assertEquals("home", rootfs.resolve("root/user.txt").readText())
        assertFalse("out of the rollback path", backup.exists())
        assertTrue("left in the trash for later", RootfsRepair.trashOf(backup).exists())
        // Next start: nothing to reconcile; once deletable the trash goes.
        RootfsRepair.trashOf(backup).walkBottomUp().forEach { it.setWritable(true) }
        RootfsRepair.reconcileInterruptedSwap(rootfs, staging, backup, ::isValid, homeOnly)
        assertFalse(RootfsRepair.trashOf(backup).exists())
        assertTrue(rootfs.resolve("new-marker").isFile)
    }

    @Test fun aCleanCommitLeavesNothingBehind() = layout { rootfs, staging, backup ->
        valid(rootfs); valid(staging)
        RootfsRepair.swap(rootfs, staging, backup, ::isValid, homeOnly) { null }
        assertFalse(backup.exists())
        assertFalse(RootfsRepair.trashOf(backup).exists())
    }

    @Test fun aMarkedBackupIsDiscardedNotCarriedOver() = layout { rootfs, staging, backup ->
        valid(rootfs)
        rootfs.resolve("root/user.txt").apply { parentFile!!.mkdirs(); writeText("new home") }
        valid(backup)
        backup.resolve("root/user.txt").apply { parentFile!!.mkdirs(); writeText("stale") }
        backup.resolve(RootfsRepair.COMMITTED_MARK).writeText("1")
        RootfsRepair.reconcileInterruptedSwap(rootfs, staging, backup, ::isValid, homeOnly)
        assertEquals("new home", rootfs.resolve("root/user.txt").readText())
        assertFalse(backup.exists())
    }

    @Test fun anInterruptedUpgradeThatFailsItsHealthCheckGoesBackToTheOldRoot() = layout { rootfs, staging, backup ->
        // Killed after the swap, before the health check: the new root is active, the old one is the backup.
        valid(backup)
        backup.resolve("old-marker").writeText("old")
        backup.resolve("root/user.txt").apply { parentFile!!.mkdirs(); writeText("home") }
        valid(rootfs)
        var failure: Throwable? = null
        try {
            RootfsRepair.reconcileInterruptedSwap(rootfs, staging, backup, ::isValid, homeOnly) { "node: cannot execute" }
        } catch (t: Throwable) { failure = t }
        assertTrue(failure is RootfsRepair.HealthCheckFailed)
        assertTrue(rootfs.resolve("old-marker").isFile)
        assertEquals("home", rootfs.resolve("root/user.txt").readText())
        assertFalse(backup.exists())
    }

    @Test fun anInterruptedUpgradeThatPassesCommits() = layout { rootfs, staging, backup ->
        valid(backup)
        backup.resolve("root/user.txt").apply { parentFile!!.mkdirs(); writeText("home") }
        valid(rootfs)
        rootfs.resolve("new-marker").writeText("new")
        RootfsRepair.reconcileInterruptedSwap(rootfs, staging, backup, ::isValid, homeOnly) { null }
        assertTrue(rootfs.resolve("new-marker").isFile)
        assertEquals("home", rootfs.resolve("root/user.txt").readText())
        assertFalse(backup.exists())
    }

    @Test fun healthChecksCoverTheSignInOpenCodeAndStacks() {
        val bare = LinuxHealthChecks.commands(agyInstalled = false, agySignedIn = false, openCodeInstalled = false)
        assertEquals(listOf("true", "git --version && node --version"), bare)
        val full = LinuxHealthChecks.commands(agyInstalled = true, agySignedIn = true, openCodeInstalled = true)
        assertTrue(full.any { "agy --version" in it })
        assertTrue(full.any { it.startsWith("test -r ") && "antigravity-oauth-token" in it })
        assertTrue(full.any { "opencode --version" in it })
        assertTrue(full.none { "'" in it })
        assertEquals("python3 -V", LinuxHealthChecks.stackSmoke("PYTHON"))
        assertEquals(null, LinuxHealthChecks.stackSmoke("WEB"))
    }
}
