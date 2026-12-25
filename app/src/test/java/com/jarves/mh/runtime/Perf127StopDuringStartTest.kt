package com.jarves.mh.runtime

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PERF127 G8: « Arrêter » (a cancel of the turn) cuts a slow engine start at once, while the start's own cleanup still
 * runs. Reached by reflection so that on aecf7698 these tests fail red instead of not compiling.
 */
class Perf127StopDuringStartTest {
    private val obj by lazy { Class.forName("com.jarves.mh.runtime.StoppableStart").getField("INSTANCE").get(null) }

    private suspend fun stoppable(onStop: () -> Unit, body: suspend CoroutineScope.() -> Unit) {
        val m = obj.javaClass.methods.first { it.name == "run" && it.parameterCount == 3 }
        suspendCoroutineUninterceptedOrReturn<Any?> { c -> m.invoke(obj, onStop, body, c) }
    }

    @Test
    fun aCancelDuringStartStopsAtOnceAndCleanupStillRuns() = runBlocking {
        val stopped = AtomicBoolean(false)
        val cleaned = AtomicBoolean(false)
        val t0 = System.currentTimeMillis()
        val job = launch(Dispatchers.IO) {
            stoppable({ stopped.set(true) }) {
                try {
                    // A slow start (PRoot boot, handshake) that only ends when the bridge's stop flag is set.
                    while (!stopped.get() && System.currentTimeMillis() - t0 < 20_000) delay(20)
                } finally {
                    delay(10) // suspending cleanup (failure event, notification) must still run
                    cleaned.set(true)
                }
            }
        }
        delay(300)
        job.cancel()
        withTimeout(5_000) { job.join() }
        assertTrue("onStop fired", stopped.get())
        assertTrue("cleanup ran", cleaned.get())
        assertTrue("stopped in well under the 20 s start", System.currentTimeMillis() - t0 < 5_000)
    }

    @Test
    fun aStartThatFinishesNeverFiresStop() = runBlocking {
        val stops = AtomicInteger(0)
        val ran = AtomicBoolean(false)
        stoppable({ stops.incrementAndGet() }) { delay(20); ran.set(true) }
        delay(50)
        assertTrue(ran.get())
        assertEquals(0, stops.get())
    }

    @Test
    fun noEngineStartIsWhollyNonCancellableAnyMore() {
        listOf("DshRuntimeBridge.kt", "AcpRuntimeBridge.kt", "ClaudeRuntimeBridge.kt", "AntigravityRuntimeBridge.kt").forEach { name ->
            val src = listOf(File("src/main/java/com/jarves/mh/runtime/$name"), File("app/src/main/java/com/jarves/mh/runtime/$name"))
                .first { it.exists() }.readText()
            assertFalse(name, src.contains("withContext(Dispatchers.IO + NonCancellable)"))
            assertTrue(name, src.contains("StoppableStart.io(onStop = {"))
        }
    }
}
