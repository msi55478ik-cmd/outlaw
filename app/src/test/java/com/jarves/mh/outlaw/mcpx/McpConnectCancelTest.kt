package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.HostProcessLauncher
import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.outlaw.tool.mcp.McpServers
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.impl.ExecDir
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * NET11-g (RV-NET11 SHOULD-1): cancelling a run while an MCP server is still connecting is a cancellation, not a
 * « failed server »: connectAll must not return a Failed entry for it, and the half-started server is still closed.
 */
class McpConnectCancelTest {
    private val tmp: File = Files.createTempDirectory("net11g").toFile()

    @After fun tearDown() { tmp.deleteRecursively() }

    @Test fun aRunCancelledWhileAServerConnectsIsNotReportedAsAFailedServer() = runBlocking {
        val started = CompletableDeferred<Process>()
        val host = HostProcessLauncher()
        // A server that never answers « initialize »: connect() is suspended in the handshake when the run is cancelled.
        val launcher = ProcessLauncher { _, cwd, env, log -> host.launch(listOf("sleep", "60"), cwd, env, log).also { started.complete(it) } }
        val servers = McpServers(launcher, File(tmp, "mcpwork"), connectTimeoutMs = 60_000)
        val server = McpServer(id = "s", name = "s", transport = McpTransport.STDIO, command = "srv", scope = McpScope.USER)
        val returned = AtomicReference<Pair<List<McpServers.Connected>, List<McpServers.Failed>>?>(null)
        val job = launch(Dispatchers.Default) { returned.set(servers.connectAll(listOf(server), ExecDir(tmp, "/workspace/p"))) }
        val process = withTimeout(10_000) { started.await() }
        delay(300)
        job.cancelAndJoin()
        // The red half of this test (NET11-g): before the fix connectAll came back with a Failed entry after the cancel.
        assertNull("a cancelled connect must propagate, not come back as a Failed server", returned.get())
        // A guard only (the old code closed the process too): the half-started server must not be left running.
        withTimeout(10_000) { while (process.isAlive) delay(50) }
        assertFalse("the half-started server is closed", process.isAlive)
    }
}
