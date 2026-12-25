package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RV-127 MUST-2: a warm agy turn counts only a complete agy JSON event written after THIS message as an answer, never a
 * byte left from the previous turn, a stderr warning or telemetry. Fake CLIs (sh) with stderr merged into the output
 * file, as pocket_spawn does. Both failure shapes must fall back (warm off, process shut down) within the timeout.
 * Deterministic: the noise is in the file (or is the only reply) before the timeout starts counting.
 */
class Perf127AgyWarmEventTest {
    private val poolCls by lazy { Class.forName("com.jarves.mh.runtime.AgyWarmPool") }
    private val sessionCls by lazy { Class.forName("com.jarves.mh.runtime.AgyWarmSession") }
    private val dir = Files.createTempDirectory("perf127agyev").toFile()
    private val started = mutableListOf<Process>()

    @After
    fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
        dir.deleteRecursively()
    }

    private val timeoutMs = 800L
    private val result = "{\"type\":\"result\",\"status\":\"SUCCESS\"}"
    private val request = "{\"event\":\"user\"}\n".toByteArray()
    /** RV-127 NIT-D: the fall-back cases keep the short timeout; a positive case gets 5 s so a loaded box cannot flake it. */
    private val positiveTimeoutMs = 5_000L
    private fun pool(firstEventTimeoutMs: Long = timeoutMs): Any {
        val clock: () -> Long = { System.currentTimeMillis() }
        return poolCls.constructors.first { it.parameterCount == 3 }.newInstance(60_000L, firstEventTimeoutMs, clock)
    }
    private fun call(target: Any, name: String, vararg args: Any?): Any? =
        target.javaClass.methods.first { it.name == name && it.parameterCount == args.size }.invoke(target, *args)

    /** Turn 1 as the bridge leaves it: the result line read, the session parked with its offset right after that line. */
    private fun warmAfterTurn1(pool: Any, script: String, waitFor: String? = null): Pair<Any, Process> {
        val out = File(dir, "out-${System.nanoTime()}.jsonl")
        val p = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).redirectOutput(out).start().also { started += it }
        p.outputStream.write(request); p.outputStream.flush()
        val deadline = System.currentTimeMillis() + 5_000
        while (!out.readText().contains(result + "\n") && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val endOfResult = out.readText().indexOf(result + "\n").also { assertTrue("fake agy answered turn 1", it >= 0) } + result.length + 1
        if (waitFor != null) {
            while (!out.readText().contains(waitFor) && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue("the late stderr line is in the file", out.readText().contains(waitFor))
        }
        val session = sessionCls.constructors.first { it.parameterCount == 5 }.newInstance("k".repeat(64), p, out, endOfResult.toLong(), "conv-1")
        call(pool, "park", session)
        return call(pool, "take", "k".repeat(64), "conv-1")!! to p
    }
    private fun waitDead(p: Process): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return !p.isAlive
    }
    private fun assertFallsBack(pool: Any, session: Any, p: Process) {
        val t0 = System.currentTimeMillis()
        assertEquals(false, call(pool, "sendToWarm", session, request, { false }))
        val took = System.currentTimeMillis() - t0
        assertTrue("fell back within the timeout ($took ms)", took < timeoutMs + 2_500)
        assertTrue("waited for a real answer, not a stray byte ($took ms)", took >= timeoutMs - 100)
        assertEquals(true, call(pool, "getWarmUnsupported"))
        assertTrue("the warm process is shut down", waitDead(p))
    }

    @Test
    fun aStderrLineAfterTheResultAndAnIgnoredSecondMessageFallBack() {
        val pool = pool()
        val (session, p) = warmAfterTurn1(
            pool,
            "IFS= read -r line; echo '$result'; echo 'W1021 telemetry: flushed 3 spans' >&2; while IFS= read -r line; do :; done",
            waitFor = "telemetry",
        )
        assertFallsBack(pool, session, p)
    }

    @Test
    fun aSecondMessageAnsweredOnStderrOnlyFallsBack() {
        val pool = pool()
        val (session, p) = warmAfterTurn1(
            pool,
            "IFS= read -r line; echo '$result'; while IFS= read -r line; do echo 'warning: input ignored, session closed' >&2; done",
        )
        assertFallsBack(pool, session, p)
    }

    @Test
    fun aRealAnswerAfterNoiseAndSplitAcrossWritesCounts() {
        val pool = pool(positiveTimeoutMs)
        val (session, p) = warmAfterTurn1(
            pool,
            "IFS= read -r line; echo '$result'; while IFS= read -r line; do echo 'note: slow disk' >&2; " +
                "printf '{\"type\":\"res'; sleep 0.2; printf 'ult\",\"status\":\"SUCCESS\"}\\n'; done",
        )
        assertEquals(true, call(pool, "sendToWarm", session, request, { false }))
        assertTrue(p.isAlive)
        assertEquals(false, call(pool, "getWarmUnsupported"))
    }

    @Test
    fun onlyACompleteAgyJsonEventCounts() {
        val isEvent = poolCls.getMethod("isAgyEvent", String::class.java)
        fun ev(s: String) = isEvent.invoke(null, s) as Boolean
        assertTrue(ev(result))
        assertTrue(ev("  {\"type\":\"init\",\"conversation_id\":\"c1\"}\r"))
        assertFalse(ev("warning: input ignored"))
        assertFalse(ev("{}"))
        assertFalse(ev("{\"type\":\"\"}"))
        assertFalse(ev("{\"type\":\"res"))
        assertFalse(ev("[1,2]"))
        assertFalse(ev(""))
    }
}
