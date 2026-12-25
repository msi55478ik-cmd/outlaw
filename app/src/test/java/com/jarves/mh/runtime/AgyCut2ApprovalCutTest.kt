package com.jarves.mh.runtime

import com.jarves.mh.harness.AgyMode
import com.jarves.mh.hooks.ApprovalGuard
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import com.jarves.mh.session.AgyDropRecovery
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AGYCUT2 (1.4.2) — Guest 2026-10-24 10:37Z on 1.4.1: « Continue » → « A travaillé 16 s · 1 étape » → « Reprise » →
 * « A travaillé 1 min 40 s · 1 étape » → « Réponse coupée ». Reads inside the project never cut; every command or read
 * outside it was cut AT THE MOMENT HE APPROVED.
 *
 * Root cause, reproduced with the real agy 1.3.4 binary (qemu-aarch64, fake Gemini endpoint): « Demander » launched agy
 * with `--mode accept-edits` + Outlaw's PreToolUse hook. The hook said allow, then agy ran its OWN permission check for
 * "command" / read_file outside the workspace; headless print mode cannot ask, so agy auto-denied, closed the turn with
 * an empty response and `denied_actions`. The lines below are copied verbatim from those runs.
 */
class AgyCut2ApprovalCutTest {
    private val tmp = Files.createTempDirectory("agycut2").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    // Real agy 1.3.4 output, run d1 (run_command approved by the hook, then denied by agy itself).
    private val d1ToolError = """{"event":"step_update","step_update":{"conversation_id":"68d1b0ab-ab42-4e52-8b00-3923f3e08457","step_index":2,"state":"ERROR","step_type":"tool","tool_name":"run_command","duration_seconds":8.178917859,"tool_info":{"name":"run_command","parameters":{"CommandLine":"echo HELLO-CMD-OUTPUT"},"error":{"type":"TOOL_ERROR","message":"permission check failed for command \"echo HELLO-CMD-OUTPUT\": user denied permission to run command:\necho HELLO-CMD-OUTPUT\nDo not attempt to circumvent this denial by rephrasing the command, using alternative tools/scripts (e.g. python, sh, curl), or accessing the same target resource. Proceed without performing this action."}}}}"""
    private val d1Result = """{"event":"result","result":{"conversation_id":"68d1b0ab-ab42-4e52-8b00-3923f3e08457","status":"SUCCESS","response":"","duration_seconds":8.633333655,"num_turns":1,"usage":{"input_tokens":100,"output_tokens":10,"thinking_tokens":0,"cache_read_tokens":0,"total_tokens":110},"denied_actions":[{"action":"command","display_name":"RunCommand"}]}}"""
    // Run s7 (view_file outside the workspace).
    private val s7Result = """{"event":"result","result":{"conversation_id":"271fccb2-4258-47cb-9973-328e3bcb4750","status":"SUCCESS","response":"","duration_seconds":0.551227196,"num_turns":1,"usage":{"input_tokens":100,"output_tokens":10,"thinking_tokens":0,"cache_read_tokens":0,"total_tokens":110},"denied_actions":[{"action":"read_file","display_name":"ViewFile"}]}}"""
    // Run s1 (--dangerously-skip-permissions + the hook allowing): the command ran and agy answered.
    private val s1Result = """{"event":"result","result":{"conversation_id":"ac5f9744-19b9-4104-bbde-81e0396c2d00","status":"SUCCESS","response":"FINAL-ANSWER after 1 tool(s).","duration_seconds":7.9,"num_turns":1,"usage":{"input_tokens":100,"output_tokens":10,"thinking_tokens":0,"cache_read_tokens":0,"total_tokens":110}}}"""

    private fun result(line: String) = AntigravityEventParser.parse(line) as AntigravityParsedEvent.Result

    @Test
    fun agysOwnDenialIsReadFromItsResult() {
        assertEquals(listOf("command (RunCommand)"), result(d1Result).deniedActions)
        assertEquals(listOf("read_file (ViewFile)"), result(s7Result).deniedActions)
        assertEquals(emptyList<String>(), result(s1Result).deniedActions)
        val tool = AntigravityEventParser.parse(d1ToolError) as AntigravityParsedEvent.ToolCompleted
        assertTrue(tool.failed)
        assertTrue(tool.detail, "user denied permission" in tool.detail)
    }

    @Test
    fun aTurnAgyDeniedByItselfIsAStopWithItsReason_notASilentCut() {
        val f = agyDenialFailure(result(d1Result), assistantTextSeen = false, lastToolError = "permission check failed for command")
        assertNotNull("1.4.1 ended this turn as SUCCESS with no word", f)
        assertEquals(StopReason.PERMISSION_DENIED, f!!.reason)
        assertTrue(f.raw, "denied_actions=command (RunCommand)" in f.raw && "permission check failed" in f.raw)
        assertEquals(StopReason.PERMISSION_DENIED, agyDenialFailure(result(s7Result), false, null)?.reason)
        // Not a denial: agy answered, or denied nothing.
        assertNull(agyDenialFailure(result(d1Result), assistantTextSeen = true, lastToolError = null))
        assertNull(agyDenialFailure(result(s1Result), assistantTextSeen = false, lastToolError = null))
    }

    @Test
    fun aDeniedTurnIsNotResumedInALoop() {
        assertFalse("PERMISSION_DENIED is not a dropped stream", StopReason.PERMISSION_DENIED in AgyDropRecovery.DROPPED)
        val stopped = listOf(
            ChatMessage(fromUser = true, text = "Continue"),
            ChatMessage(fromUser = false, text = "", workItems = listOf(
                ActivityItem("Bash", "ls /", kind = ActivityKind.TOOL, failed = true),
                ActivityItem("Stopped", "Antigravity refused", kind = ActivityKind.STOPPED, stopReason = StopReason.PERMISSION_DENIED, raw = "denied_actions=command"),
            )),
        )
        assertNull(AgyDropRecovery.dropOf(stopped))
        assertFalse(AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, stopped))
        assertFalse("no « Réponse coupée » card for it", AgyDropRecovery.isDropNotice(stopped, AgentKind.ANTIGRAVITY))
    }

    @Test
    fun demanderWithTheHookIntactHandsEveryPermissionToTheHook() {
        val gated = antigravityCommand("", "high", null, mode = AgyMode.REVIEW, hookGated = true)
        assertTrue("agy's headless prompt (deny-only) is off", "--dangerously-skip-permissions" in gated)
        assertFalse("no accept-edits: it re-checks commands after the hook said yes", "--mode" in gated)
        val ungated = antigravityCommand("", "high", null, mode = AgyMode.REVIEW, hookGated = false)
        assertEquals(listOf("--mode", "accept-edits"), ungated.subList(ungated.indexOf("--mode"), ungated.indexOf("--mode") + 2))
        assertFalse("without the hook nothing runs unasked", "--dangerously-skip-permissions" in ungated)
        // Plan and Auto are unchanged whatever the hook says.
        val plan = antigravityCommand("", "high", null, mode = AgyMode.PLAN, hookGated = true)
        assertEquals("plan", plan[plan.indexOf("--mode") + 1])
        assertFalse("--dangerously-skip-permissions" in plan)
        assertTrue("--dangerously-skip-permissions" in antigravityCommand("", "high", null, mode = AgyMode.AUTO, hookGated = false))
    }

    @Test
    fun theGateIsTheRealApprovalGuardCheck_failClosed() {
        assertTrue(agyHookGated(AgyMode.REVIEW, emptyList()))
        assertFalse(agyHookGated(AgyMode.REVIEW, listOf("script missing")))
        assertFalse("a check that failed is not a yes", agyHookGated(AgyMode.REVIEW, null))
        assertFalse(agyHookGated(AgyMode.PLAN, emptyList()))
        assertFalse(agyHookGated(AgyMode.AUTO, emptyList()))

        val home = File(tmp, "root").apply { mkdirs() }
        val project = File(tmp, "workspace").apply { mkdirs() }
        assertFalse("nothing installed", agyHookGated(AgyMode.REVIEW, ApprovalGuard.problems(home, project, "demo")))
        ApprovalGuard.install(home, project, "demo") { f, root -> f.parentFile?.mkdirs(); f.writeText(root.toString()) }
        assertTrue("installed and intact", agyHookGated(AgyMode.REVIEW, ApprovalGuard.problems(home, project, "demo")))
        ApprovalGuard.projectFile(project).writeText("{}")
        assertFalse("hook removed from hooks.json", agyHookGated(AgyMode.REVIEW, ApprovalGuard.problems(home, project, "demo")))
        ApprovalGuard.install(home, project, "demo") { f, root -> f.parentFile?.mkdirs(); f.writeText(root.toString()) }
        File(home, com.jarves.mh.hooks.ApprovalProtocol.HOME_SCRIPT).writeText("#!/bin/sh\necho '{\"decision\":\"deny\"}'\n")
        assertFalse("script altered", agyHookGated(AgyMode.REVIEW, ApprovalGuard.problems(home, project, "demo")))
    }

    @Test
    fun theJournalLineSaysExitSignalLastEventAndWatchdog() {
        val killed = agyTurnEndLine("agy process ended before its result", 137, "tool run_command ACTIVE (396 B)", 152_000L, stdinClosedByWatchdog = false, warm = true, denied = emptyList())
        assertTrue(killed, "exit 137 (signal 9 SIGKILL)" in killed)
        assertTrue(killed, "last event: tool run_command ACTIVE (396 B) (152 s before the end)" in killed)
        assertTrue(killed, "watchdog: none" in killed && "warm agy" in killed)
        val closed = agyTurnEndLine("agy process ended before its result", 0, "init (1374 B)", 31_000L, stdinClosedByWatchdog = true, warm = false, denied = listOf("command (RunCommand)"))
        assertTrue(closed, "exit 0 ·" in closed && "signal" !in closed)
        assertTrue(closed, "watchdog: fresh-stdin closed after no first event" in closed)
        assertTrue(closed, "agy denied by itself: command (RunCommand)" in closed)
        assertEquals("result SUCCESS (341 B)", agyEventSummary(result(d1Result), 341))
        val err = agyEventSummary(AntigravityEventParser.parse(d1ToolError)!!, 663)
        assertTrue(err, err.startsWith("tool ") && "ERROR: permission check failed" in err)
    }

    @Test
    fun copierLeJournalOnTheCutCardCarriesThisStopsReason() {
        val cut = listOf(
            ChatMessage(fromUser = true, text = "Continue"),
            ChatMessage(fromUser = false, text = "", workItems = listOf(
                ActivityItem("Bash", "ls -la /workspace/ttf", kind = ActivityKind.TOOL, tool = "Bash", output = "total 8", durationMillis = 3_000L),
                ActivityItem("Stopped", "Antigravity did not answer", kind = ActivityKind.STOPPED, stopReason = StopReason.NETWORK, raw = "agy exited 137"),
            )),
        )
        val facts = AgyDropRecovery.journalFacts(cut, AgentKind.ANTIGRAVITY).toMap()
        assertTrue(facts["state"]!!, "stream or the process stopped" in facts["state"]!!)
        assertEquals("NETWORK", facts["stop reason"])
        assertEquals("agy exited 137", facts["stop raw"])
        assertEquals("Bash · ls -la /workspace/ttf", facts["last tool"])
        assertEquals("total 8", facts["last tool output (tail)"])
        assertEquals("3 s", facts["last tool duration"])
        assertFalse("never the fixed 1.4.1 line for an agy drop", facts["state"]!!.startsWith("process killed"))
    }

    /** A live process that writes nothing by itself: the bytes come from the virtual clock below. */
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
     * Virtual time, the shape of the real-binary run L1: the approval card is up for [approvalMs] (agy writes nothing),
     * then the command itself is silent for [commandMs], then a ~300 KB step line arrives in 64 KB pieces 2 s apart.
     */
    private fun longSilence(approvalMs: Long, commandMs: Long): Pair<Boolean, Long> {
        var now = 0L
        val out = File(tmp, "out-${System.nanoTime()}.jsonl").apply { writeText("") }
        val big = """{"event":"step_update","step_update":{"state":"DONE","step_type":"tool","tool_name":"run_command","tool_info":{"name":"run_command","output":"""" + "x".repeat(300_000) + """"}}}""" + "\n"
        val pieces = big.chunked(64 * 1024)
        val approvalUntil = 2_000L + approvalMs
        val firstPieceAt = approvalUntil + commandMs
        var written = 0
        val answered = AgyWarmPool.awaitOutput(
            AliveProcess(), out, 0L, timeoutMillis = 30_000L, pollMillis = 500L,
            waitingOnPerson = { now in 2_000L until approvalUntil },
            clock = { now },
            sleep = { ms ->
                now += ms
                while (written < pieces.size && now >= firstPieceAt + written * 2_000L) { out.appendText(pieces[written]); written++ }
            },
        )
        return answered to now
    }

    @Test
    fun longSilentApprovalsAndABigEventAreNeverACut() {
        for (approval in listOf(60_000L, 120_000L, 180_000L)) {
            val (answered, at) = longSilence(approval, commandMs = 20_000L)
            assertTrue("a $approval ms approval + 20 s command is the person's and agy's time, not a dead agy", answered)
            assertTrue("answered only once the whole big line was there", at >= 2_000L + approval + 20_000L)
        }
    }
}
