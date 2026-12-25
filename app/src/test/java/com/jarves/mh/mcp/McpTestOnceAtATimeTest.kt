package com.jarves.mh.mcp

import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NET11-i (RV-NET11 SHOULD-3 / RV-FINALC SHOULD-2): a second « Tester » while the first test of the same server still
 * runs starts no second probe and answers at once; the first test still owns `testing` (it stays set until the first
 * test ends, then clears) and its result is the one kept.
 */
class McpTestOnceAtATimeTest {
    private val tmp: File = Files.createTempDirectory("net11i").toFile()

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun assertAlreadyRunning(r: McpTestResult?) {
        assertTrue("the second test answers at once, without a second probe (got $r)", r is McpTestResult.Failed)
        assertEquals(McpTestResult.ALREADY_RUNNING, (r as McpTestResult.Failed).error.detail)
    }

    @Test fun aSecondProjectServerTestWhileTheFirstRunsStartsNoSecondProbe() = runBlocking {
        File(tmp, ".outlaw/mcp.json").apply { parentFile?.mkdirs() }.writeText("""{"mcpServers":{"remote":{"url":"https://mcp.example.com/mcp"}}}""")
        val probes = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val repo = ProjectMcpRepository(tmp, File(tmp, "consent.json"), probe = {
            probes.incrementAndGet(); started.complete(Unit); release.await(); McpTestResult.Ok(listOf("t"), 1)
        })
        repo.list()
        val id = repo.state.value.servers.single().id
        try {
            val first = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { repo.test(id) }
            withTimeout(10_000) { started.await() }
            val second = async(Dispatchers.Default) { repo.test(id) }
            assertAlreadyRunning(withTimeoutOrNull(5_000) { second.await() })
            assertEquals("one probe only", 1, probes.get())
            assertTrue("the first test still owns `testing`", id in repo.state.value.testing)
            release.complete(Unit)
            assertTrue(withTimeout(10_000) { first.await() } is McpTestResult.Ok)
            assertEquals(emptySet<String>(), repo.state.value.testing)
            assertEquals(1, probes.get())
        } finally {
            release.complete(Unit)
        }
    }

    @Test fun aSecondAgyServerTestWhileTheFirstRunsStartsNoSecondProbe() = runBlocking {
        val home = File(tmp, "home")
        File(home, McpConfig.HOME_PATH).apply { parentFile?.mkdirs() }.writeText("""{"mcpServers":{"local":{"command":"srv"}}}""")
        val runs = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val exec = object : LinuxExec {
            override fun available() = true
            override fun guestHome() = home
            override fun toolsDir() = ExecDir(tmp, "/root")
            override suspend fun run(
                argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?,
            ): ExecResult { runs.incrementAndGet(); started.complete(Unit); release.await(); return ExecResult(1, "") }
        }
        val repo = AgyMcpRepository(exec, agyPath = { null })
        repo.list()
        val id = repo.state.value.servers.single().id
        try {
            val first = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { repo.test(id) }
            withTimeout(10_000) { started.await() }
            val second = async(Dispatchers.Default) { repo.test(id) }
            assertAlreadyRunning(withTimeoutOrNull(5_000) { second.await() })
            assertEquals("one probe only", 1, runs.get())
            assertTrue("the first test still owns `testing`", id in repo.state.value.testing)
            release.complete(Unit)
            withTimeout(10_000) { first.await() }
            assertEquals(emptySet<String>(), repo.state.value.testing)
            assertEquals(1, runs.get())
        } finally {
            release.complete(Unit)
        }
    }
}
