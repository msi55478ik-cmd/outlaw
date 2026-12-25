package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC-P5e (RV-125 MUST-1): the drop of the old guest « Toujours » lists never follows a link. Any Linux process can
 * turn `~/.outlaw/approvals/allow` (or anything inside it) into a link to the app's own files; the clean-up runs at
 * every start, so following it would wipe the link's target (vault, chats, the new « Toujours » store).
 * Red on 12e336ce (File.deleteRecursively + File.isFile follow links).
 */
class SecP5eMigrationSymlinkTest {
    private val tmp: File = Files.createTempDirectory("secp5e-mig").toFile()
    private val dir = File(tmp, "home/.outlaw/approvals").apply { mkdirs() }
    private val store = File(tmp, "app-private/approvals-allow")
    private val victim = File(tmp, "app-private/victim").apply {
        File(this, "sub").mkdirs()
        File(this, "sub/secret.txt").writeText("vault")
        File(this, "vault.json").writeText("{}")
    }
    private val line = ApprovalProtocol.AllowEntry("run_command", "\"npm test\"", "npm test", "CommandLine").line() + "\n"

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun link(at: File, to: File) { Files.createSymbolicLink(at.toPath(), to.toPath()) }

    private fun assertVictimIntact() {
        assertTrue("victim folder must survive", victim.isDirectory)
        assertEquals("vault", File(victim, "sub/secret.txt").readText())
        assertTrue(File(victim, "vault.json").isFile)
    }

    @Test fun allowAsALinkToAFolderIsUnlinkedAndItsTargetSurvives() {
        val allow = File(dir, "allow")
        link(allow, victim)
        ApprovalAllowMigration.run(dir, store)
        assertVictimIntact()
        assertFalse("the link itself is removed", Files.exists(allow.toPath(), LinkOption.NOFOLLOW_LINKS))
    }

    @Test fun linksInsideARealAllowFolderAreRemovedNotFollowed() {
        val allow = File(dir, "allow").apply { mkdirs() }
        File(allow, "demo.txt").writeText(line)
        link(File(allow, "into-victim"), victim)
        link(File(allow, "secret.txt"), File(victim, "sub/secret.txt"))
        File(allow, "nested").mkdirs()
        link(File(allow, "nested/deeper"), File(victim, "sub"))
        ApprovalAllowMigration.run(dir, store)
        assertVictimIntact()
        assertFalse(Files.exists(allow.toPath(), LinkOption.NOFOLLOW_LINKS))
    }

    @Test fun theCountReadsOnlyRegularSmallListFiles() {
        val allow = File(dir, "allow").apply { mkdirs() }
        File(allow, "demo.txt").writeText(line + line.replace("npm test", "npm run lint"))
        // A link to a file full of valid lines and an oversized list count nothing (and are not read).
        File(victim, "lists.txt").writeText(line.repeat(50))
        link(File(allow, "linked.txt"), File(victim, "lists.txt"))
        File(allow, "huge.txt").writeText(line.repeat(256 * 1024 / line.length + 10)) // over the 256 KiB count cap
        val r = ApprovalAllowMigration.run(dir, store)
        assertTrue(r.firstRun)
        assertEquals(2, r.droppedEntries)
        assertTrue("a linked list's target is not deleted", File(victim, "lists.txt").isFile)
        assertFalse(File(dir, "allow").exists())
    }

    @Test fun anApprovalsFolderThatIsALinkIsNeverWalked() {
        val other = File(tmp, "app-private/files").apply { File(this, "allow").mkdirs(); File(this, "allow/keep.txt").writeText("x") }
        val linked = File(tmp, "home2/.outlaw/approvals")
        File(tmp, "home2/.outlaw").mkdirs()
        link(linked, other)
        ApprovalAllowMigration.run(linked, store)
        assertTrue("the link target's allow folder survives", File(other, "allow/keep.txt").isFile)
    }
}
