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
import org.junit.Assert.assertTrue
import org.junit.Test

/** Code critic r4: the writer's answers to « is the person's message still on its way? », pending cards, deleted projects. */
class RobR5WriterTest {
    private fun user(text: String) = ChatMessage(id = text, fromUser = true, text = text)
    private fun app(text: String) = ChatMessage(id = text, fromUser = false, text = text)
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** r4 M1: closeProject's own welcome-only snapshot does not make an empty project look used; a typed message does. */
    @Test fun onlyAPersonsMessageKeepsTheProject() = runBlocking {
        val full = AtomicBoolean(true)
        val saved = CopyOnWriteArrayList<String>()
        val w = TranscriptWriter(
            save = { p, _, _ -> if (full.get() && p == "typed") throw IOException("ENOSPC") else saved += p },
            onSaved = { _, _ -> },
            debounceMs = 100,
        )
        w.offer("empty", "c", listOf(app("welcome")))
        w.offer("typed", "c", listOf(app("welcome"), user("bonjour")))
        assertTrue(w.hasPending("empty"))
        assertFalse("only the app's welcome is queued", w.holdsUserMessage("empty"))
        assertTrue("the person's first message is queued", w.holdsUserMessage("typed"))
        val sc = scope()
        w.start(sc)
        withTimeout(5_000) { while ("empty" !in saved || w.hasPending("empty")) delay(10) }
        assertTrue("still unsaved on a full disk", w.holdsUserMessage("typed"))
        full.set(false)
        w.offer("other", "c", listOf(app("x")))
        withTimeout(5_000) { while (w.holdsUserMessage("typed")) delay(10) }
        assertTrue("typed" in saved)
        sc.cancel()
    }

    /** r4 S1: a chat reopened before its card reached the disk shows the card, and its next snapshot keeps it once. */
    @Test fun aCardStillOnItsWayIsGivenToAReopenedChatAndWrittenOnce() = runBlocking {
        val full = AtomicBoolean(true)
        val disk = ConcurrentHashMap<String, List<ChatMessage>>()
        disk["c"] = listOf(user("q"), app("a"))
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(
            save = { _, chat, m -> if (full.get()) throw IOException("ENOSPC") else disk[chat] = m },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
            load = { _, chat -> disk[chat].orEmpty() },
        )
        val sc = scope()
        w.start(sc)
        w.append("p", "c", app("card"))
        assertEquals(listOf("card"), w.pendingAppends("p", "c").map { it.text })
        withTimeout(5_000) { while (results.isEmpty()) delay(10) }
        // The person reopens the chat on the full disk: the file has no card, the session gets it from the writer.
        val reopened = disk["c"].orEmpty().let { loaded -> loaded + w.pendingAppends("p", "c").filter { a -> loaded.none { it.id == a.id } } }
        assertEquals("q,a,card", reopened.joinToString(",") { it.text })
        full.set(false)
        w.offer("p", "c", reopened + user("q2"))
        withTimeout(5_000) { while (w.hasPending("p")) delay(10) }
        assertEquals("q,a,card,q2", disk["c"].orEmpty().joinToString(",") { it.text })
        assertEquals(emptyList<ChatMessage>(), w.pendingAppends("p", "c"))
        sc.cancel()
    }

    /** r4 N1: a project deleted while its snapshot is queued (or failed) is not written back as an orphan folder. */
    @Test fun aForgottenProjectIsNeverWritten() = runBlocking {
        val saved = CopyOnWriteArrayList<String>()
        val w = TranscriptWriter(save = { p, _, _ -> saved += p }, onSaved = { _, _ -> }, debounceMs = 0)
        w.offer("gone", "c", listOf(app("welcome")))
        w.append("gone", "c", app("card"))
        w.offer("kept", "c", listOf(app("x")))
        w.forget("gone")
        assertEquals(emptyList<ChatMessage>(), w.pendingAppends("gone", "c"))
        val sc = scope()
        w.start(sc)
        withTimeout(5_000) { while (w.hasPending("gone") || w.hasPending("kept")) delay(10) }
        assertEquals(listOf("kept"), saved.toList())
        sc.cancel()
    }

    /** r4 N3: when the last unsaved chat is dropped as deleted and nothing else is written, the banner still goes. */
    @Test fun theBannerGoesWhenTheLastUnsavedChatIsDeleted() = runBlocking {
        val deleted = AtomicBoolean(false)
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(
            save = { _, _, _ -> throw IOException("ENOSPC") },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
            exists = { _, chat -> !(chat == "a" && deleted.get()) },
        )
        val sc = scope()
        w.start(sc)
        w.offer("p", "a", listOf(user("x")))
        withTimeout(5_000) { while (results.isEmpty()) delay(10) }
        assertFalse(results.last())
        deleted.set(true)
        w.append("p", "a", app("card")) // a batch whose only chat is gone: nothing to write
        withTimeout(5_000) { while (results.size < 2) delay(10) }
        assertTrue("banner cleared", results.last())
        assertFalse(w.holdsUserMessage("p"))
        sc.cancel()
    }
}
