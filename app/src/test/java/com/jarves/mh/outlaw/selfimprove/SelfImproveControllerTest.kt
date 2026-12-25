package com.jarves.mh.outlaw.selfimprove

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfImproveControllerTest {
    private val dir: File = Files.createTempDirectory("h4ctl").toFile()

    @After fun clean() { dir.deleteRecursively() }

    @Test fun offSwitchTestNowAndOneTapUndo() = runBlocking {
        val factory = File(dir, "factory").apply { mkdirs() }
        val store = HarnessStore(File(dir, "h"), factory)
        val queue = ProposalQueue(File(dir, "q"))
        val bench = StubBenchPort(File(dir, "bench").apply { mkdirs() })
        val c = SelfImproveController(store, queue, SelfImprover(store, bench, HarnessValidation { true }), this)
        queue.add(Proposal("a", "Règle kotlin", mapOf("rules/k.md" to "- kotlin: val\n"))).getOrThrow()
        c.refresh().join()
        assertEquals(1, c.state.value.pending.size)
        c.testNow().join()
        assertEquals(1, c.state.value.current)
        assertTrue(c.state.value.lastResults.single().endsWith("gardée : version 1"))
        assertTrue(c.state.value.pending.isEmpty())
        c.setOff(true).join()
        assertTrue(c.state.value.off)
        assertEquals(factory, store.activeDir())
        c.setOff(false).join()
        assertTrue(c.undoLast().await())
        assertTrue(!File(store.live, "rules/k.md").exists())
        assertEquals("rollback", c.state.value.history.first().kind)
    }
}
