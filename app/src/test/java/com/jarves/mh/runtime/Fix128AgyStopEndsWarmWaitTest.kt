package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FIX128 (RV-ARCHH SHOULD-1): « Arrêter » ends the warm wait at once. Real [AgyWarmPool] with a fake agy (sh) that
 * never answers and a first-event timeout of 60 s: with the stop already set, [AgyWarmPool.sendToWarm] returns false
 * well before the timeout and records no silence. Red on c0cf1dec: the wait ignored the stop and ran the full 60 s.
 */
class Fix128AgyStopEndsWarmWaitTest {
    private val dir = Files.createTempDirectory("fix128agy").toFile()
    private val started = mutableListOf<Process>()

    @After
    fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
        dir.deleteRecursively()
    }

    @Test
    fun aStopEndsTheWarmWaitBeforeTheTimeout() {
        val pool = AgyWarmPool(idleTimeoutMillis = 60_000, firstEventTimeoutMillis = 60_000)
        val out = File(dir, "out.jsonl").apply { writeText("") }
        val agy = ProcessBuilder("sh", "-c", "while IFS= read -r l; do :; done")
            .redirectErrorStream(true).redirectOutput(out).start().also { started += it }
        val key = AgyWarmPool.key("p1", "gemini-3-pro", "high", "AUTO", emptyMap())
        pool.park(AgyWarmSession(key, agy, out, 0L, "conv-1"))
        val warm = pool.take(key, "conv-1")!!

        val begin = System.nanoTime()
        assertFalse(pool.sendToWarm(warm, "{\"event\":\"user\"}\n".toByteArray()) { true })
        val tookMillis = (System.nanoTime() - begin) / 1_000_000
        assertTrue("the stop ended the wait (took $tookMillis ms of a 60 000 ms timeout)", tookMillis < 30_000)
        assertFalse("a stop is not agy's silence", pool.warmUnsupported)
    }
}
