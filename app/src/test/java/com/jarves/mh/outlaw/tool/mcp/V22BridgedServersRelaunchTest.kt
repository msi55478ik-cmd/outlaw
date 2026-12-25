package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.outlaw.tool.HostProcessLauncher
import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * v22-mcp R3 (critic R2 S-4): through the real [BridgedServers] and a real python3 stdio server, a server that dies AFTER it
 * connected is relaunched on the capped backoff (fake clock): not before its wait, then again; one that keeps dying soon
 * after each start waits twice as long each time, and one that stayed up a minute starts fresh.
 */
class V22BridgedServersRelaunchTest {
    private fun python(): String? = listOf("/usr/bin/python3", "/usr/local/bin/python3", "/bin/python3").firstOrNull { File(it).canExecute() }

    @Test fun aServerThatDiesAfterItConnectedIsRelaunchedOnTheBackoff() = runBlocking {
        val py = python()
        Assume.assumeTrue("python3 is not on this host", py != null)
        val tmp = Files.createTempDirectory("v22rl").toFile()
        val procs = ArrayList<Process>()
        val host = HostProcessLauncher()
        val launcher = ProcessLauncher { argv, cwd, env, log -> host.launch(argv, cwd, env, log).also { synchronized(procs) { procs += it } } }
        var now = 0L
        val bridged = BridgedServers(launcher, File(tmp, "bridge"), vault = { null }, connectTimeoutMs = 20_000, clock = { now })
        val ctx = OutlawBridgeHub.contextFor("p", "demo", File(tmp, "ws").apply { mkdirs() })
        val script = File(tmp, "echo.py").apply { writeText(V22OutlawBridgeTest.ECHO_PY) }
        val echo = McpServer("echo", "echo", McpTransport.STDIO, command = py!!, args = listOf("-u", script.path), scope = McpScope.USER)
        fun launches() = synchronized(procs) { procs.size }
        suspend fun names() = bridged.tools(ctx, listOf(echo)).map { it.spec.name }
        /** Kills the live server, then lists until the bridge has seen it go (real time, a few seconds at most). */
        suspend fun killAndNotice() {
            synchronized(procs) { procs.last() }.apply { destroyForcibly(); waitFor() }
            repeat(250) {
                if (names().isEmpty() && bridged.lastFailures["p"].orEmpty().any { it.server.name == "echo" }) return
                delay(20)
            }
            throw AssertionError("the bridge never noticed the server had stopped")
        }
        try {
            assertEquals(1, names().size)
            assertEquals(1, launches())

            killAndNotice()
            assertTrue(bridged.lastFailures.getValue("p").single().reason.contains("stopped"))
            repeat(3) { names() }
            assertEquals("not relaunched on every call", 1, launches())
            now += 4_999; assertTrue(names().isEmpty()); assertEquals(1, launches())
            now += 1; assertEquals("relaunched once its 5 s are over", 1, names().size); assertEquals(2, launches())
            assertTrue(bridged.lastFailures.getValue("p").isEmpty())

            now += 2_000; names()
            killAndNotice()                               // died 2 s after its relaunch: the wait doubles
            now += 9_999; assertTrue(names().isEmpty()); assertEquals(2, launches())
            now += 1; assertEquals(1, names().size); assertEquals(3, launches())

            now += 60_000; names()                         // stayed up a minute: forgotten
            killAndNotice()
            now += 5_000; assertEquals(1, names().size); assertEquals(4, launches())
        } finally {
            bridged.closeAll()
            synchronized(procs) { procs.forEach { it.destroyForcibly() } }
            tmp.deleteRecursively()
        }
    }
}
