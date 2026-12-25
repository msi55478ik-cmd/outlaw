package com.jarves.mh.mcp

import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NET11-f (RV-FINALC MUST-1): leaving the MCP screen while « Tester » runs cancels the test. The server must not stay in
 * `testing` (« Test en cours… », button disabled) for the rest of the app's life — for the project repository and agy's.
 */
class McpTestCancelClearsTestingTest {
    private val tmp: File = Files.createTempDirectory("net11f").toFile()

    @After fun tearDown() { tmp.deleteRecursively() }

    @Test fun aCancelledProjectServerTestLeavesTesting() = runBlocking {
        File(tmp, ".outlaw/mcp.json").apply { parentFile?.mkdirs() }.writeText("""{"mcpServers":{"remote":{"url":"https://mcp.example.com/mcp"}}}""")
        val started = CompletableDeferred<Unit>()
        val repo = ProjectMcpRepository(tmp, File(tmp, "consent.json"), probe = { started.complete(Unit); awaitCancellation() })
        repo.list()
        val id = repo.state.value.servers.single().id
        val job = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { repo.test(id) }
        withTimeout(10_000) { started.await() }
        assertTrue("testing while the probe runs", id in repo.state.value.testing)
        job.cancelAndJoin()
        assertEquals("a cancelled test must leave `testing`", emptySet<String>(), repo.state.value.testing)
    }

    @Test fun aCancelledAgyServerTestLeavesTesting() = runBlocking {
        val home = File(tmp, "home")
        File(home, McpConfig.HOME_PATH).apply { parentFile?.mkdirs() }.writeText("""{"mcpServers":{"local":{"command":"srv"}}}""")
        val started = CompletableDeferred<Unit>()
        val exec = object : LinuxExec {
            override fun available() = true
            override fun guestHome() = home
            override fun toolsDir() = ExecDir(tmp, "/root")
            override suspend fun run(
                argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?,
            ): ExecResult { started.complete(Unit); awaitCancellation() }
        }
        val repo = AgyMcpRepository(exec, agyPath = { null })
        repo.list()
        val id = repo.state.value.servers.single().id
        val job = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { repo.test(id) }
        withTimeout(10_000) { started.await() }
        assertTrue(id in repo.state.value.testing)
        job.cancelAndJoin()
        assertEquals("a cancelled test must leave `testing`", emptySet<String>(), repo.state.value.testing)
    }
}
