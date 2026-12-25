package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PERF127 #3: agy kept warm between messages, with a fallback to one process per message when a 2nd message on the
 * same stdin gets no answer. Driven with fake CLIs (sh scripts that speak one JSON line per input line). The real agy
 * (arm64) is NOT run here: the warm session is UNVERIFIED on a real phone.
 * Reached by reflection so that on aecf7698 these tests fail red instead of not compiling.
 */
class Perf127AgyWarmFallbackTest {
    private val poolCls by lazy { Class.forName("com.jarves.mh.runtime.AgyWarmPool") }
    private val sessionCls by lazy { Class.forName("com.jarves.mh.runtime.AgyWarmSession") }
    private val dir = Files.createTempDirectory("perf127agy").toFile()
    private val started = mutableListOf<Process>()

    @After
    fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
        dir.deleteRecursively()
    }

    private fun fakeCli(script: String, out: File): Process =
        ProcessBuilder("sh", "-c", script).redirectErrorStream(true).redirectOutput(out).start().also { started += it }

    private val answersEveryLine = "while IFS= read -r line; do echo '{\"type\":\"result\",\"status\":\"SUCCESS\"}'; done"
    private val answersOnlyOnce = "IFS= read -r line; echo '{\"type\":\"result\",\"status\":\"SUCCESS\"}'; while IFS= read -r line; do :; done"

    private fun pool(idleMs: Long, firstEventMs: Long): Any {
        val clock: () -> Long = { System.currentTimeMillis() }
        return poolCls.constructors.first { it.parameterCount == 3 }.newInstance(idleMs, firstEventMs, clock)
    }
    private fun call(target: Any, name: String, vararg args: Any?): Any? =
        target.javaClass.methods.first { it.name == name && it.parameterCount == args.size }.invoke(target, *args)
    private fun internal(target: Any, prefix: String): Any? =
        target.javaClass.methods.first { it.name.startsWith(prefix) && it.parameterCount == 0 }.invoke(target)
    private fun key(env: Map<String, String>): String =
        poolCls.getMethod("key", String::class.java, String::class.java, String::class.java, String::class.java, Map::class.java)
            .invoke(null, "p1", "gemini-3-pro", "high", "AUTO", env) as String

    /** A fake agy that has answered its first message and is parked: what the bridge keeps after turn 1. */
    private fun firstTurn(pool: Any, script: String, key: String): Pair<Any, Process> {
        val out = File(dir, "out-${System.nanoTime()}.jsonl")
        val p = fakeCli(script, out)
        p.outputStream.write("{\"event\":\"user\"}\n".toByteArray()); p.outputStream.flush()
        val deadline = System.currentTimeMillis() + 5_000
        while (out.length() == 0L && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("fake CLI answered turn 1", out.length() > 0)
        val session = sessionCls.constructors.first { it.parameterCount == 5 }.newInstance(key, p, out, out.length(), "conv-1")
        call(pool, "park", session)
        return session to p
    }
    private fun waitDead(p: Process): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return !p.isAlive
    }

    @Test
    fun theSecondMessageGoesToTheSameWarmProcess() {
        val pool = pool(60_000, 3_000)
        val k = key(emptyMap())
        val (session, p) = firstTurn(pool, answersEveryLine, k)
        val taken = call(pool, "take", k, "conv-1")
        assertSame(session, taken)
        assertEquals(true, call(pool, "sendToWarm", taken, "{\"event\":\"user\"}\n".toByteArray(), { false }))
        assertTrue(p.isAlive)
        assertEquals(false, call(pool, "getWarmUnsupported"))
        call(pool, "park", taken)
        call(pool, "shutdown")
        assertTrue("clean shutdown ends the warm process", waitDead(p))
    }

    @Test
    fun aSilentSecondMessageFallsBackToOneProcessPerMessage() {
        val pool = pool(60_000, 600)
        val k = key(emptyMap())
        val (_, p) = firstTurn(pool, answersOnlyOnce, k)
        val taken = call(pool, "take", k, "conv-1")
        assertNotNull(taken)
        val t0 = System.currentTimeMillis()
        assertEquals(false, call(pool, "sendToWarm", taken, "{\"event\":\"user\"}\n".toByteArray(), { false }))
        assertTrue("gave up within the timeout", System.currentTimeMillis() - t0 < 4_000)
        assertEquals(true, call(pool, "getWarmUnsupported"))
        assertTrue("the silent warm process is shut down", waitDead(p))
        // From now on nothing is kept warm: a new process parked after its turn is shut down, never reused.
        val (_, p2) = firstTurn(pool, answersEveryLine, k)
        assertTrue(waitDead(p2))
        assertNull(call(pool, "take", k, "conv-1"))
    }

    @Test
    fun aStopDuringTheWaitDoesNotSwitchWarmOff() {
        val pool = pool(60_000, 600)
        val k = key(emptyMap())
        val (_, p) = firstTurn(pool, answersOnlyOnce, k)
        val taken = call(pool, "take", k, "conv-1")
        assertEquals(false, call(pool, "sendToWarm", taken, "{\"event\":\"user\"}\n".toByteArray(), { true }))
        assertEquals(false, call(pool, "getWarmUnsupported"))
        assertTrue(waitDead(p))
    }

    @Test
    fun anIdleWarmProcessIsShutDownAfterTheTimeout() {
        val pool = pool(300, 3_000)
        val (_, p) = firstTurn(pool, answersEveryLine, key(emptyMap()))
        assertTrue("idle timeout ends the warm process", waitDead(p))
        assertNull(internal(pool, "parkedSession"))
    }

    @Test
    fun anotherChatModelOrEnvironmentNeverReusesTheProcess() {
        val pool = pool(60_000, 3_000)
        val k = key(emptyMap())
        val (_, p) = firstTurn(pool, answersEveryLine, k)
        assertNull(call(pool, "take", k, "another-conversation"))
        assertTrue("one warm agy at a time: the mismatched one is shut down", waitDead(p))
        val (_, p2) = firstTurn(pool, answersEveryLine, k)
        assertNull(call(pool, "take", key(mapOf("GEMINI_API_KEY" to "other")), "conv-1"))
        assertTrue(waitDead(p2))
        val (_, p3) = firstTurn(pool, answersEveryLine, k)
        assertNull("a new chat (no saved conversation) starts fresh", call(pool, "take", k, null))
        assertTrue(waitDead(p3))
    }

    @Test
    fun theKeyIsAHashThatHoldsNoEnvironmentValue() {
        val a = key(mapOf("GEMINI_API_KEY" to "value-that-must-not-leak"))
        val b = key(mapOf("GEMINI_API_KEY" to "another-value"))
        assertEquals(64, a.length)
        assertFalse(a.contains("value-that-must-not-leak"))
        assertTrue(a != b)
    }

    @Test
    fun theBridgeKeepsStdinOpenAndFallsBack() {
        val src = listOf(File("src/main/java/com/jarves/mh/runtime/AntigravityRuntimeBridge.kt"), File("app/src/main/java/com/jarves/mh/runtime/AntigravityRuntimeBridge.kt"))
            .first { it.exists() }.readText()
        assertTrue(src.contains("warmPool.sendToWarm("))
        assertTrue(src.contains("if (!stdinOpen) process.outputStream.close()"))
        assertTrue(src.contains("warmPool.park(session)"))
        assertTrue(src.contains("warmPool.markUnsupported()"))
    }
}
