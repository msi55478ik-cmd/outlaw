package com.jarves.mh.outlaw.tool

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** IDEAS-1c: « Passer en arrière-plan » (IDEAS1-c) on a real host shell. */
class ShellDetachTest {
    private val k = ToolTestKit()
    private val ledger = ProcessLedger(HostProcessLauncher(), File(k.tmp, "logs"))
    private val sh = ShellTool(HostLinuxExec(File(k.tmp, "home").apply { mkdirs() }), ledger)

    @After fun done() {
        ledger.list().forEach { it.process.destroy() }
        k.close()
    }

    @Test fun aLongCommandMovedToTheBackgroundReturnsAtOnceAndKeepsRunningInTheLedger() = runBlocking {
        val call = k.call(ShellTool.NAME, "command" to "echo debut; sleep 30; echo fin", "timeout_ms" to 60000)
        val res = async(Dispatchers.IO) { sh.run(call, k.context) }
        withTimeout(10_000) { while (call.id !in ShellDetach.active.value) delay(20) }
        assertTrue(ShellDetach.canDetach(call.id))
        assertTrue(ShellDetach.request(call.id))
        val out = withTimeout(5_000) { res.await() }
        assertFalse(out.content, out.isError)
        assertTrue(out.content, out.content.contains("process_output"))
        val e = ledger.list().single()
        assertTrue(e.alive)
        assertFalse(call.id in ShellDetach.active.value)
        withTimeout(10_000) { while (!e.log.readText().contains("debut")) delay(50) }
        e.process.destroy()
        withTimeout(10_000) { while (e.alive) delay(20) }
        assertFalse(e.log.readText().contains("fin"))
    }

    @Test fun aShortCommandIsNotMovedAndLeavesNothingInTheLedger() = runBlocking {
        val out = sh.run(k.call(ShellTool.NAME, "command" to "echo bonjour"), k.context)
        assertTrue(out.content, out.content.contains("bonjour"))
        assertTrue(out.content, out.content.contains("exit code 0"))
        assertTrue(ledger.list().isEmpty())
        assertTrue(ShellDetach.active.value.isEmpty())
    }

    @Test fun theForegroundTimeoutStillStopsACommandNobodyMoved() = runBlocking {
        val out = withTimeout(20_000) { sh.run(k.call(ShellTool.NAME, "command" to "sleep 30", "timeout_ms" to 1000), k.context) }
        assertTrue(out.content, out.content.contains("timed out"))
        assertTrue(out.isError)
        assertTrue(ledger.list().isEmpty())
        assertTrue(ShellDetach.active.value.isEmpty())
    }

    /** IDEAS-1d (RV-IDEAS1 MUST-1): list() is read by stopAll while start()/adopt() write the same map from other threads. */
    @Test fun theLedgerReadsItsMapUnderTheSameLockAsItsWrites() {
        val c = ProcessLedger::class.java
        assertTrue(java.lang.reflect.Modifier.isSynchronized(c.getMethod("list", String::class.java).modifiers))
        assertTrue(java.lang.reflect.Modifier.isSynchronized(c.getMethod("adopt", String::class.java, String::class.java, File::class.java, Process::class.java).modifiers))
        assertTrue(java.lang.reflect.Modifier.isSynchronized(c.getMethod("get", Int::class.javaPrimitiveType).modifiers))
    }

    /** IDEAS-1d (RV-IDEAS1 MUST-2): stopping a moved command kills its children too, and stop() tells the truth. */
    @Test fun stoppingAMovedCommandKillsItsWholeProcessTree() = runBlocking {
        val pidFile = File(k.tmp, "child.pid")
        val call = k.call(ShellTool.NAME, "command" to "sleep 300 & echo \$! > ${pidFile.absolutePath}; wait", "timeout_ms" to 60000)
        val res = async(Dispatchers.IO) { sh.run(call, k.context) }
        withTimeout(10_000) { while (call.id !in ShellDetach.active.value) delay(20) }
        // RV SHOULD-1: a card that is not this command's never moves it.
        assertFalse(ShellDetach.canDetach("une-autre-carte"))
        assertFalse(ShellDetach.request("une-autre-carte"))
        assertTrue(ShellDetach.request(call.id))
        val out = withTimeout(5_000) { res.await() }
        assertFalse(out.content, out.isError)
        withTimeout(10_000) { while (!pidFile.isFile || pidFile.readText().isBlank()) delay(20) }
        val child = pidFile.readText().trim().toLong()
        assertFalse("the child must be running before the stop", gone(child))
        val e = ledger.list().single()
        assertTrue(ledger.stop(e.id))
        assertFalse(e.alive)
        withTimeout(5_000) { while (!gone(child)) delay(50) }
    }

    private fun gone(pid: Long): Boolean {
        val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return true
        return stat.substringAfterLast(')').trim().startsWith("Z")
    }

    @Test fun noRunningCommandMeansNothingToMove() {
        assertFalse(ShellDetach.request("nope"))
    }
}
