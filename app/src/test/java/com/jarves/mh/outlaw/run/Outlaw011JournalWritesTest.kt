package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Outlaw 0.1.1 J — perf audit P0-1: every streamed token rewrote the run's status file (flush + fsync + atomic rename),
 * hundreds of times a second on a 4 Go phone. A delta now only lands in the journal; the status file is rewritten when the
 * status really changes, and a restart reads lastSeq from the journal so no number is ever reused. RED on fee097c7.
 */
class Outlaw011JournalWritesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    private class Streamer(val n: Int) : EngineAdapter {
        override val id = EngineId.OUTLAW
        val done = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        override suspend fun start(spec: RunSpec, emit: suspend (RuntimeEvent) -> Unit): String {
            emit(RuntimeEvent.SessionStarted("s"))
            repeat(n) { emit(RuntimeEvent.AssistantDelta("s", "mot$it ")) }
            done.complete(Unit)
            hold.await()
            return "s"
        }
        override suspend fun resume(runId: String, engineSessionId: String, emit: suspend (RuntimeEvent) -> Unit) = false
        override suspend fun stop(runId: String) { hold.complete(Unit) }
    }

    @Test fun aThousandTokens_doNotRewriteTheStatus_andARestartKeepsCounting() = runBlocking {
        val root = tmp.newFolder()
        val a = Streamer(1000)
        val h = RunHostImpl(FileRunJournal(root), scope).also { it.register(a) }
        h.submit(RunSpec("r1", EngineId.OUTLAW, "p", "c-r1", "prompt", ProjectApprovalMode.DEMANDER, emptySet()))
        withTimeout(10_000) { a.done.await() }
        withTimeout(5_000) { while ((h.status("r1")?.lastSeq ?: 0) < 1001) delay(10) }
        val onDisk = JSONObject(File(File(root, "r1"), "status.json").readText()).getLong("lastSeq")
        assertTrue("the status file was rewritten per token (lastSeq $onDisk on disk)", onDisk < 10)
        // A restart: the journal's last line is the truth.
        assertEquals(1001L, FileRunJournal(root).loadNow().single { it.spec.runId == "r1" }.lastSeq)
        a.hold.complete(Unit)
        Unit
    }
}
