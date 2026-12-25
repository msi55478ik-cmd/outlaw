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

/** PB2b: tests that compile against the base API too (they fail on cfb96b4 — prove-fail run). */
class Pb2bPolishTest {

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

    /** PB2-11 (RV-H6b S6): on 4G `npm ci && npm test` skips only the install — the tests still run, and the model is told. */
    @Test fun metered_installAndTest_skipsOnlyTheInstall() = runBlocking {
        val p = nodeProject("app")
        val env = EnvSnapshot(File(tmp.root, "store"))
        val inner = RecordingShell()
        var metered = false
        val shell = EnvAwareRegistry(ToolRegistry(listOf(inner)), env) { metered }["shell"]!!
        val ctx = ToolContext("r", "p", "app", p, "/workspace/app")
        shell.run(ToolCall("1", "shell", """{"command":"npm ci"}"""), ctx)
        assertTrue(env.hasSnapshot(p))
        File(p, "node_modules").deleteRecursively()
        metered = true
        val out = shell.run(ToolCall("2", "shell", """{"command":"npm ci && npm test"}"""), ctx)
        assertEquals(listOf("npm ci", "npm test"), inner.commands)
        assertTrue(out.content, out.content.contains("NOT run") && out.content.contains("npm test"))
        assertTrue(File(p, "node_modules/dep/blob.bin").isFile)
        // A bare install on 4G is still skipped.
        shell.run(ToolCall("3", "shell", """{"command":"npm ci"}"""), ctx)
        assertEquals(2, inner.commands.size)
    }

    /** PB2-10 (RV-H6b S5): the snapshots of a project that no longer exists are removed at the next capture. */
    @Test fun deletedProject_itsSnapshotsGo() {
        val root = File(tmp.root, "store")
        val env = EnvSnapshot(root)
        val a = nodeProject("gone")
        assertTrue(env.capture(a))
        a.deleteRecursively()
        assertTrue(env.capture(nodeProject("kept")))
        assertEquals(1, storesWithSnapshots(root).size)
    }

    /** PB2-8 (RV-H6b2 S4): a schedule whose submit keeps failing waits longer each time instead of every 15 min forever. */
    @Test fun failingSchedule_backsOff() = runBlocking {
        var now = at(6, 0)
        val file = File(tmp.root, "schedules.json")
        val s = Schedules(ScheduleStore(file), { error("host down") }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone })
        val once = s.add("p", "c", "", "deploy", ProjectApprovalMode.DEMANDER, 6, 30, ScheduleRepeat.ONCE)
        now = at(6, 31)
        assertTrue(s.fireDue().isEmpty())
        val first = ScheduleStore(file).load().single { it.id == once.id }.nextAt!!
        assertEquals(now + Schedules.RETRY_AFTER_MS, first)
        now = first
        assertTrue(s.fireDue().isEmpty())
        val second = ScheduleStore(file).load().single { it.id == once.id }
        assertTrue(second.enabled)
        assertTrue("second wait ${second.nextAt!! - now}", second.nextAt - now > Schedules.RETRY_AFTER_MS)
    }
}
