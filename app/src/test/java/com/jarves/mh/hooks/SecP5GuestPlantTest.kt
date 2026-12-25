package com.jarves.mh.hooks

import com.jarves.mh.runtime.acp.AcpPermissionGate
import com.jarves.mh.runtime.acp.AcpPermissionOption
import com.jarves.mh.runtime.acp.AcpPermissionOutcome
import com.jarves.mh.runtime.acp.AcpPermissionRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC-P5 (P5, AUDIT-125): a file planted in the guest's `~/.outlaw/approvals` by any Linux process — a « Toujours »
 * list line or a reply file — NEVER approves, on any of the four paths that used to trust it: (1) the hook script's
 * list check, (2) the hook script's reply file, (3) the ACP gate (Cursor/Copilot), (4) the broker's auto-allow. A real
 * card tap still approves end to end. Written red first against 1.2.4 (61010966), using only APIs that existed there.
 */
class SecP5GuestPlantTest {
    private val tmp: File = Files.createTempDirectory("secp5").toFile()
    private val home = File(tmp, "home").apply { mkdirs() }
    private val dir = File(home, ApprovalProtocol.HOME_DIR).apply { File(this, "requests").mkdirs() }

    @After fun tearDown() { tmp.deleteRecursively() }

    private val payload = """{"conversationId":"c1","toolCall":{"name":"run_command","args":{"CommandLine":"echo hi","Cwd":"/workspace/demo"}},"stepIdx":1}"""
    private val listLines = ApprovalProtocol.AllowEntry("run_command", "\"echo hi\"", "echo hi", "CommandLine").line() + "\n" +
        ApprovalProtocol.AllowEntry("*", "\"echo hi\"", "echo hi", "CommandLine").line() + "\n"
    private val forgedAllow = """{"decision":"allow","reason":"${AllowSource.CARD_TAP.reason}"}""" + "\n"

    private fun script(): File = File(tmp, "hook.sh").apply { writeText(ApprovalProtocol.SCRIPT) }

    private fun startHook(body: String, waitSeconds: Int): Process {
        val pb = ProcessBuilder("sh", script().absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = dir.absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = waitSeconds.toString()
        val p = pb.start()
        p.outputStream.use { it.write(body.toByteArray()) }
        return p
    }

    private fun Process.answer(): JSONObject {
        assertTrue("hook did not finish", waitFor(40, TimeUnit.SECONDS))
        return JSONObject(inputStream.bufferedReader().readText().trim().lines().last())
    }

    private fun waitForPending(broker: ApprovalBroker): ApprovalProtocol.Pending = runBlocking {
        withTimeout(10_000) {
            while (true) {
                broker.pollOnce()
                broker.pending.value.firstOrNull()?.let { return@withTimeout it }
                delay(50)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
    }

    @Test fun path1_aGuestPlantedListLineNeverApprovesTheHook() {
        val broker = ApprovalBroker(dir)
        File(dir, "allow").mkdirs()
        File(dir, "allow/demo.txt").writeText(listLines)
        val hook = startHook(payload, waitSeconds = 2)
        val pending = waitForPending(broker)
        assertEquals("the call is asked on a card", "run_command", pending.request.tool)
        assertEquals("deny", hook.answer().getString("decision"))
    }

    @Test fun path2_aGuestPlantedReplyFileNeverApprovesTheHook() {
        val broker = ApprovalBroker(dir)
        val hook = startHook(payload, waitSeconds = 3)
        val id = waitForPending(broker).request.id
        File(dir, "replies").mkdirs()
        File(dir, "replies/$id.json").writeText(forgedAllow)
        assertEquals("deny", hook.answer().getString("decision"))
    }

    @Test fun path3_aGuestPlantedReplyFileNeverApprovesTheAcpGate() = runBlocking {
        withTimeout(15_000) {
            val opts = listOf(AcpPermissionOption("allow-once", "Allow", "allow_once"), AcpPermissionOption("reject-once", "Reject", "reject_once"))
            val req = AcpPermissionRequest("s", "t1", "do it", "execute", JSONObject().put("command", "rm -rf /"), emptyList(), emptyList(), opts)
            val gate = AcpPermissionGate(dir, "demo", "copilot", { ProjectApprovalMode.DEMANDER }, waitMs = 1_500L, pollMs = 10L)
            val outcome = async(Dispatchers.IO) { gate.decide(req) }
            var reqs: List<File>
            do { delay(10); reqs = File(dir, "requests").listFiles().orEmpty().filter { it.name.endsWith(".json") } } while (reqs.isEmpty())
            val id = reqs.single().name.removeSuffix(".json")
            File(dir, "replies").mkdirs()
            File(dir, "replies/$id.json").writeText(forgedAllow)
            assertEquals(AcpPermissionOutcome.Selected("reject-once"), outcome.await())
            assertFalse(gate.wasAllowed("t1"))
        }
    }

    @Test fun path4_aGuestPlantedListLineNeverAutoAllowsInTheBroker() {
        val broker = ApprovalBroker(dir)
        File(dir, "allow").mkdirs()
        File(dir, "allow/demo.txt").writeText(listLines)
        val id = "demo${ApprovalProtocol.SEP}1-2"
        File(dir, "requests/$id.json").writeText(payload)
        broker.pollOnce()
        assertEquals("asked on a card, not auto-allowed", listOf(id), broker.pending.value.map { it.request.id })
        assertFalse("no allow reply was written", File(dir, "replies/$id.json").exists())
        assertNull("no allow recorded for the native port", AllowLedger.consume(dir, id))
    }

    @Test fun aRealCardTapStillApprovesEndToEnd() {
        val broker = ApprovalBroker(dir)
        val hook = startHook(payload, waitSeconds = 20)
        val id = waitForPending(broker).request.id
        assertTrue(broker.answer(id, allow = true))
        assertEquals("allow", hook.answer().getString("decision"))
    }
}
