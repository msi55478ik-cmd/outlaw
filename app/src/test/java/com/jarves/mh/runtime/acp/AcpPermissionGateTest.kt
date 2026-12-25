package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.ProjectApprovalMode
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** L6: [AcpPermissionGate] decisions, one by one (the never-auto-approve rule for the ACP engines). */
class AcpPermissionGateTest {
    private val tmp: File = Files.createTempDirectory("acp-gate").toFile()
    private val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    @After fun tearDown() { tmp.deleteRecursively() }

    private val options = listOf(
        AcpPermissionOption("allow-once", "Allow", "allow_once"),
        AcpPermissionOption("allow-always", "Always", "allow_always"),
        AcpPermissionOption("reject-once", "Reject", "reject_once"),
    )

    private fun request(kind: String?, opts: List<AcpPermissionOption> = options, raw: JSONObject? = JSONObject().put("command", "rm -rf /"), diffs: List<AcpDiff> = emptyList()) =
        AcpPermissionRequest("s", "t1", "do it", kind, raw, emptyList(), diffs, opts)

    private fun gate(mode: ProjectApprovalMode, waitMs: Long = 300L) = AcpPermissionGate(dir, "p", "copilot", { mode }, waitMs = waitMs, pollMs = 10L)

    private fun decide(g: AcpPermissionGate, r: AcpPermissionRequest) = runBlocking { withTimeout(10_000) { g.decide(r) } }

    private fun requests() = File(dir, "requests").listFiles().orEmpty().filter { it.name.endsWith(".json") }

    @Test fun demanderWithoutAnswerRefusesAndWithdrawsTheRequest() {
        for (kind in listOf("execute", "edit", "delete", "move", "fetch", "search", "other", "think", null)) {
            assertEquals(kind.toString(), AcpPermissionOutcome.Selected("reject-once"), decide(gate(ProjectApprovalMode.DEMANDER), request(kind)))
        }
        assertTrue(requests().isEmpty())
    }

    @Test fun planWithoutAnswerRefuses() {
        assertEquals(AcpPermissionOutcome.Selected("reject-once"), decide(gate(ProjectApprovalMode.PLAN), request("execute")))
    }

    @Test fun readPassesInEveryModeAndSearchAsks() {
        for (mode in ProjectApprovalMode.entries) {
            assertEquals(AcpPermissionOutcome.Selected("allow-once"), decide(gate(mode), request("read")))
        }
        assertTrue("no card for a read", requests().isEmpty())
        assertEquals(AcpPermissionOutcome.Selected("reject-once"), decide(gate(ProjectApprovalMode.DEMANDER), request("search")))
    }

    @Test fun autoAllowsOnceOnly() {
        assertEquals(AcpPermissionOutcome.Selected("allow-once"), decide(gate(ProjectApprovalMode.AUTO), request("execute")))
    }

    @Test fun neverAllowAlwaysAndNoAllowOptionMeansRefusal() {
        val onlyAlways = listOf(AcpPermissionOption("aa", "Always", "allow_always"), AcpPermissionOption("rr", "No", "reject_always"))
        for (mode in ProjectApprovalMode.entries) {
            assertEquals(AcpPermissionOutcome.Selected("rr"), decide(gate(mode), request("read", onlyAlways)))
        }
        val noReject = listOf(AcpPermissionOption("aa", "Always", "allow_always"))
        assertEquals(AcpPermissionOutcome.Cancelled, decide(gate(ProjectApprovalMode.AUTO), request("execute", noReject)))
    }

    @Test fun brokerAllowIsTheOnlyWayThrough() = runBlocking {
        withTimeout(10_000) {
            val g = gate(ProjectApprovalMode.DEMANDER, waitMs = 8_000L)
            val pending = async(Dispatchers.IO) { g.decide(request("execute")) }
            val broker = ApprovalBroker(dir)
            while (broker.pending.value.isEmpty()) { broker.pollOnce(); delay(10) }
            val id = broker.pending.value.single().request.id
            assertTrue(broker.answer(id, allow = true))
            assertEquals(AcpPermissionOutcome.Selected("allow-once"), pending.await())
            assertTrue(g.wasAllowed("t1"))
        }
    }

    @Test fun anUnreadableOrDenyReplyRefuses() = runBlocking {
        withTimeout(10_000) {
            for (body in listOf("not json", ApprovalProtocol.denyJson("no"), "{\"decision\":\"maybe\"}")) {
                val g = gate(ProjectApprovalMode.DEMANDER, waitMs = 8_000L)
                val pending = async(Dispatchers.IO) { g.decide(request("execute")) }
                while (requests().isEmpty()) delay(10)
                val id = requests().single().name.removeSuffix(".json")
                assertTrue(ApprovalBroker.writeReplyFile(dir, id, body))
                assertEquals(body, AcpPermissionOutcome.Selected("reject-once"), pending.await())
                assertFalse(g.wasAllowed("t1"))
            }
        }
    }

    @Test fun aLateTapAfterTheTimeoutCannotAllow() {
        val g = gate(ProjectApprovalMode.DEMANDER, waitMs = 100L)
        assertEquals(AcpPermissionOutcome.Selected("reject-once"), decide(g, request("execute")))
        val broker = ApprovalBroker(dir)
        broker.pollOnce()
        assertTrue(broker.pending.value.isEmpty())
    }

    /** RV-ACP S8: the deny of a timeout blocks a late tap while the turn runs; the turn's end drops every reply. */
    @Test fun lateRepliesAreBlockedThenDroppedAtTheEndOfTheTurn() {
        val g = gate(ProjectApprovalMode.DEMANDER, waitMs = 100L)
        assertEquals(AcpPermissionOutcome.Selected("reject-once"), decide(g, request("execute")))
        val replies = File(dir, "replies").listFiles().orEmpty().filter { it.name.endsWith(".json") }
        assertEquals(1, replies.size)
        val id = replies.single().name.removeSuffix(".json")
        assertFalse("a late allow cannot replace the deny", ApprovalBroker.writeReplyFile(dir, id, "{\"decision\":\"allow\"}"))
        assertEquals("deny", JSONObject(replies.single().readText()).getString("decision"))
        assertFalse(g.wasAllowed("t1"))
        g.dropLateReplies()
        assertTrue(File(dir, "replies").listFiles().orEmpty().none { it.name.endsWith(".json") })
    }

    @Test fun requestBodyCarriesWhatTheCardShows() {
        val body = AcpPermissionGate.requestBody(request("edit", raw = null, diffs = listOf(AcpDiff("/workspace/p/a.kt", "old", "new"))), "cursor")
        val call = body.getJSONObject("toolCall")
        assertEquals("edit_file", call.getString("name"))
        assertEquals("/workspace/p/a.kt", call.getJSONObject("args").getString("file_path"))
        assertEquals("new", call.getJSONObject("args").getString("new_string"))
        val parsed = ApprovalProtocol.parseRequest("p__x.json", body.toString(), 0L)!!
        assertEquals(com.jarves.mh.tools.ApprovalKind.FILE_EDIT, parsed.request.kind)
        assertEquals("bash", AcpPermissionGate.toolName("execute"))
        assertEquals(com.jarves.mh.tools.ApprovalKind.COMMAND, ApprovalProtocol.kindOf(AcpPermissionGate.toolName("execute")))
        assertEquals(com.jarves.mh.tools.ApprovalKind.NETWORK, ApprovalProtocol.kindOf(AcpPermissionGate.toolName("fetch")))
    }

    @Test fun unaskedGuardOnlyStopsChangingToolsTheGateDidNotPass() {
        val g = gate(ProjectApprovalMode.DEMANDER)
        val guard = AcpUnaskedToolGuard(g) { ProjectApprovalMode.DEMANDER }
        fun call(kind: String?, status: String?) = AcpUpdate.ToolCall("x", "T", kind, status, null, emptyList(), true)
        assertEquals("T", guard.violation(call("execute", "in_progress")))
        assertEquals("T", guard.violation(call("edit", "completed")))
        assertEquals(null, guard.violation(call("edit", "pending")))
        assertEquals(null, guard.violation(call("read", "completed")))
        assertEquals(null, AcpUnaskedToolGuard(g) { ProjectApprovalMode.AUTO }.violation(call("execute", "completed")))
    }

    /** RV-ACP MUST 1: tool_call_update carries only changed fields, so the kind seen on tool_call must be remembered. */
    @Test fun unaskedGuardRemembersTheKindAndTitleFromTheFirstToolCall() {
        val g = gate(ProjectApprovalMode.DEMANDER)
        val guard = AcpUnaskedToolGuard(g) { ProjectApprovalMode.DEMANDER }
        fun upd(id: String, title: String?, kind: String?, status: String?, new: Boolean) = AcpUpdate.ToolCall(id, title, kind, status, null, emptyList(), new)
        assertEquals(null, guard.violation(upd("e1", "Edit main.kt", "edit", "pending", true)))
        assertEquals("Edit main.kt", guard.violation(upd("e1", null, null, "in_progress", false)))
        // A read call stays a read on its kind-less updates.
        assertEquals(null, guard.violation(upd("r1", "Read a.kt", "read", "pending", true)))
        assertEquals(null, guard.violation(upd("r1", null, null, "completed", false)))
        // Plan mode guards the same way.
        val plan = AcpUnaskedToolGuard(g) { ProjectApprovalMode.PLAN }
        assertEquals(null, plan.violation(upd("x1", "rm", "execute", "pending", true)))
        assertEquals("rm", plan.violation(upd("x1", null, null, "completed", false)))
    }

    /** RV-ACP S1: anything not proven read-only (null, other, search, think, unknown) that runs unasked is stopped. */
    @Test fun unaskedGuardTreatsEveryKindButReadAsChanging() {
        val g = gate(ProjectApprovalMode.DEMANDER)
        val guard = AcpUnaskedToolGuard(g) { ProjectApprovalMode.DEMANDER }
        fun call(id: String, kind: String?) = AcpUpdate.ToolCall(id, null, kind, "in_progress", null, emptyList(), true)
        assertEquals("tool", guard.violation(call("n1", null)))
        assertEquals("other", guard.violation(call("o1", "other")))
        assertEquals("search", guard.violation(call("s1", "search")))
        assertEquals("think", guard.violation(call("t1", "think")))
        assertEquals("brand_new_kind", guard.violation(call("u1", "brand_new_kind")))
        assertEquals(null, guard.violation(call("r1", "read")))
    }

    /** A call the gate let through (broker allow) runs freely, including its kind-less updates. */
    @Test fun unaskedGuardLetsACallTheGateAllowedRun() = runBlocking {
        val g = gate(ProjectApprovalMode.DEMANDER, waitMs = 5_000L)
        val guard = AcpUnaskedToolGuard(g) { ProjectApprovalMode.DEMANDER }
        assertEquals(null, guard.violation(AcpUpdate.ToolCall("t1", "npm test", "execute", "pending", null, emptyList(), true)))
        val tap = async(Dispatchers.IO) {
            val broker = ApprovalBroker(dir)
            while (broker.pending.value.isEmpty()) { broker.pollOnce(); delay(10) }
            broker.answer(broker.pending.value.single().request.id, allow = true, reason = null)
        }
        assertEquals(AcpPermissionOutcome.Selected("allow-once"), withTimeout(10_000) { g.decide(request("execute")) })
        tap.await()
        assertEquals(null, guard.violation(AcpUpdate.ToolCall("t1", null, null, "in_progress", null, emptyList(), false)))
        assertEquals(null, guard.violation(AcpUpdate.ToolCall("t1", null, null, "completed", null, emptyList(), false)))
    }
}
