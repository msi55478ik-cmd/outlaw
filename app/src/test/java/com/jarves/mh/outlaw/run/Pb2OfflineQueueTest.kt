package com.jarves.mh.outlaw.run

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** PB2-6 / PB2-7 (RV-H6b2 S1, S3) on the real OfflineQueue file. */
class Pb2OfflineQueueTest {
    private val tmp: File = Files.createTempDirectory("pb2-oq").toFile()
    private val file = File(tmp, "offline.json")
    @After fun tearDown() { tmp.deleteRecursively() }

    /** PB2-6: the engine takes the words but the run ends before flush removes them: delivered once, not also undelivered. */
    @Test fun runEndingDuringATakenSteerDeliversOnce() = runBlocking {
        val q = OfflineQueue(file)
        q.enqueue("r", "c", "hello")
        val sent = q.flush { m -> q.retire(m.runId, cancelled = false); true }
        assertEquals(1, sent)
        assertTrue(q.undelivered.value.toString(), q.undelivered.value.isEmpty())
        assertTrue(q.items.value.isEmpty())
        assertTrue(OfflineQueue(file).undelivered.value.isEmpty())
    }

    /** PB2-6: the run ends during a steer it did not take: the words are kept as undelivered, never dropped. */
    @Test fun runEndingDuringARefusedSteerKeepsTheWords() = runBlocking {
        val q = OfflineQueue(file)
        q.enqueue("r", "c", "hello")
        q.flush { m -> q.retire(m.runId, cancelled = false); false }
        assertEquals(listOf("hello"), q.undelivered.value.map { it.message.text })
        assertTrue(q.items.value.isEmpty())
    }

    /** PB2-7: words the person stopped are forgotten after a week instead of growing offline.json forever. */
    @Test fun cancelledUndeliveredWordsArePrunedAfterAWeek() {
        var now = 1_000_000L
        val q = OfflineQueue(file, clock = { now })
        q.enqueue("r1", "c", "stopped"); q.retire("r1", cancelled = true)
        q.enqueue("r2", "c", "ended"); q.retire("r2", cancelled = false)
        now += 8L * 24 * 60 * 60 * 1000
        val later = OfflineQueue(file, clock = { now })
        assertEquals(listOf("ended"), later.undelivered.value.map { it.message.text })
    }

    /** PB2-7: at most 100 undelivered words are kept, the newest ones. */
    @Test fun undeliveredWordsAreCapped() {
        var now = 1_000L
        val q = OfflineQueue(file, clock = { now++ })
        repeat(150) { q.enqueue("r$it", "c", "t$it"); q.retire("r$it", cancelled = false) }
        val later = OfflineQueue(file, clock = { now })
        assertEquals(100, later.undelivered.value.size)
        assertEquals("t149", later.undelivered.value.maxByOrNull { it.message.createdAt }!!.message.text)
        assertEquals("t50", later.undelivered.value.minByOrNull { it.message.createdAt }!!.message.text)
    }
}
