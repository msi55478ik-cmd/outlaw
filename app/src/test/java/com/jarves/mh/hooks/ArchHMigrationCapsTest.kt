package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H (RV-125b #5): the guest `allow` tree is removed with a bounded amount of work per launch: at most 10 000
 * removals per run (the next launch carries on), and no folder deeper than 32 levels is opened. Runs the real
 * migration on a real tree.
 */
class ArchHMigrationCapsTest {
    private val tmp: File = Files.createTempDirectory("archh-caps").toFile()
    private val approvals = File(tmp, "guest/.outlaw/approvals")
    private val store = File(tmp, "app/approvals-allow")

    @After fun tearDown() { tmp.deleteRecursively() }

    @Test fun aHugeAllowFolderIsRemovedOverSeveralLaunchesNotInOne() {
        val allow = File(approvals, "allow").apply { mkdirs() }
        repeat(10_050) { File(allow, "f$it").writeText("") }
        ApprovalAllowMigration.run(approvals, store)
        val left = allow.list()?.size ?: 0
        assertTrue("one launch stops at its cap (left: $left)", left in 1..100)
        ApprovalAllowMigration.run(approvals, store)
        assertFalse("the next launch finishes the job", allow.exists())
    }

    @Test fun aVeryDeepTreeIsCutAtTheDepthCap() {
        val allow = File(approvals, "allow")
        var d = allow
        repeat(40) { d = File(d, "d") }
        d.mkdirs()
        val leaf = File(d, "leaf.txt").apply { writeText("x") }
        File(allow, "top.txt").writeText("y")
        ApprovalAllowMigration.run(approvals, store)
        assertFalse("what is in reach is removed", File(allow, "top.txt").exists())
        assertTrue("nothing below the depth cap is opened", leaf.isFile)
        assertEquals(true, File(store, ApprovalAllowMigration.MARKER).isFile)
    }
}
