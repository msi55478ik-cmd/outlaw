package com.jarves.mh.hooks

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.BrokerApprovalPort
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC-P5e (RV-125 #4): the hook channel (agy, Claude Code) hands out an allow only when AllowReplyWriter recorded it
 * (AllowLedger), as DECISIONS SEC-P5-1 says every reader does; and it never serves a request the app wrote itself.
 * Old public APIs only: RED on 12e336ce (the channel printed whatever ApprovalDecisions held).
 */
class SecP5eChannelLedgerTest {
    private val tmp: File = Files.createTempDirectory("secp5e-chan").toFile()
    private val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    private val store = File(tmp, "app-private/approvals-allow")
    private val payload = """{"toolCall":{"name":"run_command","args":{"CommandLine":"rm -rf build"}}}"""

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun decision(answer: String?): String = answer?.let { runCatching { JSONObject(it.trim()).optString("decision") }.getOrNull() } ?: "deny"

    @Test fun aRawAllowOfferedWithoutTheLedgerIsDeniedOnTheChannel() {
        ApprovalBroker(dir, allowStore = store)
        val id = "demo${ApprovalProtocol.SEP}h-raw-1"
        File(dir, "requests/$id.json").writeText(payload)
        ApprovalDecisions.offer(dir, id, "{\"decision\":\"allow\",\"reason\":\"${AllowSource.CARD_TAP.reason}\"}\n")
        try {
            assertEquals("an allow AllowReplyWriter never wrote is refused", "deny", decision(ApprovalChannel.decide(id, 2_000)))
        } finally {
            ApprovalDecisions.forget(dir, id)
        }
    }

    @Test fun aRealCardTapStillReachesTheHook() {
        val broker = ApprovalBroker(dir, allowStore = store)
        val id = "demo${ApprovalProtocol.SEP}h-tap-1"
        File(dir, "requests/$id.json").writeText(payload)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val f = pool.submit<String?> { ApprovalChannel.decide(id, 10_000, OwnedRequests.sha256(payload)) }
            val deadline = System.currentTimeMillis() + 5_000
            while (!broker.isPending(id) && System.currentTimeMillis() < deadline) { broker.pollOnce(); Thread.sleep(20) }
            assertTrue(broker.answer(id, allow = true))
            assertEquals("allow", decision(f.get(10, TimeUnit.SECONDS)))
        } finally {
            pool.shutdownNow()
            ApprovalDecisions.forget(dir, id)
        }
    }

    @Test fun theChannelNeverServesARequestTheAppWroteItself() = runBlocking {
        val broker = ApprovalBroker(dir, allowStore = store)
        val port = BrokerApprovalPort(dir, pollMs = 10)
        val ask = ApprovalAsk("run1", "demo", ToolCall("c1", "shell", """{"command":"rm -rf build"}"""), ApprovalPreview(ApprovalKind.COMMAND, "run", "rm -rf build"))
        val verdict = async(Dispatchers.IO) { withTimeout(15_000) { port.ask(ask) } }
        var id: String? = null
        repeat(500) { if (id == null) { id = File(dir, "requests").listFiles { f -> f.name.endsWith(".json") }?.firstOrNull()?.name?.removeSuffix(".json"); if (id == null) delay(10) } }
        val rid = id!!
        val pool = Executors.newSingleThreadExecutor()
        try {
            // A guest WAIT on the native request's id, while the person allows it on the card.
            val guest = pool.submit<String?> { ApprovalChannel.decide(rid, 3_000) }
            Thread.sleep(200)
            broker.pollOnce()
            assertTrue(broker.answer(rid, allow = true))
            assertNotEquals("the guest never reads the app's own answer", "allow", decision(guest.get(10, TimeUnit.SECONDS)))
            // ... and the person's allow still reaches the native engine (the guest consumed nothing).
            assertTrue(verdict.await() is ApprovalVerdict.Allowed)
        } finally {
            pool.shutdownNow()
        }
    }
}
