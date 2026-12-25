package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.outlaw.agent.AgentLoop
import com.jarves.mh.outlaw.agent.NativeRun
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.agent.RunResult
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.run.adapters.CliEngineAdapter
import com.jarves.mh.outlaw.run.adapters.OutlawEngineAdapter
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.ui.OutlawEngineWiring
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * W1b (h6a seam): the native « Outlaw » engine is registered with RunHost the way production does it
 * ([OutlawEngineWiring.registerNativeEngine] → [RunHostImpl.registerAndRecover] with the real [OutlawEngineAdapter]).
 * A native run SUBMITTED to the host that was live when the process died is resumed through the adapter from its journal
 * transcript (the acknowledged prompt never re-sent, a waiting call never replayed); a native CHAT turn is never started
 * by the adapter — it waits for its chat (RV-H6a2 MUST 1).
 */
class W1bNativeRunHostTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }

    private fun waitUntil(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(5)
        assertTrue("timed out", what())
    }

    /** Step 1 reads a file; step 2 asks to write one and waits for the person (the process dies there). */
    private class ParkingLoop : AgentLoop {
        val inputs = CopyOnWriteArrayList<RunInput>()
        val parked = CompletableDeferred<Unit>()
        override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
            inputs += input
            val read = ToolCall("c1", "read_file", "{\"path\":\"a.kt\"}")
            val write = ToolCall("c2", "write_file", "{\"path\":\"a.kt\"}")
            emit(EngineEvent.RunStarted(input.runId))
            emit(EngineEvent.StepStarted(input.runId, 1))
            emit(EngineEvent.Text(input.runId, "Je lis a.kt."))
            emit(EngineEvent.ToolStarted(input.runId, read, "a.kt"))
            emit(EngineEvent.ToolFinished(input.runId, read, "12 lignes", failed = false))
            emit(EngineEvent.StepStarted(input.runId, 2))
            emit(EngineEvent.AwaitingApproval(input.runId, write, "écrire a.kt"))
            parked.complete(Unit)
            awaitCancellation()
        }
    }

    private fun nativeRun(loop: AgentLoop, root: File) = NativeRun(
        loop = loop,
        context = ToolContext("r1", "p", "p", root, "/home/p"),
        startMode = ProjectApprovalMode.DEMANDER,
        config = ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "gemini"),
    )

    private fun spec(id: String) = RunSpec(id, EngineId.OUTLAW, "p", "c-$id", "Ajoute un test", ProjectApprovalMode.DEMANDER)

    @Test fun aSubmittedNativeRun_liveAtProcessDeath_isResumedThroughTheRegisteredAdapter_fromItsTranscript() = runBlocking {
        val before = tmp.newFolder("process1")
        val h1 = RunHostImpl(FileRunJournal(before), scope())
        val loop1 = ParkingLoop()
        OutlawEngineWiring.registerNativeEngine(h1) { nativeRun(loop1, before) }
        h1.submit(spec("r1"))
        withTimeout(5_000) { loop1.parked.await() }
        val j1 = FileRunJournal(before)
        waitUntil {
            j1.loadEngine("r1").promptAcknowledged &&
                j1.loadTranscript("r1").any { it is ModelMessage.Assistant && it.toolCalls.any { c -> c.id == "c2" } } &&
                j1.loadNow().single { it.spec.runId == "r1" }.state.live
        }
        // A hard kill: the journal as it is on disk now; nothing the old process does afterwards counts.
        val after = tmp.newFolder("process2")
        before.copyRecursively(after, overwrite = true)

        val h2 = RunHostImpl(FileRunJournal(after), scope())
        h2.applyRecovery(h2.loadOnStart()) // no adapter yet: the submitted run waits for it
        assertEquals(RunState.QUEUED, h2.status("r1")!!.state)
        val loop2 = ParkingLoop()
        val adapter = OutlawEngineWiring.registerNativeEngine(h2) { nativeRun(loop2, after) }
        assertTrue(h2.adapter(EngineId.OUTLAW) === adapter)
        waitUntil { loop2.inputs.isNotEmpty() }
        val input = loop2.inputs.single()
        assertEquals("resumed, not started fresh", CliEngineAdapter.RESUME_PROMPT, input.prompt)
        assertEquals("the acknowledged prompt is in the history once, never sent again", 1,
            input.history.count { it is ModelMessage.User && it.text == "Ajoute un test" })
        assertTrue("the read that already ran is in the history with its reply",
            input.history.any { it is ModelMessage.ToolReply && it.callId == "c1" && it.content == "12 lignes" })
        val waiting = input.history.filterIsInstance<ModelMessage.ToolReply>().single { it.callId == "c2" }
        assertTrue("the waiting call is answered not done (asked again through the broker, never replayed)",
            waiting.isError && waiting.content == OutlawEngineAdapter.NOT_DONE)
        waitUntil { h2.status("r1")!!.state.live }
    }

    @Test fun aNativeChatTurn_liveAtProcessDeath_isNeverStartedByTheRegisteredAdapter() = runBlocking {
        val root = tmp.newFolder("chat")
        val h1 = RunHostImpl(FileRunJournal(root), scope())
        val id = h1.track(spec("").copy(chatId = "chat-w1b"))
        h1.record(id, RuntimeEvent.SessionStarted("outlaw-1"))
        waitUntil { FileRunJournal(root).loadEngine(id).let { it.chatTurn && it.promptAcknowledged } }

        val h2 = RunHostImpl(FileRunJournal(root), scope(), recoveryClaimMs = 60_000)
        assertTrue("chat turns wait for the chat layer", h2.recover()) // production: OutlawApplication, before any view model
        val loop = ParkingLoop()
        val started = CopyOnWriteArrayList<RunSpec>()
        OutlawEngineWiring.registerNativeEngine(h2) { s -> started += s; nativeRun(loop, root) }
        Thread.sleep(200)
        assertTrue("the adapter never prepares a recovered chat turn", started.isEmpty() && loop.inputs.isEmpty())
        assertEquals("still waiting for its chat", RunState.QUEUED, h2.status(id)!!.state)
        assertTrue("it is the chat layer's to take", RunHostImpl.takeChatRecoveries().any { it.status.spec.runId == id })
    }
}
