package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RV-127 SHOULD-B / S6: « Arrêter » during the warm wait must not spawn a fresh PRoot + agy only to destroy it.
 * Real [AgyWarmPool] with a fake agy (sh) that answers its first message and ignores the second; the stop lands
 * during the warm wait; the fresh-process step the bridge runs next must refuse to spawn.
 * New API (freshUnlessStopped): red on b71660fc by construction (removed from the redarchh step).
 */
class ArchHAgyNoSpawnAfterStopTest {
    private val dir = Files.createTempDirectory("archhagy").toFile()
    private val started = mutableListOf<Process>()

    @After
    fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
        dir.deleteRecursively()
    }

    @Test
    fun aStopDuringTheWarmWaitSpawnsNoFreshAgy() {
        // FIX128 (RV-ARCHH SHOULD-1): no timing race. The first-event timeout is far out of reach, and « Arrêter »
        // lands when the fake agy has read the second message (it creates the marker), so the stop always wins.
        val pool = AgyWarmPool(idleTimeoutMillis = 60_000, firstEventTimeoutMillis = 120_000)
        val out = File(dir, "out.jsonl")
        val marker = File(dir, "second-message-read")
        val agy = ProcessBuilder(
            "sh", "-c",
            "IFS= read -r l; echo '{\"type\":\"result\",\"status\":\"SUCCESS\"}'; IFS= read -r l; : > '${marker.absolutePath}'; while IFS= read -r l; do :; done",
        ).redirectErrorStream(true).redirectOutput(out).start().also { started += it }
        agy.outputStream.write("{\"event\":\"user\"}\n".toByteArray()); agy.outputStream.flush()
        val key = AgyWarmPool.key("p1", "gemini-3-pro", "high", "AUTO", emptyMap())
        assertTrue("fake agy answered its first message", AgyWarmPool.awaitOutput(agy, out, 0L, 120_000))
        pool.park(AgyWarmSession(key, agy, out, out.length(), "conv-1"))

        val stopped = { marker.exists() } // « Arrêter » during the warm wait
        val warm = pool.take(key, "conv-1")!!
        assertFalse(pool.sendToWarm(warm, "{\"event\":\"user\"}\n".toByteArray(), stopped))

        val spawns = AtomicInteger(0)
        assertThrows(AgyStoppedBeforeSpawn::class.java) { pool.freshUnlessStopped(stopped) { spawns.incrementAndGet() } }
        assertEquals("no fresh PRoot + agy after the stop", 0, spawns.get())
        assertFalse("a stop is not agy's silence: warm reuse stays on", pool.warmUnsupported)
    }

    @Test
    fun withoutAStopTheFreshProcessIsSpawnedOnce() {
        val pool = AgyWarmPool()
        val spawns = AtomicInteger(0)
        assertEquals(1, pool.freshUnlessStopped({ false }) { spawns.incrementAndGet() })
        assertEquals(1, spawns.get())
    }
}
