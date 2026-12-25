package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.HostProcessLauncher
import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * v22-mcp R4 (critic R3 S-2): the native « Outlaw » engine's [NativeMcpPool] gets the bridge's dead-server rule
 * (OutlawBridgeHub's BridgedServers, ReconnectBackoff: 5 s doubling to 5 min, forgotten after a minute up), on a fake clock:
 * - a server that cannot start is tried once, then only after its wait, not with a 30 s connect on every run;
 * - a server that dies AFTER it connected is dropped and relaunched on the same wait (it used to stay listed, dead, until
 *   the config changed or the app restarted);
 * - a project server the person refused is not parked on the wait: the next run asks again, as before.
 */
class V22NativeMcpPoolBackoffTest {
    private val noAsk = ApprovalPort { throw AssertionError("a USER server never asks") }

    private fun consent(tmp: File, project: File, port: ApprovalPort = noAsk) =
        ProjectMcpConsent(File(tmp, "consent.json"), port, project, "demo", { "run-1" }, { ProjectApprovalMode.DEMANDER }, timeoutMs = 2_000)

    @Test fun aServerThatCannotStartIsNotRetriedOnEveryRun() = runBlocking {
        val tmp = Files.createTempDirectory("v22nbo").toFile()
        try {
            var now = 0L
            val launches = AtomicInteger()
            val launcher = ProcessLauncher { _, _, _, _ -> launches.incrementAndGet(); throw java.io.IOException("no such command") }
            val dead = McpServer(id = "dead", name = "dead", transport = McpTransport.STDIO, command = "nope", scope = McpScope.USER)
            var declared = listOf(dead)
            val pool = NativeMcpPool(launcher, guestHome = { null }, workDir = File(tmp, "w"), connectTimeoutMs = 1_000, extraServers = { declared }, clock = { now })
            val project = File(tmp, "ws").apply { mkdirs() }
            val ctx = ToolContext("run-1", "p", "demo", project, "/workspace/demo")
            val c = consent(tmp, project)
            repeat(5) { pool.tools(ctx, c) }
            assertEquals("one try, not one per run", 1, launches.get())
            assertEquals("dead", pool.lastFailures.getValue("p").single().server.name)
            now += 4_999; pool.tools(ctx, c); assertEquals(1, launches.get())
            assertEquals("still shown as failed while it waits", "dead", pool.lastFailures.getValue("p").single().server.name)
            now += 1; pool.tools(ctx, c); assertEquals(2, launches.get())
            now += 9_999; pool.tools(ctx, c); assertEquals(2, launches.get())
            now += 1; pool.tools(ctx, c); assertEquals(3, launches.get())
            // the person edits the server: it is tried at once
            declared = listOf(dead.copy(args = listOf("--fixed")))
            pool.tools(ctx, c); assertEquals(4, launches.get())
            pool.closeAll()
        } finally { tmp.deleteRecursively() }
    }

    @Test fun aRefusedProjectServerIsAskedAgainOnTheNextRun_notParkedOnTheWait() = runBlocking {
        val tmp = Files.createTempDirectory("v22nrf").toFile()
        try {
            val launches = AtomicInteger()
            val asks = AtomicInteger()
            val launcher = ProcessLauncher { _, _, _, _ -> launches.incrementAndGet(); throw java.io.IOException("must not start") }
            val project = File(tmp, "ws").apply { mkdirs() }
            File(project, McpServers.PROJECT_FILE).apply { parentFile?.mkdirs() }
                .writeText("""{"mcpServers":{"proj":{"command":"node","args":["proj.js"]}}}""")
            val pool = NativeMcpPool(launcher, guestHome = { null }, workDir = File(tmp, "w"), connectTimeoutMs = 1_000, clock = { 0L })
            val ctx = ToolContext("run-1", "p", "demo", project, "/workspace/demo")
            val c = consent(tmp, project, ApprovalPort { asks.incrementAndGet(); ApprovalVerdict.Refused(RefusalReason.DENIED) })
            pool.tools(ctx, c)
            pool.tools(ctx, c)
            assertEquals("each run asks again (a no is not a crash to wait out)", 2, asks.get())
            assertEquals(0, launches.get())
            assertEquals("proj", pool.lastFailures.getValue("p").single().server.name)
            pool.closeAll()
        } finally { tmp.deleteRecursively() }
    }

    private fun python(): String? = listOf("/usr/bin/python3", "/usr/local/bin/python3", "/bin/python3").firstOrNull { File(it).canExecute() }

    @Test fun aServerThatDiesAfterItConnectedIsRelaunchedOnTheBackoff() = runBlocking {
        val py = python()
        Assume.assumeTrue("python3 is not on this host", py != null)
        val tmp = Files.createTempDirectory("v22nrl").toFile()
        val procs = ArrayList<Process>()
        val host = HostProcessLauncher()
        val launcher = ProcessLauncher { argv, cwd, env, log -> host.launch(argv, cwd, env, log).also { synchronized(procs) { procs += it } } }
        var now = 0L
        val script = File(tmp, "echo.py").apply { writeText(V22OutlawBridgeTest.ECHO_PY) }
        val echo = McpServer("echo", "echo", McpTransport.STDIO, command = py!!, args = listOf("-u", script.path), scope = McpScope.USER)
        val pool = NativeMcpPool(launcher, guestHome = { null }, workDir = File(tmp, "w"), connectTimeoutMs = 20_000, extraServers = { listOf(echo) }, clock = { now })
        val project = File(tmp, "ws").apply { mkdirs() }
        val ctx = ToolContext("run-1", "p", "demo", project, "/workspace/demo")
        val c = consent(tmp, project)
        fun launches() = synchronized(procs) { procs.size }
        suspend fun names() = pool.tools(ctx, c).map { it.spec.name }
        /** Kills the live server, then runs until the pool has seen it go (real time, a few seconds at most). */
        suspend fun killAndNotice() {
            synchronized(procs) { procs.last() }.apply { destroyForcibly(); waitFor() }
            repeat(250) {
                if (names().isEmpty() && pool.lastFailures["p"].orEmpty().any { it.server.name == "echo" }) return
                delay(20)
            }
            throw AssertionError("the pool never noticed the server had stopped")
        }
        try {
            assertEquals(1, names().size)
            assertEquals(1, launches())

            killAndNotice()
            assertTrue(pool.lastFailures.getValue("p").single().reason.contains("stopped"))
            repeat(3) { names() }
            assertEquals("not relaunched on every run", 1, launches())
            now += 4_999; assertTrue(names().isEmpty()); assertEquals(1, launches())
            now += 1; assertEquals("relaunched once its 5 s are over", 1, names().size); assertEquals(2, launches())
            assertTrue(pool.lastFailures.getValue("p").isEmpty())

            now += 2_000; names()
            killAndNotice()                               // died 2 s after its relaunch: the wait doubles
            now += 9_999; assertTrue(names().isEmpty()); assertEquals(2, launches())
            now += 1; assertEquals(1, names().size); assertEquals(3, launches())

            now += 60_000; names()                         // stayed up a minute: forgotten
            killAndNotice()
            now += 5_000; assertEquals(1, names().size); assertEquals(4, launches())
        } finally {
            pool.closeAll()
            synchronized(procs) { procs.forEach { it.destroyForcibly() } }
            tmp.deleteRecursively()
        }
    }
}
