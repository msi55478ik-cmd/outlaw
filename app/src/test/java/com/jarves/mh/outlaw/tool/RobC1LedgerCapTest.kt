package com.jarves.mh.outlaw.tool

import com.jarves.mh.tools.impl.ExecDir
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C1 (whole-app audit): a background process with an endless output is stopped at the log cap, on disk. */
class RobC1LedgerCapTest {
    private val k = ToolTestKit()
    private val ledger = ProcessLedger(HostProcessLauncher(), File(k.tmp, "logs"))

    @After fun done() {
        ledger.list().forEach { runCatching { ProcessTree.kill(it.process) } }
        k.close()
    }

    @Test fun anEndlessBackgroundOutputIsStoppedAndItsLogStaysNearTheCap() = runBlocking {
        val e = ledger.start("run1", "yes outlaw-c1", ExecDir(k.project, k.project.absolutePath), emptyMap()).getOrThrow()
        val stopped = withTimeoutOrNull(60_000) { while (e.alive) delay(50); true }
        assertNotNull("`yes` must be stopped at the cap, not run forever", stopped)
        assertFalse(e.alive)
        // The watcher polls every 500 ms; `yes` may write a little past the cap before it is killed.
        assertTrue("log ${e.log.length()} bytes", e.log.length() < 32L * 1024 * 1024 + 1_500L * 1024 * 1024)
        assertTrue(ledger.describe(e), ledger.describe(e).contains("output too long"))
        // The agent's read of the log stays bounded.
        assertTrue(ledger.output(e.id)!!.length <= 16_000)
    }

    /** Code critic r1 S6: with a small cap and a fast poll the overshoot is bounded tightly (not by 1.5 GiB of slack). */
    @Test fun aSmallCapIsHeldTightly() = runBlocking {
        val small = ProcessLedger(HostProcessLauncher(), File(k.tmp, "logs-small"), logCapBytes = 1024L * 1024, capPollMs = 50)
        val e = small.start("run1", "yes outlaw-c1", ExecDir(k.project, k.project.absolutePath), emptyMap()).getOrThrow()
        try {
            val stopped = withTimeoutOrNull(30_000) { while (e.alive || !e.capEnforced) delay(20); true }
            assertNotNull(stopped)
            // Once the tree is gone the log is back to the cap exactly (code critic r2 NIT 3).
            assertTrue("log ${e.log.length()} bytes", e.log.length() <= 1024L * 1024)
            assertTrue(small.describe(e), small.describe(e).contains("output too long"))
        } finally {
            runCatching { ProcessTree.kill(e.process) }
        }
    }

    @Test fun aQuietBackgroundProcessIsNotTouched() = runBlocking {
        val e = ledger.start("run1", "echo bonjour; sleep 2", ExecDir(k.project, k.project.absolutePath), emptyMap()).getOrThrow()
        delay(1_000)
        assertTrue(e.alive)
        withTimeoutOrNull(10_000) { while (e.alive) delay(50) }
        assertFalse(ledger.describe(e), ledger.describe(e).contains("output too long"))
        assertTrue(e.log.readText().contains("bonjour"))
    }
}
