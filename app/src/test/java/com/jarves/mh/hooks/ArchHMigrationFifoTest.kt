package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * ARCH-H (RV-125b #2): a list swapped for a FIFO after the regular-file check must not hang the migration (and the
 * broker start behind it). The real reader is run on a real FIFO; the marker is written before any read.
 */
class ArchHMigrationFifoTest {
    private val tmp: File = Files.createTempDirectory("archh-fifo").toFile()

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun fifo(f: File): Boolean =
        runCatching { ProcessBuilder("mkfifo", f.absolutePath).start().waitFor() == 0 }.getOrDefault(false) && f.exists()

    @Test fun aFifoReadGivesUpInsteadOfBlocking() {
        val f = File(tmp, "always.txt")
        assumeTrue("mkfifo available", fifo(f))
        val t0 = System.currentTimeMillis()
        assertNull("no writer: the read is abandoned", ApprovalAllowMigration.readCappedBounded(f.toPath(), 300))
        assertTrue("bounded, not blocked", System.currentTimeMillis() - t0 < 3_000)
    }

    @Test fun aRegularListIsStillRead() {
        val f = File(tmp, "always.txt").apply { writeText("x\n") }
        assertEquals("x\n", ApprovalAllowMigration.readCappedBounded(f.toPath(), 2_000))
    }

    @Test fun theMarkerExistsEvenWhenTheGuestFolderHoldsAFifo() {
        val approvals = File(tmp, "guest/approvals")
        val allow = File(approvals, "allow").apply { mkdirs() }
        assumeTrue("mkfifo available", fifo(File(allow, "p.txt")))
        val store = File(tmp, "app/approvals-allow")
        val t0 = System.currentTimeMillis()
        ApprovalAllowMigration.run(approvals, store)
        assertTrue("finishes", System.currentTimeMillis() - t0 < 5_000)
        assertTrue("marker written", File(store, ApprovalAllowMigration.MARKER).exists())
        assertTrue("guest lists removed", !allow.exists())
    }
}
