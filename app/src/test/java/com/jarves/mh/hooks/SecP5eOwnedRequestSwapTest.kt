package com.jarves.mh.hooks

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.BrokerApprovalPort
import com.jarves.mh.runtime.acp.AcpPermissionGate
import com.jarves.mh.runtime.acp.AcpPermissionOption
import com.jarves.mh.runtime.acp.AcpPermissionOutcome
import com.jarves.mh.runtime.acp.AcpPermissionRequest
import com.jarves.mh.tools.ApprovalKind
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC-P5e (RV-125 MUST-2): a request the app wrote itself (native engine, Cursor/Copilot ACP gate) is judged — the
 * « Toujours » match and the card — on the app's own copy, never on the guest-writable `requests/<id>.json`, which a
 * Linux process can swap between the app's write and the broker's poll. Only old public APIs are used, so the test
 * compiles and is RED on 12e336ce (the broker re-read the swapped file).
 */
class SecP5eOwnedRequestSwapTest {
    private val tmp: File = Files.createTempDirectory("secp5e-swap").toFile()
    private val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    private val store = File(tmp, "app-private/approvals-allow")

    @After fun tearDown() { tmp.deleteRecursively() }

    private val dangerous = "rm -rf build"

    private fun ask(callId: String, cmd: String) = ApprovalAsk(
        runId = "run1",
        projectSlug = "demo",
        call = ToolCall(callId, "shell", JSONObject().put("command", cmd).toString()),
        preview = ApprovalPreview(ApprovalKind.COMMAND, "run", cmd, canAlwaysAllow = true),
    )

    private val options = listOf(
        AcpPermissionOption("allow-once", "Allow", "allow_once"),
        AcpPermissionOption("reject-once", "Reject", "reject_once"),
    )

    private fun acp(cmd: String) = AcpPermissionRequest("s", "t1", "run", "execute", JSONObject().put("command", cmd), emptyList(), emptyList(), options)

    /** The person's « Toujours » line for [body] (learnt from a real card on that body). */
    private fun rememberAlways(broker: ApprovalBroker, body: String) {
        val p = requireNotNull(ApprovalProtocol.parseRequest("demo${ApprovalProtocol.SEP}seed-1.json", body, System.currentTimeMillis()))
        broker.remember(p.slug, ApprovalProtocol.AllowEntry(p.request.tool, p.rawValue!!, p.request.commandOrPath, p.key))
        assertTrue("sanity: the list covers the planted body", ApprovalProtocol.matchesAllow(broker.allowed("demo"), p.request.tool, body))
    }

    private suspend fun awaitRequestFile(): File {
        repeat(500) {
            File(dir, "requests").listFiles { f -> f.name.endsWith(".json") }?.firstOrNull()?.let { return it }
            delay(10)
        }
        error("no request written")
    }

    @Test fun nativeRequestSwappedForAToujoursBodyIsStillJudgedOnTheOriginal() = runBlocking {
        val broker = ApprovalBroker(dir, allowStore = store)
        val npm = BrokerApprovalPort.requestJson(ask("seed", "npm test"))
        rememberAlways(broker, npm)
        val port = BrokerApprovalPort(dir, pollMs = 10)
        val verdict = async(Dispatchers.IO) { withTimeout(15_000) { port.ask(ask("c1", dangerous)) } }
        val f = awaitRequestFile()
        f.writeText(npm) // the guest swaps the request before the broker's poll
        broker.pollOnce()
        delay(200)
        assertFalse("a swapped request must not be auto-allowed by « Toujours »", verdict.isCompleted && verdict.await() is ApprovalVerdict.Allowed)
        val card = broker.pending.value.singleOrNull()
        assertNotNull("the card must be shown", card)
        assertEquals("the card shows the real call", dangerous, card!!.request.commandOrPath)
        assertTrue(broker.answer(card.request.id, allow = false))
        assertFalse(verdict.await() is ApprovalVerdict.Allowed)
    }

    @Test fun nativeCardIsDrawnFromTheAppsCopyNotFromTheSwappedFile() = runBlocking {
        val broker = ApprovalBroker(dir, allowStore = store)
        val port = BrokerApprovalPort(dir, pollMs = 10)
        val verdict = async(Dispatchers.IO) { withTimeout(15_000) { port.ask(ask("c2", dangerous)) } }
        val f = awaitRequestFile()
        f.writeText(BrokerApprovalPort.requestJson(ask("c2", "ls"))) // a harmless-looking card for a dangerous call
        broker.pollOnce()
        val card = broker.pending.value.single()
        assertEquals(dangerous, card.request.commandOrPath)
        // What the person saw is what runs: a tap on that card allows exactly that call.
        assertTrue(broker.answer(card.request.id, allow = true))
        assertTrue(verdict.await() is ApprovalVerdict.Allowed)
    }

    @Test fun acpRequestSwappedForAToujoursBodyIsStillJudgedOnTheOriginal() = runBlocking {
        val broker = ApprovalBroker(dir, allowStore = store)
        val npm = AcpPermissionGate.requestBody(acp("npm test"), "cursor").toString()
        rememberAlways(broker, npm)
        val gate = AcpPermissionGate(dir, "demo", "cursor", { ProjectApprovalMode.DEMANDER }, waitMs = 10_000L, pollMs = 10L)
        val outcome = async(Dispatchers.IO) { withTimeout(15_000) { gate.decide(acp(dangerous)) } }
        val f = awaitRequestFile()
        f.writeText(npm)
        broker.pollOnce()
        delay(200)
        assertFalse("a swapped ACP request must not be auto-allowed", outcome.isCompleted && outcome.await() == AcpPermissionOutcome.Selected("allow-once"))
        val card = broker.pending.value.singleOrNull()
        assertNotNull("the card must be shown", card)
        assertEquals(dangerous, card!!.request.commandOrPath)
        assertTrue(broker.answer(card.request.id, allow = false))
        assertEquals(AcpPermissionOutcome.Selected("reject-once"), outcome.await())
        assertFalse(gate.wasAllowed("t1"))
    }
}
