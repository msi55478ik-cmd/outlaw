package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.ApprovalKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Random

/** PB2b: tests of the new API (held out of the prove-fail run: they do not compile on cfb96b4). */
class Pb2bNewApiTest {

    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneId.of("Europe/Paris")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 10, 16, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private class RecordingShell : Tool, CallAccess {
        val commands = mutableListOf<String>()
        override val spec = ToolSpec("shell", "sh", "{}", ToolAccess.EXEC)
        override fun accessFor(call: ToolCall) = ToolAccess.EXEC
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.COMMAND, "sh", "sh")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            commands += Regex("\"command\"\\s*:\\s*\"([^\"]*)\"").find(call.argumentsJson)!!.groupValues[1]
            return ToolOutcome("ran", "ok")
        }
    }

    private fun nodeProject(name: String, bytes: Int = 1_000): File {
        val p = File(tmp.root, name).apply { mkdirs() }
        File(p, "package-lock.json").writeText("""{"name":"$name"}""")
        val big = ByteArray(bytes).also { Random(name.hashCode().toLong()).nextBytes(it) }
        File(p, "node_modules/dep").apply { mkdirs() }.let { File(it, "blob.bin").writeBytes(big) }
        return p
    }

    private fun storesWithSnapshots(root: File) = root.listFiles().orEmpty().filter { d -> d.isDirectory && d.listFiles().orEmpty().any { it.name.endsWith(".tgz") } }

    /** PB2-8: after MAX_FAILURES failed submits in a row the schedule is off (kept, shown); turning it on clears the count. */
    @Test fun failingSchedule_isTurnedOffAfterN_andShown_reEnableClears() = runBlocking {
        assertEquals(listOf(15L, 30L, 60L, 120L, 240L, 240L), (1..6).map { Schedules.retryDelayMs(it) / 60_000 })
        var now = at(6, 0)
        var fail = true
        val file = File(tmp.root, "schedules.json")
        val s = Schedules(ScheduleStore(file), { if (fail) error("host down") }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone })
        val daily = s.add("p", "c", "", "tests", ProjectApprovalMode.DEMANDER, 6, 30, ScheduleRepeat.DAILY)
        now = at(6, 31)
        repeat(Schedules.MAX_FAILURES) { i ->
            assertTrue(s.fireDue().isEmpty())
            val cur = ScheduleStore(file).load().single { it.id == daily.id }
            assertEquals(i + 1, cur.failures)
            if (i + 1 < Schedules.MAX_FAILURES) { assertTrue(cur.enabled); now = cur.nextAt!! }
        }
        val off = ScheduleStore(file).load().single { it.id == daily.id }
        assertFalse(off.enabled); assertNull(off.nextAt); assertEquals(Schedules.MAX_FAILURES, off.failures)
        now += 60 * 60_000L
        assertTrue(s.fireDue().isEmpty())
        val row = com.jarves.mh.ui.OutlawScheduleRow(off.id, off.title, off.repeat, off.nextAt, off.enabled, off.failures)
        assertEquals(Schedules.MAX_FAILURES, row.failures)
        s.setEnabled(daily.id, true)
        assertEquals(0, ScheduleStore(file).load().single { it.id == daily.id }.failures)
        fail = false
        now = ScheduleStore(file).load().single { it.id == daily.id }.nextAt!!
        assertEquals(1, s.fireDue().size)
        assertEquals(0, ScheduleStore(file).load().single { it.id == daily.id }.failures)
    }

    /** PB2-10: every project's snapshots together stay under the global cap; the oldest go first, the new one stays. */
    @Test fun snapshots_stayUnderTheGlobalCap() {
        val root = File(tmp.root, "store")
        val env = EnvSnapshot(root, maxTotalBytes = 150_000)
        val a = nodeProject("a", 64_000); val b = nodeProject("b", 64_000); val c = nodeProject("c", 64_000)
        assertTrue(env.capture(a))
        root.walk().filter { it.name.endsWith(".tgz") }.forEach { it.setLastModified(System.currentTimeMillis() - 100_000) }
        assertTrue(env.capture(b))
        assertTrue(env.capture(c))
        assertFalse(env.hasSnapshot(a)); assertTrue(env.hasSnapshot(b)); assertTrue(env.hasSnapshot(c))
        assertTrue("total ${env.totalBytes()}", env.totalBytes() <= 150_000)
    }

    /** PB2-10: deleting a project removes its snapshots and those of a project folder nested inside it. */
    @Test fun forget_removesTheProjectsSnapshots() {
        val root = File(tmp.root, "store")
        val env = EnvSnapshot(root)
        val ws = File(tmp.root, "ws").apply { mkdirs() }
        val nested = File(ws, "repo").apply { mkdirs() }
        File(nested, "package-lock.json").writeText("{}")
        File(nested, "node_modules/x").apply { mkdirs() }.let { File(it, "i.js").writeText("1") }
        val other = nodeProject("other")
        assertTrue(env.capture(nested)); assertTrue(env.capture(other))
        env.forget(ws)
        assertFalse(env.hasSnapshot(nested)); assertTrue(env.hasSnapshot(other))
    }

    /** PB2-11: what counts as « only an install ». */
    @Test fun splitInstall_shapes() {
        assertEquals(EnvSnapshot.Companion.InstallSplit("npm ci", ""), EnvSnapshot.splitInstall("npm ci"))
        // RV-PB2 SHOULD-1 (PB2c): a cd before the install runs whole (the restore only covers the root's lock files).
        assertNull(EnvSnapshot.splitInstall("cd web && npm ci"))
        assertEquals(EnvSnapshot.Companion.InstallSplit("npm ci", "npm test"), EnvSnapshot.splitInstall("npm ci && npm test"))
        assertEquals(EnvSnapshot.Companion.InstallSplit("pip install -r requirements.txt", "cd app && pytest"), EnvSnapshot.splitInstall("pip install -r requirements.txt && cd app && pytest"))
        assertNull(EnvSnapshot.splitInstall("npm ci; npm test"))
        assertNull(EnvSnapshot.splitInstall("npm ci | tee log"))
        assertNull(EnvSnapshot.splitInstall("npm ci 2>&1"))
        assertNull(EnvSnapshot.splitInstall("npm test"))
    }

    /** PB2-11: a command that is not a plain `&&` chain runs whole on 4G — nothing is silently dropped. */
    @Test fun metered_complexCommand_runsWhole() = runBlocking {
        val p = nodeProject("app2")
        val env = EnvSnapshot(File(tmp.root, "store"))
        val inner = RecordingShell()
        val shell = EnvAwareRegistry(ToolRegistry(listOf(inner)), env) { true }["shell"]!!
        val ctx = ToolContext("r", "p", "app2", p, "/workspace/app2")
        env.capture(p)
        shell.run(ToolCall("1", "shell", """{"command":"npm ci; npm test"}"""), ctx)
        assertEquals(listOf("npm ci; npm test"), inner.commands)
    }

    /** PB2f (RV-PB2 delta-2 MUST-1): an NBSP after `&&` is a word char for sh — on 4G the tool runs the ORIGINAL whole. */
    @Test fun metered_unicodeBlankChain_runsWhole() = runBlocking {
        val p = nodeProject("app3")
        val env = EnvSnapshot(File(tmp.root, "store"))
        val inner = RecordingShell()
        val shell = EnvAwareRegistry(ToolRegistry(listOf(inner)), env) { true }["shell"]!!
        val ctx = ToolContext("r", "p", "app3", p, "/workspace/app3")
        env.capture(p)
        val cmd = "npm ci && \u00A0rm -rf build"
        shell.run(ToolCall("1", "shell", "{\"command\":\"$cmd\"}"), ctx)
        assertEquals(listOf(cmd), inner.commands)
    }
}
