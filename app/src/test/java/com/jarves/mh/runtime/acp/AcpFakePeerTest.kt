package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ProjectApprovalMode
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L6: the generic ACP driver against a scripted stdio agent ([FakeAcpAgent]) — handshake, streaming, a permission
 * that is approved / denied / times out (= refused) through the real approval broker, a crash mid-session, cancel,
 * and the unasked-tool stop. Two cases run the fake agent as a real child process.
 */
class AcpFakePeerTest {
    private val tmp: File = Files.createTempDirectory("acp-peer").toFile()
    private val approvals = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    @After fun tearDown() { tmp.deleteRecursively() }

    private val events: MutableList<AcpTurnEvent> = Collections.synchronizedList(ArrayList())
    private fun text() = events.filterIsInstance<AcpTurnEvent.Text>().joinToString("") { it.delta }

    private fun gate(mode: ProjectApprovalMode, waitMs: Long = 20_000L) =
        AcpPermissionGate(approvals, "proj", "cursor", { mode }, waitMs = waitMs, pollMs = 20L)

    private fun runTurn(
        transport: AcpTransport,
        mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
        gate: AcpPermissionGate = gate(mode),
        person: (suspend () -> Unit)? = null,
        onRunner: (AcpTurnRunner) -> Unit = {},
        handshakeTimeoutMs: Long = AcpClient.HANDSHAKE_TIMEOUT_MS,
        stderrTail: () -> String = { "" },
    ): AcpTurnResult = runBlocking {
        withTimeout(30_000) {
            val runner = AcpTurnRunner(AcpEngines.CURSOR, transport, gate, { mode }, { events += it }, handshakeTimeoutMs, stderrTail)
            onRunner(runner)
            val side = person?.let { async(Dispatchers.IO) { it() } }
            val result = withContext(Dispatchers.IO) { runner.run("/workspace/proj", "hello") }
            side?.await()
            result
        }
    }

    /** The person: waits for the broker card of this run and answers it through the real broker (card tap). */
    private fun answerCard(allow: Boolean): suspend () -> Unit = {
        val broker = ApprovalBroker(approvals)
        while (broker.pending.value.isEmpty()) { broker.pollOnce(); delay(20) }
        val p = broker.pending.value.single()
        assertEquals("bash", p.request.tool)
        assertEquals("npm test", p.request.commandOrPath)
        assertTrue(p.request.id.startsWith("proj__acp-cursor-"))
        assertTrue(broker.answer(p.request.id, allow = allow, reason = if (allow) null else "no"))
    }

    private fun requestFiles() = File(approvals, "requests").listFiles().orEmpty().filter { it.name.endsWith(".json") }

    @Test fun handshakeAndStreaming() {
        val pipe = QueuePipe().also { it.startAgent("stream") }
        val result = runTurn(pipe.client)
        assertTrue(result.toString(), result.completed)
        assertEquals("end_turn", result.stopReason)
        assertEquals("Hello", text())
        assertTrue(events.any { it is AcpTurnEvent.Thought && it.delta == "thinking…" })
        assertTrue(events.any { it is AcpTurnEvent.ToolStarted && it.name == "Read README.md" })
        assertTrue(events.any { it is AcpTurnEvent.ToolFinished && it.name == "Read README.md" && !it.failed })
        assertTrue(events.any { it is AcpTurnEvent.Log && it.detail.contains("step one") })
    }

    @Test fun anAgentThatNeverAnswersInitializeEndsTheTurnAsAFailure() {
        val pipe = QueuePipe()
        pipe.startAgent("silent")
        val result = runTurn(pipe.client, handshakeTimeoutMs = 300L)
        assertFalse(result.completed)
        assertFalse(result.cancelled)
        val failure = result.failure
        assertNotNull(failure)
        assertTrue(failure!!, failure.contains("initialize"))
        assertTrue(requestFiles().isEmpty())
    }

    @Test fun handshakeAndStreamingWithARealProcess() {
        val result = runTurn(FakeAgentProcess("stream"))
        assertTrue(result.toString(), result.completed)
        assertEquals("Hello", text())
    }

    @Test fun permissionApprovedOnTheCardIsAllowOnce() {
        val pipe = QueuePipe().also { it.startAgent("permission") }
        val result = runTurn(pipe.client, person = answerCard(allow = true))
        assertTrue(result.completed)
        assertTrue(text(), text().contains("OUTCOME:allow-once"))
        assertTrue(events.any { it is AcpTurnEvent.ToolFinished && !it.failed })
        assertTrue("request and reply files are cleaned up", requestFiles().isEmpty())
    }

    @Test fun permissionDeniedOnTheCardIsRejected() {
        val pipe = QueuePipe().also { it.startAgent("permission") }
        val result = runTurn(pipe.client, person = answerCard(allow = false))
        assertTrue(result.completed)
        assertTrue(text(), text().contains("OUTCOME:reject-once"))
        assertTrue(events.any { it is AcpTurnEvent.ToolFinished && it.failed })
    }

    @Test fun permissionWithNoAnswerTimesOutAsRefused() {
        val pipe = QueuePipe().also { it.startAgent("permission") }
        val result = runTurn(pipe.client, gate = gate(ProjectApprovalMode.DEMANDER, waitMs = 300L))
        assertTrue(text(), text().contains("OUTCOME:reject-once"))
        assertTrue(result.completed)
        assertTrue(requestFiles().isEmpty())
    }

    @Test fun planModeAsksTooAndSelectsThePlanSessionMode() {
        val pipe = QueuePipe().also { it.startAgent("permission_plan") }
        runTurn(pipe.client, mode = ProjectApprovalMode.PLAN, gate = gate(ProjectApprovalMode.PLAN, waitMs = 300L))
        assertTrue(text(), text().contains("MODE:plan"))
        assertTrue(text(), text().contains("OUTCOME:reject-once"))
    }

    @Test fun readToolPassesWithoutACard() {
        val pipe = QueuePipe().also { it.startAgent("permission_read") }
        runTurn(pipe.client)
        assertTrue(text(), text().contains("OUTCOME:allow-once"))
        assertTrue(requestFiles().isEmpty())
    }

    @Test fun autoChosenByThePersonAllowsOnceWithoutACard() {
        val pipe = QueuePipe().also { it.startAgent("permission") }
        runTurn(pipe.client, mode = ProjectApprovalMode.AUTO)
        assertTrue(text(), text().contains("OUTCOME:allow-once"))
    }

    @Test fun allowAlwaysIsNeverChosenEvenWhenItIsTheOnlyAllow() {
        val pipe = QueuePipe().also { it.startAgent("only_allow_always") }
        runTurn(pipe.client, mode = ProjectApprovalMode.AUTO)
        assertTrue(text(), text().contains("OUTCOME:reject-once"))
    }

    @Test fun crashMidSessionIsAFailureWithTheAgentsLastWords() {
        val pipe = QueuePipe().also { it.startAgent("crash") }
        val result = runTurn(pipe.client)
        assertFalse(result.completed)
        assertNotNull(result.failure)
        val failure = result.failure.orEmpty()
        assertTrue(failure, failure.contains("panic: fake agent crashed"))
        assertEquals("partial", text())
    }

    /** RV-ACP S4: stderr lives apart from the JSON-RPC stream; its last lines still explain a crash. */
    @Test fun crashTextCarriesTheAgentsSeparateStderr() {
        val pipe = QueuePipe().also { it.startAgent("crash") }
        val result = runTurn(pipe.client, stderrTail = { "line one\nError: EACCES /usr/lib/cursor" })
        val failure = result.failure.orEmpty()
        assertTrue(failure, failure.contains("Error: EACCES /usr/lib/cursor"))
        assertTrue(failure, failure.contains("panic: fake agent crashed"))
    }

    /** RV-ACP S5: an agent answering initialize with a protocol version we do not speak ends the turn clearly. */
    @Test fun anUnsupportedProtocolVersionEndsTheTurnBeforeAnySession() {
        val pipe = QueuePipe().also { it.startAgent("protocol_v2") }
        val result = runTurn(pipe.client)
        assertFalse(result.completed)
        val failure = result.failure.orEmpty()
        assertTrue(failure, failure.contains("protocol version 2") && failure.contains("supports version 1"))
        assertTrue(requestFiles().isEmpty())
    }

    /** RV-ACP S8: after a timeout, a late tap's reply never stays behind once the turn ends. */
    @Test fun aTimedOutPermissionLeavesNoReplyFileAfterTheTurn() {
        val pipe = QueuePipe().also { it.startAgent("permission") }
        val g = gate(ProjectApprovalMode.DEMANDER, waitMs = 200L)
        val result = runTurn(pipe.client, gate = g)
        assertTrue(text(), text().contains("OUTCOME:reject-once"))
        assertTrue(result.completed)
        assertTrue("no reply left in replies/", File(approvals, "replies").listFiles().orEmpty().none { it.name.endsWith(".json") })
    }

    @Test fun crashOfARealProcessIsAFailure() {
        val result = runTurn(FakeAgentProcess("crash"))
        assertFalse(result.completed)
        assertTrue(result.failure.orEmpty(), result.failure.orEmpty().contains("stopped unexpectedly"))
    }

    @Test fun cancelRefusesTheOpenPermissionAndEndsTheTurn() {
        val pipe = QueuePipe().also { it.startAgent("cancel") }
        lateinit var runner: AcpTurnRunner
        val result = runTurn(pipe.client, onRunner = { runner = it }, person = {
            // The card is up; the person presses Stop instead of answering.
            while (requestFiles().isEmpty()) delay(20)
            runner.cancel()
        })
        assertTrue(result.cancelled)
        assertFalse(result.completed)
        assertTrue(text(), text().contains("OUTCOME:cancelled"))
        assertTrue("the request was withdrawn", requestFiles().isEmpty())
    }

    @Test fun aToolRunWithoutAskingStopsTheTurn() {
        val pipe = QueuePipe().also { it.startAgent("unasked") }
        val result = runTurn(pipe.client)
        assertEquals("Edit main.kt", result.stoppedUnasked)
        assertFalse(result.completed)
        assertNull(result.failure)
    }

    /** RV-ACP MUST 1: tool_call {kind edit, pending} then kind-less tool_call_update in_progress/completed, no permission. */
    @Test fun anUnaskedEditReportedByKindLessUpdatesStopsTheTurn() {
        val pipe = QueuePipe().also { it.startAgent("unasked_update") }
        val result = runTurn(pipe.client)
        assertEquals("Edit build.gradle", result.stoppedUnasked)
        assertFalse(result.completed)
        assertNull(result.failure)
        assertTrue(events.any { it is AcpTurnEvent.Log && it.detail.contains("\"Edit build.gradle\" without asking") })
    }

    @Test fun clientMethodsWeDoNotOfferAreErrorsAndCursorExtensionsNeverAccept() {
        val pipe = QueuePipe().also { it.startAgent("client_methods") }
        val result = runTurn(pipe.client)
        assertTrue(result.completed)
        assertTrue(text(), text().contains("FS:-32601"))
        assertTrue(text(), text().contains("ASK:skipped"))
        assertTrue(text(), text().contains("PLAN:rejected"))
    }
}
