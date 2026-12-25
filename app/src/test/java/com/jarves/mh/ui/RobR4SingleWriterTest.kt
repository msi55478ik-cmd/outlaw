package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Code critic r3 S1: the transcript writer is the only writer of a chat file. A direct append (the « changes » card of a
 * turn whose chat is no longer open) goes through the same channel, so it can neither be lost nor written under an
 * older copy, whatever the writer is doing when it lands. Each race is forced with a save that blocks on a latch.
 */
class RobR4SingleWriterTest {
    private fun msg(text: String) = ChatMessage(id = text, fromUser = true, text = text)

    /** A fake chat folder: what save wrote last, per chat (the writer's [load] reads it back). */
    private class Disk {
        val files = ConcurrentHashMap<String, List<ChatMessage>>()
        val writes = CopyOnWriteArrayList<String>()
        fun text(chat: String) = files[chat].orEmpty().joinToString(",") { it.text }
    }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test fun anAppendLandingMidSaveIsWrittenAfterThatSave() = runBlocking {
        val disk = Disk()
        val inSave = CountDownLatch(1)
        val release = CountDownLatch(1)
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(
            save = { _, chat, m ->
                if (m.any { it.text == "p2" } && inSave.count > 0) { inSave.countDown(); assertTrue(release.await(5, TimeUnit.SECONDS)) }
                disk.files[chat] = m; disk.writes += "$chat:${m.joinToString(",") { it.text }}"
            },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
            load = { _, chat -> disk.files[chat].orEmpty() },
        )
        val sc = scope()
        w.start(sc)
        w.offer("p", "c", listOf(msg("p1"), msg("p2")))
        assertTrue("the snapshot's save started", inSave.await(5, TimeUnit.SECONDS))
        w.append("p", "c", msg("card")) // lands while « p1,p2 » is being written
        assertTrue(w.hasPending("p"))
        release.countDown()
        withTimeout(5_000) { while (results.size < 2) delay(10) }
        assertEquals("p1,p2,card", disk.text("c"))
        assertEquals(listOf("c:p1,p2", "c:p1,p2,card"), disk.writes.toList())
        withTimeout(5_000) { while (w.hasPending("p")) delay(10) }
        assertTrue(results.all { it })
        sc.cancel()
    }

    /** The same race on a full disk: the in-flight snapshot fails, the append still lands on it (never on an older copy). */
    @Test fun anAppendLandingWhileTheSaveFailsJoinsThatSnapshot() = runBlocking {
        val disk = Disk()
        disk.files["c"] = listOf(msg("old"))
        val full = AtomicBoolean(true)
        val inSave = CountDownLatch(1)
        val release = CountDownLatch(1)
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(
            save = { _, chat, m ->
                if (inSave.count > 0) { inSave.countDown(); assertTrue(release.await(5, TimeUnit.SECONDS)) }
                if (full.get()) throw IOException("ENOSPC (No space left on device)")
                disk.files[chat] = m; disk.writes += "$chat:${m.joinToString(",") { it.text }}"
            },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
            load = { _, chat -> disk.files[chat].orEmpty() },
        )
        val sc = scope()
        w.start(sc)
        w.offer("p", "c", listOf(msg("old"), msg("p1")))
        assertTrue(inSave.await(5, TimeUnit.SECONDS))
        w.append("p", "c", msg("card"))
        release.countDown()
        withTimeout(5_000) { while (results.size < 2) delay(10) }
        assertFalse(results.last())
        assertEquals("nothing written while the disk is full", emptyList<String>(), disk.writes.toList())
        assertTrue("the unsaved chat keeps its project from being judged empty", w.hasPending("p"))
        full.set(false)
        w.offer("p", "other", listOf(msg("o")))
        withTimeout(5_000) { while (disk.files["c"]?.size != 3) delay(10) }
        assertEquals("old,p1,card", disk.text("c"))
        withTimeout(5_000) { while (results.size < 4 || w.hasPending("p")) delay(10) }
        assertTrue(results.last())
        sc.cancel()
    }

    /** A snapshot taken before the card reached the file (same batch, after the append) keeps the card, once. */
    @Test fun aSnapshotAfterAnAppendKeepsTheCardOnce() = runBlocking {
        val disk = Disk()
        disk.files["c"] = listOf(msg("a"))
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(
            save = { _, chat, m -> disk.files[chat] = m; disk.writes += "$chat:${m.joinToString(",") { it.text }}" },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 200,
            load = { _, chat -> disk.files[chat].orEmpty() },
        )
        w.append("p", "c", msg("card"))
        w.offer("p", "c", listOf(msg("a"), msg("b")))
        w.append("p", "d", msg("card2"))
        w.offer("p", "d", listOf(msg("x"), msg("card2"))) // already carries it: not added twice
        val sc = scope()
        w.start(sc)
        withTimeout(5_000) { while (results.size < 2) delay(10) }
        assertEquals("a,b,card", disk.text("c"))
        assertEquals("x,card2", disk.text("d"))
        sc.cancel()
    }

    /** An append to a chat whose project was deleted meanwhile does not bring the chat's file back. */
    @Test fun anAppendToADeletedChatIsDropped() = runBlocking {
        val disk = Disk()
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(
            save = { _, chat, m -> disk.files[chat] = m; disk.writes += chat },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
            exists = { _, chat -> chat != "gone" },
            load = { _, chat -> disk.files[chat].orEmpty() },
        )
        val sc = scope()
        w.start(sc)
        w.append("p", "gone", msg("card"))
        w.append("p", "kept", msg("card"))
        withTimeout(5_000) { while ("kept" !in disk.writes) delay(10) }
        withTimeout(5_000) { while (w.hasPending("p")) delay(10) }
        assertEquals(listOf("kept"), disk.writes.toList())
        sc.cancel()
    }
}
