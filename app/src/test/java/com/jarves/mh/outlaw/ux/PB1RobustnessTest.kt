package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.tool.BrokerActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** PB1-7 / PB1-10: the broker's fast poll ends with its last waiter; budget caps are written off-thread, errors kept. */
class PB1RobustnessTest {
    private val root: File = Files.createTempDirectory("pb1rob").toFile()

    @Test fun brokerFastPollEndsWithTheLastWaiterOnly() {
        val key = Any()
        val states = ArrayList<Boolean>()
        val set: (Boolean) -> Unit = { states += it }
        BrokerActivity.acquire(key, set) // an approval waits
        BrokerActivity.acquire(key, set) // an ask_user question waits too
        BrokerActivity.release(key, set) // the question is answered
        assertEquals("the waiting approval keeps the poll on", listOf(true, true), states)
        BrokerActivity.release(key, set)
        assertEquals(false, states.last())
        assertEquals(0, BrokerActivity.waiting(key))
    }

    @Test fun capWriteRunsOffTheCallerThreadAndAFailureIsKept() {
        val ok = BudgetCapStore(File(root, "caps.tsv"))
        val caller = Thread.currentThread()
        var writer: Thread? = null
        val probe = BudgetCapStore(File(root, "probe/caps.tsv"), java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread { writer = Thread.currentThread(); r.run() } })
        probe.set("p", BudgetCaps(maxTokens = 5))
        probe.flush()
        assertNotNull(writer)
        assertTrue(writer !== caller)
        ok.set("p", BudgetCaps(maxTokens = 10))
        ok.flush()
        assertNull(ok.writeError.value)
        assertEquals(10L, BudgetCapStore(File(root, "caps.tsv")).get("p").maxTokens)

        File(root, "blocker").writeText("a file where a directory should be")
        val broken = BudgetCapStore(File(root, "blocker/caps.tsv"))
        broken.set("p", BudgetCaps(maxTokens = 7))
        assertEquals("the cap applies at once even when the disk write fails", 7L, broken.get("p").maxTokens)
        broken.flush()
        assertNotNull("a failed write is reported, not swallowed", broken.writeError.value)
    }
}
