package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * RV-127 S5 + S7: « Arrêter » during an engine start, through the real bridge. The Claude bridge is held inside its
 * start (the saved-key read blocks), the turn is cancelled, and the start must end as exactly one « Stopped by user »
 * failure, not the error of whatever the half-started body hit next. S5: a stop that lands before the start body's first
 * line is not erased by the bridge's own reset of its stop flag.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class Perf127BridgeStopDuringStartTest {
    @Test
    fun aCancelDuringClaudeStartEndsAsStoppedByUser() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val inStart = CountDownLatch(1)
        val release = CountDownLatch(1)
        val bridge = ClaudeRuntimeBridge(context, secretFor = { inStart.countDown(); release.await(10, TimeUnit.SECONDS); "sk-test-not-a-real-key" })
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
        val turn = launch(Dispatchers.IO) {
            bridge.startSession("p1", "demo", ProjectKind.PROJECT, "salut", listOf(ChatMessage(fromUser = true, text = "salut")), ProviderProfile(ProviderKind.CLAUDE))
        }
        assertTrue("the start reached its slow part", inStart.await(10, TimeUnit.SECONDS))
        turn.cancel() // « Arrêter »
        release.countDown()
        withTimeout(20_000) { turn.join() }
        fun ends() = events.toList().filter { it is RuntimeEvent.SessionFailed || it is RuntimeEvent.SessionCompleted }
        val deadline = System.currentTimeMillis() + 5_000
        while (ends().isEmpty() && System.currentTimeMillis() < deadline) delay(20)
        delay(100)
        collector.cancel()
        assertEquals("exactly one end event: ${ends()}", 1, ends().size)
        assertEquals("Stopped by user", (ends().single() as RuntimeEvent.SessionFailed).reason)
    }

    @Test
    fun aStopBeforeTheStartBodyIsNotErasedByTheReset() = runBlocking {
        val obj = Class.forName("com.jarves.mh.runtime.StoppableStart").getField("INSTANCE").get(null)
        val run4 = obj.javaClass.methods.first { it.name == "run" && it.parameterCount == 4 }
        val stopFlag = AtomicBoolean(false)
        val seenByBody = AtomicBoolean(false)
        val job = launch(Dispatchers.IO) {
            coroutineContext.job.cancel() // the stop lands before the start body runs
            val onBegin: () -> Unit = { stopFlag.set(false) }
            val onStop: () -> Unit = { stopFlag.set(true) }
            val body: suspend CoroutineScope.() -> Unit = { seenByBody.set(stopFlag.get()) }
            runCatching { suspendCoroutineUninterceptedOrReturn<Any?> { c -> run4.invoke(obj, onBegin, onStop, body, c) } }
        }
        withTimeout(5_000) { job.join() }
        assertTrue("the body sees the stop, so it unwinds through « Stopped by user »", seenByBody.get())
    }
}
