package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Code critic r5, the writer's side: the unsaved-snapshot overlay (S2), forgotten projects (N1) and the banner (N4). */
class RobR5OverlayWriterTest {
    private fun user(text: String) = ChatMessage(id = text, fromUser = true, text = text)
    private fun bot(text: String) = ChatMessage(id = text, fromUser = false, text = text)
    private fun texts(messages: List<ChatMessage>?) = messages?.joinToString(",") { it.text }
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** S2: an unsaved snapshot (and a card after it) is the chat until a save writes it; then the file is the truth. */
    @Test fun anUnsavedSnapshotIsTheChatUntilItIsWritten() = runBlocking {
        val full = AtomicBoolean(true)
        val disk = ConcurrentHashMap<String, List<ChatMessage>>()
        disk["c"] = listOf(user("q"))
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(
            save = { _, chat, m -> if (full.get()) throw IOException("ENOSPC") else disk[chat] = m },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
            load = { _, chat -> disk[chat].orEmpty() },
        )
        assertNull("nothing offered: the file is the truth", w.pendingTranscript("p", "c"))
        val sc = scope()
        w.start(sc)
        w.offer("p", "c", listOf(user("q"), bot("a"), user("q2")))
        withTimeout(5_000) { while (results.isEmpty()) delay(10) }
        assertFalse(results.last())
        assertEquals("q,a,q2", texts(w.pendingTranscript("p", "c")))
        w.append("p", "c", bot("card"))
        withTimeout(5_000) { while (results.size < 2) delay(10) }
        assertEquals("q,a,q2,card", texts(w.pendingTranscript("p", "c")))
        full.set(false)
        w.offer("p", "c", w.pendingTranscript("p", "c").orEmpty() + user("q3"))
        withTimeout(5_000) { while (w.hasPending("p")) delay(10) }
        assertEquals("q,a,q2,card,q3", texts(disk["c"]))
        assertNull("written: the overlay is gone", w.pendingTranscript("p", "c"))
        assertEquals(emptyList<ChatMessage>(), w.pendingAppends("p", "c"))
        sc.cancel()
    }

    /** S2: a save of an older snapshot does not clear a newer one offered while it was being written. */
    @Test fun aNewerSnapshotStaysUnsavedWhenAnOlderOneIsWritten() = runBlocking {
        val inSave = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val first = AtomicBoolean(true)
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(
            save = { _, _, _ -> if (first.getAndSet(false)) { inSave.countDown(); release.await() } else throw IOException("ENOSPC") },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
        )
        val sc = scope()
        w.start(sc)
        w.offer("p", "c", listOf(user("q")))
        assertTrue(inSave.await(5, java.util.concurrent.TimeUnit.SECONDS))
        w.offer("p", "c", listOf(user("q"), user("q2"))) // offered mid-save
        release.countDown()
        withTimeout(5_000) { while (results.size < 2) delay(10) }
        assertEquals(listOf(true, false), results.toList())
        assertEquals("the newer snapshot is still the chat", "q,q2", texts(w.pendingTranscript("p", "c")))
        sc.cancel()
    }

    /** N1: a card for a project already deleted is not kept anywhere; N4: deleting the only unsaved project drops the banner. */
    @Test fun aForgottenProjectHoldsNothingAndTakesTheBannerWithIt() = runBlocking {
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(save = { _, _, _ -> throw IOException("ENOSPC") }, onSaved = { ok, _ -> results += ok }, debounceMs = 0)
        val sc = scope()
        w.start(sc)
        w.offer("p", "c", listOf(user("x")))
        withTimeout(5_000) { while (results.isEmpty()) delay(10) }
        assertFalse("banner up", results.last())
        w.forget("p")
        assertTrue("banner down at once", results.last())
        assertNull(w.pendingTranscript("p", "c"))
        w.append("p", "c", bot("card"))
        w.offer("p", "c", listOf(user("x"), bot("late")))
        assertEquals(emptyList<ChatMessage>(), w.pendingAppends("p", "c"))
        assertNull(w.pendingTranscript("p", "c"))
        assertFalse(w.hasPending("p"))
        sc.cancel()
    }
}
