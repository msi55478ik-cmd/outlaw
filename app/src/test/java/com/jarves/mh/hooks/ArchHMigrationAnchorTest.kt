package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H (RV-125b #3): a link anywhere between the rootfs and `approvals` (the guest's home, `~/.outlaw`) makes
 * the migration read and delete nothing; the real migration runs on a real tree with the rootfs as its anchor.
 */
class ArchHMigrationAnchorTest {
    private val tmp: File = Files.createTempDirectory("archh-anchor").toFile()
    private val rootfs = File(tmp, "rootfs").apply { mkdirs() }
    private val store = File(tmp, "app/approvals-allow")
    private val line = ApprovalProtocol.AllowEntry("run_command", "\"npm test\"", "npm test", "CommandLine").line() + "\n"

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun victimWithAllow(): File = File(tmp, "host-private/.outlaw").also {
        File(it, "approvals/allow").mkdirs()
        File(it, "approvals/allow/vault.txt").writeText(line)
    }

    @Test fun aHomeOutlawLinkToAHostFolderDeletesNothingThere() {
        val victim = victimWithAllow()
        File(rootfs, "root").mkdirs()
        Files.createSymbolicLink(File(rootfs, "root/.outlaw").toPath(), victim.toPath())
        val r = ApprovalAllowMigration.run(File(rootfs, "root/.outlaw/approvals"), store, anchor = rootfs)
        assertTrue("the host folder's list survives", File(victim, "approvals/allow/vault.txt").isFile)
        assertEquals("nothing read through the link", 0, r.droppedEntries)
        assertTrue(File(store, ApprovalAllowMigration.MARKER).isFile)
    }

    @Test fun aHomeThatIsALinkDeletesNothingThere() {
        val victim = victimWithAllow()
        Files.createSymbolicLink(File(rootfs, "root").toPath(), File(tmp, "host-private").toPath())
        ApprovalAllowMigration.run(File(rootfs, "root/.outlaw/approvals"), store, anchor = rootfs)
        assertTrue(File(victim, "approvals/allow/vault.txt").isFile)
    }

    @Test fun aRealGuestTreeIsStillCountedAndRemoved() {
        val allow = File(rootfs, "root/.outlaw/approvals/allow").apply { mkdirs() }
        File(allow, "demo.txt").writeText(line)
        val r = ApprovalAllowMigration.run(File(rootfs, "root/.outlaw/approvals"), store, anchor = rootfs)
        assertTrue(r.firstRun)
        assertEquals(1, r.droppedEntries)
        assertFalse(allow.exists())
    }
}
