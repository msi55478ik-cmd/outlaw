package com.jarves.mh.runtime

import com.jarves.mh.hooks.ApprovalWait
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AGYCUT (1.4.1) — Guest 2026-10-23 23:13Z: « Quand j'utilise antigravity il y a des coupures surtout après une
 * autorisation »; his recording: « Continue » → Réflexion 12 s → « L'agent veut lancer une commande · ls -la » →
 * Autoriser → the command runs → « A travaillé 16 s · 1 étape », and agy never reads the output nor says a word.
 *
 * Root cause: agy 1.3.4's stream-json names each line in "event" (`{"event":"init"…}`, step_update, result), but the
 * warm-session watchdog only counted a line with "type" (FIX127). No real agy line was ever an answer, so a warm turn
 * was killed after 30 s and replayed, a fresh turn had its stdin closed under it, and after two such app runs Outlaw
 * closed agy's stdin right after every message: agy's print mode then ends the turn at its next pause — the approval.
 * The watchdogs also counted the person's approval wait (agy writes nothing meanwhile) as agy's silence.
 *
 * These tests use the shapes agy 1.3.4 really writes (AntigravityEventParser's own fixtures), a slow approval of
 * 30-120 s and a slow network (the event line arrives in pieces).
 */
class AgyCutApprovalTest {
    private val dir = Files.createTempDirectory("agycut").toFile()
    private val started = mutableListOf<Process>()

    @After
    fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
        dir.deleteRecursively()
    }

    private val init = """{"event":"init","conversation_id":"conversation-early","init":{"model":"gemini"}}"""
    private val toolStep = """{"event":"step_update","step_update":{"state":"ACTIVE","step_type":"tool","tool_name":"run_command","tool_info":{"name":"run_command","parameters":{"CommandLine":"ls -la /workspace/ttf"}}}}"""
    private val result = """{"event":"result","result":{"conversation_id":"conversation-1","status":"SUCCESS","response":"done"}}"""

    @Test
    fun realAgyStreamJsonLinesAreAnswers() {
        assertTrue("agy's init line", AgyWarmPool.isAgyEvent(init))
        assertTrue("agy's tool step", AgyWarmPool.isAgyEvent(toolStep))
        assertTrue("agy's result", AgyWarmPool.isAgyEvent("  $result\r"))
        // What never counts stays the same (RV-127 MUST-2).
        assertFalse(AgyWarmPool.isAgyEvent("""{"event":""}"""))
        assertFalse(AgyWarmPool.isAgyEvent("""{"event":"step_upd"""))
        assertFalse(AgyWarmPool.isAgyEvent("warning: input ignored"))
        assertFalse(AgyWarmPool.isAgyEvent("{}"))
        // The bridge's own parser reads the same key: the watchdog and the parser agree on what agy wrote.
        assertTrue(AntigravityEventParser.parse(init) is AntigravityParsedEvent.Initialized)
        assertTrue(AntigravityEventParser.parse(toolStep) is AntigravityParsedEvent.ToolStarted)
    }

    /** A process that is alive and never written to: agy as the watchdog sees it, the bytes come from [sleep]. */
    private class AliveProcess : Process() {
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = throw IllegalThreadStateException("running")
        override fun destroy() = Unit
        override fun isAlive(): Boolean = true
    }

    /**
     * Virtual time. The approval card is up from 4 s to 4 s + [approvalMs]; agy's first line after « Autoriser » comes
     * 1 s later over slow 4G, in three pieces 1.5 s apart. Returns (answered, virtual ms when the wait ended).
     */
    private fun warmWait(approvalMs: Long?, timeoutMs: Long = 30_000L): Pair<Boolean, Long> {
        var now = 0L
        val out = File(dir, "out-${System.nanoTime()}.jsonl").apply { writeText("") }
        val line = toolStep + "\n"
        val pieces = line.chunked((line.length + 2) / 3)
        val approvalFrom = 4_000L
        val approvalUntil = approvalMs?.let { approvalFrom + it }
        val firstPieceAt = approvalUntil?.plus(1_000L)
        var written = 0
        val answered = AgyWarmPool.awaitOutput(
            AliveProcess(), out, 0L, timeoutMs,
            pollMillis = 250L,
            waitingOnPerson = { approvalUntil != null && now >= approvalFrom && now < approvalUntil },
            clock = { now },
            sleep = { ms ->
                now += ms
                if (firstPieceAt != null) {
                    while (written < pieces.size && now >= firstPieceAt + written * 1_500L) out.appendText(pieces[written++])
                }
            },
        )
        return answered to now
    }

    @Test
    fun aWarmTurnWaitsThroughASlowApprovalOnSlow4G() {
        for (approval in listOf(30_000L, 60_000L, 90_000L, 120_000L)) {
            val (answered, endedAt) = warmWait(approval)
            assertTrue("a $approval ms « Autoriser » is not agy's silence: the warm agy is kept", answered)
            assertTrue("it answered after the approval and the slow line ($endedAt ms)", endedAt >= 4_000L + approval + 1_000L + 3_000L)
        }
    }

    @Test
    fun aTrulySilentAgyStillFallsBackAfterItsOwnTimeout() {
        val (answered, endedAt) = warmWait(approvalMs = null)
        assertFalse(answered)
        assertTrue("the no-event watchdog still fires at 30 s of agy's own silence ($endedAt)", endedAt in 30_000L..30_500L)
    }

    private fun writeRequest(approvals: File, id: String): File =
        File(File(approvals, "requests").apply { mkdirs() }, "$id.json").apply { writeText("""{"toolCall":{"name":"run_command"}}""") }

    @Test
    fun approvalWaitSeesOnlyALiveRequest() {
        val approvals = File(dir, "approvals")
        assertFalse(ApprovalWait.pending(approvals))
        val req = writeRequest(approvals, "ttf__1761261420-77")
        assertTrue(ApprovalWait.pending(approvals))
        // 0.2.2 B2 (Top 20 n°8): the hook waits ApprovalProtocol.WAIT_SECONDS (30 min, was 600 s).
        req.setLastModified(System.currentTimeMillis() - (com.jarves.mh.hooks.ApprovalProtocol.WAIT_SECONDS + 60) * 1000L)
        assertFalse("past the hook's wait it is dead, not a wait", ApprovalWait.pending(approvals))
        req.delete()
        File(approvals, "requests/ttf__x.json.tmp").writeText("{}")
        assertFalse("a half-written request is not a wait", ApprovalWait.pending(approvals))
    }

    /**
     * Real processes, real time (scaled: 1 s watchdog, 2.5 s approval). The fake agy answers turn 1, then on the second
     * message writes its approval request, waits for « Autoriser » longer than the watchdog, and answers with agy's own
     * line shapes. 1.4.0 killed it here and replayed the message; 1.4.1 keeps it.
     */
    @Test
    fun aWarmAgyHeldByASlowApprovalIsNotKilled() {
        val approvals = File(dir, "approvals").apply { mkdirs() }
        val out = File(dir, "warm.jsonl")
        val req = File(approvals, "requests/ttf__42.json").absolutePath
        val script = "IFS= read -r line; echo '$init'; echo '$result'; " +
            "IFS= read -r line; mkdir -p '${File(req).parent}'; echo '{}' > '$req'; sleep 2.5; rm -f '$req'; " +
            "printf '%s' '${toolStep.take(40)}'; sleep 0.3; printf '%s\\n' '${toolStep.drop(40)}'; echo '$result'; cat >/dev/null"
        val p = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).redirectOutput(out).start().also { started += it }
        p.outputStream.write("{\"event\":\"user\"}\n".toByteArray()); p.outputStream.flush()
        val deadline = System.currentTimeMillis() + 5_000
        while (!out.readText().contains(result + "\n") && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val afterTurn1 = out.readText().indexOf(result + "\n").also { assertTrue("fake agy answered turn 1", it >= 0) } + result.length + 1
        val pool = AgyWarmPool(idleTimeoutMillis = 60_000L, firstEventTimeoutMillis = 1_000L)
        pool.park(AgyWarmSession("k".repeat(64), p, out, afterTurn1.toLong(), "conv-1"))
        val warm = pool.take("k".repeat(64), "conv-1")!!
        val answered = pool.sendToWarm(warm, "{\"event\":\"user\"}\n".toByteArray(), stopped = { false }, waitingOnPerson = { ApprovalWait.pending(approvals) })
        assertTrue("the second message was answered by the same agy", answered)
        assertTrue("the warm agy was not killed under the approval", p.isAlive)
        assertFalse("warm reuse stays on", pool.warmUnsupported)
    }

    @Test
    fun aFreshAgyKeepsItsStdinWhileThePersonApproves() {
        // Only agy's own silence counts, and only before its first event.
        assertFalse(AgyWarmPool.mayCloseFreshStdin(stdinOpen = true, agyEventSeen = true, silentMillis = 999_999L, timeoutMillis = 30_000L))
        assertFalse(AgyWarmPool.mayCloseFreshStdin(stdinOpen = true, agyEventSeen = false, silentMillis = 29_999L, timeoutMillis = 30_000L))
        assertTrue(AgyWarmPool.mayCloseFreshStdin(stdinOpen = true, agyEventSeen = false, silentMillis = 30_000L, timeoutMillis = 30_000L))
        assertFalse(AgyWarmPool.mayCloseFreshStdin(stdinOpen = false, agyEventSeen = false, silentMillis = 30_000L, timeoutMillis = 30_000L))
        val src = listOf(File("src/main/java/com/jarves/mh/runtime/AntigravityRuntimeBridge.kt"), File("app/src/main/java/com/jarves/mh/runtime/AntigravityRuntimeBridge.kt"))
            .first { it.exists() }.readText()
        assertTrue("the fresh turn's silence excludes the approval wait", src.contains("if (!agyEventSeen && !waitingOnPerson()) silentMillis += tick"))
        assertTrue(src.contains("AgyWarmPool.mayCloseFreshStdin(stdinOpen, agyEventSeen, silentMillis, warmPool.firstEventTimeoutMillis)"))
        assertTrue("the warm wait gets the approval state", src.contains("waitingOnPerson = waitingOnPerson"))
        assertFalse("the wall-clock rule is gone", src.contains("now - requestWrittenAtMillis >= warmPool.firstEventTimeoutMillis"))
        assertEquals(30_000L, AgyWarmPool.FIRST_EVENT_TIMEOUT_MILLIS)
    }
}
