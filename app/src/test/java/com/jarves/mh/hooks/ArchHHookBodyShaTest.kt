package com.jarves.mh.hooks

import java.io.File
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H (RV-125 #3): the hook's request file lives in the guest and can be swapped between the hook writing it and the
 * app judging it. The hook now sends `WAIT <id> <sha256 of the body it wrote>` and the channel hands out an allow only
 * when the body the person (or « Toujours ») allowed is exactly that one. Runs the real loopback channel, the real broker,
 * and the real hook script under `sh`. Old public APIs only: RED on b71660fc (the channel ignored the body).
 */
class ArchHHookBodyShaTest {
    private val tmp: File = Files.createTempDirectory("archh-sha").toFile()
    private val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    private val store = File(tmp, "app-private/approvals-allow")
    private val shown = """{"toolCall":{"name":"run_command","args":{"CommandLine":"ls"}}}"""
    private val wrote = """{"toolCall":{"name":"run_command","args":{"CommandLine":"rm -rf /workspace"}}}"""
    private val pool = Executors.newCachedThreadPool()

    @After fun tearDown() { pool.shutdownNow(); tmp.deleteRecursively() }

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun decision(answer: String?): String =
        answer?.let { runCatching { JSONObject(it.trim()).optString("decision") }.getOrNull() } ?: "deny"

    /** Sends [line] on the app's real loopback channel, as the hook does, and returns the one-line answer. */
    private fun waitOnSocket(line: String): java.util.concurrent.Future<String?> = pool.submit<String?> {
        Socket("127.0.0.1", ApprovalChannel.port()).use { s ->
            s.soTimeout = 20_000
            s.getOutputStream().apply { write((line + "\n").toByteArray()); flush() }
            s.getInputStream().bufferedReader().readLine()
        }
    }

    private fun tapAllowWhenShown(broker: ApprovalBroker, id: String) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!broker.isPending(id) && System.currentTimeMillis() < deadline) { broker.pollOnce(); Thread.sleep(20) }
        assertTrue("the card was shown", broker.isPending(id))
        assertTrue(broker.answer(id, allow = true))
    }

    @Test fun aRequestFileSwappedBeforeTheCardGetsNoAllow() {
        val broker = ApprovalBroker(dir, allowStore = store)
        val id = "demo${ApprovalProtocol.SEP}sha-swap-1"
        // The hook wrote [wrote]; a guest process replaced the file with a harmless-looking body before the app read it.
        File(dir, "requests/$id.json").writeText(shown)
        val hook = waitOnSocket("WAIT $id ${sha(wrote)}")
        tapAllowWhenShown(broker, id)
        assertEquals("the person allowed `ls`, not what the hook will run", "deny", decision(hook.get(20, TimeUnit.SECONDS)))
    }

    @Test fun theBodyThePersonSawIsAllowed() {
        val broker = ApprovalBroker(dir, allowStore = store)
        val id = "demo${ApprovalProtocol.SEP}sha-same-1"
        File(dir, "requests/$id.json").writeText(shown)
        val hook = waitOnSocket("WAIT $id ${sha(shown)}")
        tapAllowWhenShown(broker, id)
        assertEquals("allow", decision(hook.get(20, TimeUnit.SECONDS)))
    }

    @Test fun aWaitWithoutTheBodyShaNeverGetsAnAllow() {
        val broker = ApprovalBroker(dir, allowStore = store)
        val id = "demo${ApprovalProtocol.SEP}sha-none-1"
        File(dir, "requests/$id.json").writeText(shown)
        val hook = waitOnSocket("WAIT $id")
        tapAllowWhenShown(broker, id)
        assertNotEquals("an unbound WAIT reads no allow", "allow", decision(hook.get(20, TimeUnit.SECONDS)))
    }

    @Test fun theRealHookScriptStillGetsTheCardsAllow() {
        val broker = ApprovalBroker(dir, allowStore = store)
        val script = File(tmp, "hook.sh").apply { writeText(ApprovalProtocol.SCRIPT.replace("@PORT@", ApprovalChannel.port().toString())) }
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = dir.absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = "20"
        val p = pb.start()
        p.outputStream.use { it.write(wrote.toByteArray()) }
        val deadline = System.currentTimeMillis() + 10_000
        while (broker.pending.value.isEmpty() && System.currentTimeMillis() < deadline) { broker.pollOnce(); Thread.sleep(20) }
        val id = broker.pending.value.single().request.id
        assertTrue(broker.answer(id, allow = true))
        assertTrue("hook finished", p.waitFor(30, TimeUnit.SECONDS))
        assertEquals("allow", decision(p.inputStream.bufferedReader().readText().trim()))
    }
}
