package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ProjectApprovalMode
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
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
 * v2k: an ACP agent kept warm between two messages of one chat ([AcpWarmLink]): the next message goes to the same ACP
 * session (no second initialize / session/new), the liveness ping answers, a deaf agent is detected within the timeout,
 * a turn that does not keep the agent closes it as before, and between turns no permission can be granted. Driven
 * against the scripted ACP agent ([FakeAcpAgent]); the real agents (arm64, in PRoot) are NOT run: UNVERIFIED on a phone.
 */
class V2kAcpWarmTest {
    private val tmp: File = Files.createTempDirectory("v2k-acp").toFile()
    private val approvals = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    @After fun tearDown() { tmp.deleteRecursively() }

    /** The client side of [QueuePipe], counting what the client asked the agent. */
    private class Counting(val inner: AcpTransport) : AcpTransport {
        val methods: MutableList<String> = Collections.synchronizedList(ArrayList())
        override fun readLine(): String? = inner.readLine()
        override fun writeLine(line: String) {
            runCatching { org.json.JSONObject(line).optString("method") }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { methods += it }
            inner.writeLine(line)
        }
        override fun close() = inner.close()
    }

    private fun gate() = AcpPermissionGate(approvals, "proj", "cursor", { ProjectApprovalMode.AUTO }, waitMs = 2_000L, pollMs = 20L)

    private fun runner(transport: AcpTransport, events: MutableList<AcpTurnEvent>, keepAlive: Boolean) =
        AcpTurnRunner(AcpEngines.CURSOR, transport, gate(), { ProjectApprovalMode.AUTO }, { events += it }, 10_000L, keepAlive = keepAlive)

    private fun text(events: List<AcpTurnEvent>) = events.filterIsInstance<AcpTurnEvent.Text>().joinToString("") { it.delta }

    @Test
    fun theSecondMessageGoesToTheSameAcpSession() = runBlocking {
        val pipe = QueuePipe().also { it.startAgent("stream") }
        val transport = Counting(pipe.client)
        val first = Collections.synchronizedList(ArrayList<AcpTurnEvent>())
        val r1 = runner(transport, first, keepAlive = true)
        val res1 = withTimeout(20_000) { withContext(Dispatchers.IO) { r1.run("/workspace/proj", "hello") } }
        assertTrue(res1.completed)
        val link = r1.keptLink
        assertNotNull("a completed keep-alive turn keeps the agent", link)
        assertTrue(link!!.isOpen)
        assertEquals("Hello", text(first))

        assertTrue("the warm agent answers the liveness ping", withContext(Dispatchers.IO) { link.ping(3_000) })
        val second = Collections.synchronizedList(ArrayList<AcpTurnEvent>())
        val r2 = runner(link.transport, second, keepAlive = true)
        val res2 = withTimeout(20_000) { withContext(Dispatchers.IO) { r2.runWarm(link, "again") } }
        assertTrue(res2.completed)
        assertEquals("the second turn's text reaches the second turn only", "Hello", text(second))
        assertEquals("Hello", text(first))
        assertEquals(1, transport.methods.count { it == "initialize" })
        assertEquals(1, transport.methods.count { it == "session/new" })
        assertEquals(2, transport.methods.count { it == "session/prompt" })
        assertTrue(r2.keptLink === link)
        link.close("test end")
        assertFalse(link.isOpen)
    }

    @Test
    fun aDeafWarmAgentFailsThePingWithinTheTimeout() = runBlocking {
        val pipe = QueuePipe().also { it.startAgent("deaf_after_first") }
        val events = Collections.synchronizedList(ArrayList<AcpTurnEvent>())
        val r1 = runner(pipe.client, events, keepAlive = true)
        assertTrue(withTimeout(20_000) { withContext(Dispatchers.IO) { r1.run("/workspace/proj", "hello") } }.completed)
        val link = r1.keptLink!!
        val t0 = System.currentTimeMillis()
        assertFalse("no answer = silent", withContext(Dispatchers.IO) { link.ping(500) })
        assertTrue(System.currentTimeMillis() - t0 < 5_000)
        link.close("test end")
    }

    @Test
    fun aClosedLinkIsNotAlive() = runBlocking {
        val pipe = QueuePipe().also { it.startAgent("stream") }
        val r1 = runner(pipe.client, Collections.synchronizedList(ArrayList()), keepAlive = true)
        assertTrue(withTimeout(20_000) { withContext(Dispatchers.IO) { r1.run("/workspace/proj", "hello") } }.completed)
        val link = r1.keptLink!!
        link.close("engine switch")
        assertFalse(link.isOpen)
        assertFalse(withContext(Dispatchers.IO) { link.ping(500) })
    }

    @Test
    fun aTurnThatDoesNotKeepTheAgentClosesItAsBefore() = runBlocking {
        val pipe = QueuePipe().also { it.startAgent("stream") }
        val transport = Counting(pipe.client)
        val r = runner(transport, Collections.synchronizedList(ArrayList()), keepAlive = false)
        assertTrue(withTimeout(20_000) { withContext(Dispatchers.IO) { r.run("/workspace/proj", "hello") } }.completed)
        assertNull(r.keptLink)
        assertFalse("no extra request on a cold turn", transport.methods.contains(AcpClient.PING_METHOD))
    }

    @Test
    fun aCancelledTurnIsNeverKept() = runBlocking {
        val pipe = QueuePipe().also { it.startAgent("stream") }
        val r = runner(pipe.client, Collections.synchronizedList(ArrayList()), keepAlive = true)
        r.cancel()
        withTimeout(20_000) { withContext(Dispatchers.IO) { r.run("/workspace/proj", "hello") } }
        assertNull("a stop never leaves a warm agent behind", r.keptLink)
    }

    @Test
    fun betweenTurnsEveryPermissionIsRefused() = runBlocking {
        val pipe = QueuePipe().also { it.startAgent("stream") }
        val r1 = runner(pipe.client, Collections.synchronizedList(ArrayList()), keepAlive = true)
        assertTrue(withTimeout(20_000) { withContext(Dispatchers.IO) { r1.run("/workspace/proj", "hello") } }.completed)
        val link = r1.keptLink!!
        val asked = AtomicInteger(0)
        val request = AcpPermissionRequest(
            sessionId = link.sessionId, toolCallId = "t9", title = "rm -rf build", kind = "execute", rawInput = null,
            locations = emptyList(), diffs = emptyList(),
            options = listOf(AcpPermissionOption("a1", "Allow", "allow_once"), AcpPermissionOption("r1", "Reject", AcpOptionKinds.REJECT_ONCE)),
        )
        val outcome = link.permissionRoute().decide(request).also { asked.incrementAndGet() }
        assertEquals(AcpPermissionOutcome.Selected("r1"), outcome)
        assertEquals(1, asked.get())
        link.close("test end")
    }
}
