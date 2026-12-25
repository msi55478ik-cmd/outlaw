package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineExceptionHandler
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
 * Code critic r3 M1: the writer's « does this chat still exist » question may fail (a full disk, an unreadable index).
 * It must never kill the loop (that was the C8 crash), and an unknown answer keeps the unsaved chat pending.
 * Uses only the writer's r3 API, so it runs (and must fail by assertion) on 52193119.
 */
class RobR4WriterLoopTest {
    private fun msg(text: String) = ChatMessage(id = text, fromUser = true, text = text)

    @Test fun aThrowingExistsKeepsTheLoopAliveAndTheEntryPending() = runBlocking {
        val full = AtomicBoolean(true)
        val saved = CopyOnWriteArrayList<String>()
        val results = CopyOnWriteArrayList<Boolean>()
        val crashed = CopyOnWriteArrayList<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, t -> crashed += t })
        val w = TranscriptWriter(
            save = { _, chat, m -> if (full.get() && chat == "a") throw IOException("ENOSPC (No space left on device)") else saved += "$chat:${m.size}" },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
            exists = { _, _ -> throw IOException("ENOSPC while reading the chat index") },
        )
        val job = w.start(scope)
        w.offer("p", "a", listOf(msg("x"), msg("y")))
        withTimeout(5_000) { while (results.isEmpty()) delay(10) }
        assertEquals(listOf(false), results.toList())
        // The next batch asks exists() about the pending « a »: it throws.
        w.offer("p", "b", listOf(msg("z")))
        withTimeout(5_000) { while (results.size < 3 && crashed.isEmpty()) delay(10) }
        assertEquals("the loop must not die", emptyList<Throwable>(), crashed.toList())
        assertTrue(job.isActive)
        assertEquals(listOf("b:1"), saved.toList())
        assertFalse("« a » is still unsaved, so the banner stays", results.last())
        // Space is back: the pending « a » (kept, since its existence was unknown) is written whole.
        full.set(false)
        w.offer("p", "c", listOf(msg("w")))
        withTimeout(5_000) { while ("a:2" !in saved || results.size < 5) delay(10) }
        assertTrue(results.last())
        assertTrue(job.isActive)
        scope.cancel()
    }
}
