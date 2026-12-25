package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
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

/** C8 (whole-app audit): a transcript write that throws (disk full) never kills the writer, and says so. */
class RobC8TranscriptWriterTest {
    private fun msg(text: String) = ChatMessage(id = text, fromUser = true, text = text)

    @Test fun aThrowingWriteIsCaughtTheLoopKeepsRunningAndTheBannerFollowsTheLatestWrite() = runBlocking {
        var fail = true
        val saved = CopyOnWriteArrayList<String>()
        val results = CopyOnWriteArrayList<Boolean>()
        var crashed: Throwable? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t -> crashed = t })
        val w = TranscriptWriter(
            save = { _, chat, m -> if (fail) throw IOException("ENOSPC (No space left on device)") else saved += "$chat:${m.size}" },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
        )
        val job = w.start(scope)
        w.offer("p", "c1", listOf(msg("a")))
        withTimeout(5_000) { while (results.isEmpty()) delay(10) }
        assertEquals(listOf(false), results.toList())
        assertTrue(job.isActive)
        fail = false
        w.offer("p", "c1", listOf(msg("a"), msg("b")))
        withTimeout(5_000) { while (results.size < 2) delay(10) }
        assertEquals(listOf(false, true), results.toList())
        assertEquals(listOf("c1:2"), saved.toList())
        assertTrue(job.isActive)
        assertEquals(null, crashed)
        scope.cancel()
    }

    /** Code critic r1 S3: a failed chat is written again with the next batch, and only then does the banner go. */
    @Test fun aFailedChatIsRetriedWithTheNextBatch() = runBlocking {
        var full = true
        val saved = CopyOnWriteArrayList<String>()
        val results = CopyOnWriteArrayList<Boolean>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val w = TranscriptWriter(
            save = { _, chat, m -> if (full && chat == "a") throw IOException("disk full") else saved += "$chat:${m.size}" },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
        )
        w.start(scope)
        w.offer("p", "a", listOf(msg("x"), msg("y")))
        withTimeout(5_000) { while (results.isEmpty()) delay(10) }
        full = false
        w.offer("p", "b", listOf(msg("z")))
        withTimeout(5_000) { while (results.size < 3) delay(10) }
        assertEquals(setOf("a:2", "b:1"), saved.toSet())
        assertTrue(results.last())
        assertFalse(results.first())
        scope.cancel()
    }

    /**
     * Code critic r2 N-S2: a deleted chat's failed snapshot is never written back; an append lands on the pending one.
     * Code critic r3 N3: waits on each chat's own attempt (two tries of one chat can no longer satisfy the wait), and
     * the append goes through the writer's channel (r3 S1).
     */
    @Test fun aDeletedChatIsNotWrittenBackAndAnAppendJoinsThePendingSnapshot() = runBlocking {
        var full = true
        val deleted = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val attempts = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val saved = CopyOnWriteArrayList<String>()
        val results = CopyOnWriteArrayList<Boolean>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val w = TranscriptWriter(
            save = { _, chat, m ->
                attempts.merge(chat, 1) { a, b -> a + b }
                if (full) throw IOException("disk full") else saved += "$chat:${m.joinToString("") { it.text }}"
            },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
            exists = { _, chat -> chat !in deleted },
            load = { _, _ -> error("the pending snapshot is the base, not the disk") },
        )
        // Both offers are queued before the loop starts, so they are one batch: « gone » is tried exactly once.
        w.offer("p", "gone", listOf(msg("x")))
        w.offer("p", "kept", listOf(msg("a")))
        w.start(scope)
        withTimeout(5_000) { while (results.size < 2) delay(10) }
        // No op is queued now, so no batch runs before these lines: the next one is fully determined.
        deleted += "gone"
        full = false
        w.append("p", "kept", msg("card"))
        w.offer("p", "other", listOf(msg("o")))
        withTimeout(5_000) { while (saved.size < 2 || w.hasPending("p")) delay(10) }
        assertEquals(setOf("kept:acard", "other:o"), saved.toSet())
        assertEquals(1, attempts["gone"])
        assertTrue(results.last())
        scope.cancel()
    }

    @Test fun oneChatFailingDoesNotStopTheOthersInTheSameBatch() = runBlocking {
        val saved = CopyOnWriteArrayList<String>()
        val results = CopyOnWriteArrayList<Boolean>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val w = TranscriptWriter(
            save = { _, chat, _ -> if (chat == "bad") throw IOException("disk full") else saved += chat },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 50,
        )
        w.offer("p", "bad", listOf(msg("x")))
        w.offer("p", "good", listOf(msg("y")))
        w.start(scope)
        withTimeout(5_000) { while (results.size < 2) delay(10) }
        assertEquals(listOf("good"), saved.toList())
        assertFalse(results[0])
        // Code critic r1 S3: « bad » is still unsaved, so the banner stays up after « good » saved.
        assertFalse(results[1])
        scope.cancel()
    }
}
