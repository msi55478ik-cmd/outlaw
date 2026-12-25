package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList

/** H6d: what a run's words become when it ends first (M2), and the cheap SHOULDs of RV-H6b (1, 3, 7). */
class H6dFixesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }

    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private class FakeAdapter : EngineAdapter, SteerableEngine {
        override val id = EngineId.OUTLAW
        val starts = CopyOnWriteArrayList<String>()
        val steers = CopyOnWriteArrayList<String>()
        @Volatile var take = true
        @Volatile var onStart: suspend (RunSpec, suspend (RuntimeEvent) -> Unit) -> Unit = { s, emit -> emit(RuntimeEvent.SessionStarted(s.runId)) }
        override suspend fun start(spec: RunSpec, emit: suspend (RuntimeEvent) -> Unit): String { starts += spec.runId; onStart(spec, emit); return "sess-" + spec.runId }
        override suspend fun resume(runId: String, engineSessionId: String, emit: suspend (RuntimeEvent) -> Unit): Boolean = true
        override suspend fun stop(runId: String) {}
        override suspend fun steer(runId: String, text: String): Boolean { if (!take) return false; steers += text; return true }
    }

    private fun spec(id: String, conds: Set<RunCondition> = setOf(RunCondition.NETWORK)) =
        RunSpec(id, EngineId.OUTLAW, "p", "c-$id", "prompt $id", ProjectApprovalMode.DEMANDER, conds)

    private suspend fun waitUntil(what: String = "", f: () -> Boolean) {
        withTimeout(5_000) { while (!f()) delay(10) }
        assertTrue(what, f())
    }

    private val zone = ZoneId.of("Europe/Paris")
    private fun at(h: Int, mi: Int) = ZonedDateTime.of(2026, 10, 16, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun m2_wordsStillWaitingWhenTheRunIsCancelled_areKept_shownOnItsEndCard_neverSent() = runBlocking {
        val a = FakeAdapter()
        val h = RunHostImpl(FileRunJournal(tmp.newFolder()), scope()).also { it.register(a) }
        val file = File(tmp.root, "offline.json")
        val q = OfflineQueue(file)
        h.offlineQueue = q
        h.admission = TaskQueue({ DeviceConditions(unmetered = false) })::admit
        h.submit(spec("r", setOf(RunCondition.NETWORK, RunCondition.UNMETERED)))
        h.steer("r", "z")
        h.cancel("r")
        assertEquals(RunState.CANCELLED, h.status("r")!!.state)
        assertTrue(q.items.value.isEmpty())
        assertEquals(listOf("z"), q.undelivered.value.map { it.message.text })
        assertTrue(q.undelivered.value.single().cancelled)
        assertTrue(h.status("r")!!.detail, h.status("r")!!.detail.contains("1 message(s) non remis"))
        // Kept across a restart (same file, schema 1), until the chat takes them or the person dismisses them.
        val reloaded = OfflineQueue(file)
        assertEquals(listOf("z"), reloaded.undelivered.value.map { it.message.text })
        reloaded.forgetUndelivered(reloaded.undelivered.value.map { it.message.id })
        assertTrue(OfflineQueue(file).undelivered.value.isEmpty())
        assertTrue(a.steers.isEmpty())
    }

    @Test fun m2_wordsStillWaitingWhenTheRunEndsDone_areKeptForTheChat_notCancelled() = runBlocking {
        val a = FakeAdapter()
        val h = RunHostImpl(FileRunJournal(tmp.newFolder()), scope()).also { it.register(a) }
        val q = OfflineQueue(File(tmp.root, "offline.json"))
        h.offlineQueue = q
        h.submit(spec("r"))
        waitUntil("running") { h.status("r")?.state == RunState.RUNNING }
        a.take = false
        h.steer("r", "w")
        h.record("r", RuntimeEvent.SessionCompleted("r"))
        assertEquals(RunState.DONE, h.status("r")!!.state)
        assertEquals(listOf("w"), q.undelivered.value.map { it.message.text })
        assertFalse(q.undelivered.value.single().cancelled)
    }

    /** SHOULD 3: a ONCE schedule whose submit failed is not consumed: it comes due again RETRY_AFTER_MS later. */
    @Test fun s3_aOnceScheduleWhoseSubmitFails_isKept_andRetried() = runBlocking {
        var now = at(6, 0)
        var fail = true
        val submitted = mutableListOf<RunSpec>()
        val file = File(tmp.root, "schedules.json")
        val s = Schedules(ScheduleStore(file), { spec -> if (fail) error("host down"); submitted += spec }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone })
        val once = s.add("p", "c", "", "deploy", ProjectApprovalMode.DEMANDER, 6, 30, ScheduleRepeat.ONCE)
        now = at(6, 31)
        assertTrue(s.fireDue().isEmpty())
        val kept = ScheduleStore(file).load().single { it.id == once.id }
        assertTrue(kept.enabled)
        assertNull(kept.lastFiredAt)
        assertEquals(now + Schedules.RETRY_AFTER_MS, kept.nextAt)
        fail = false
        now += Schedules.RETRY_AFTER_MS
        assertEquals(1, s.fireDue().size)
        assertEquals(1, submitted.size)
        assertFalse(ScheduleStore(file).load().single { it.id == once.id }.enabled)
    }

    private fun nodeProject(): File {
        val p = File(tmp.root, "proj").apply { mkdirs() }
        File(p, "package-lock.json").writeText("""{"v":1}""")
        File(p, "node_modules/left-pad").apply { mkdirs() }.let { File(it, "index.js").writeText("module.exports = 1") }
        return p
    }

    /** SHOULD 1: an archive entry written THROUGH a symlink restored earlier in the same archive never lands outside. */
    @Test fun s1_restore_neverWritesThroughASymlink_outsideTheProject() {
        val p = nodeProject()
        val outside = File(tmp.root, "outside").apply { mkdirs() }
        val store = File(tmp.root, "store")
        val env = EnvSnapshot(store)
        assertTrue(env.capture(p))
        val archive = store.walkTopDown().single { it.name.endsWith(".tgz") }
        TarArchiveOutputStream(GZIPOutputStream(archive.outputStream())).use { tar ->
            fun link(name: String, target: String) = tar.putArchiveEntry(TarArchiveEntry(name, TarConstants.LF_SYMLINK).apply { linkName = target }).also { tar.closeArchiveEntry() }
            fun file(name: String, text: String) {
                val b = text.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = b.size.toLong() }); tar.write(b); tar.closeArchiveEntry()
            }
            file("node_modules/left-pad/index.js", "module.exports = 1")
            link("node_modules/abs", outside.absolutePath)
            file("node_modules/abs/pwn.txt", "pwned")
            link("node_modules/rel", "../../outside")
            file("node_modules/rel/pwn2.txt", "pwned")
        }
        File(p, "node_modules").deleteRecursively()
        // A link in the project that already points outside (made by anything in the Linux env) is not written through either.
        Files.createDirectories(File(p, "node_modules").toPath())
        Files.createSymbolicLink(File(p, "node_modules/pre").toPath(), outside.toPath())
        env.restore(p)
        assertFalse(File(outside, "pwn.txt").exists())
        assertFalse(File(outside, "pwn2.txt").exists())
        assertTrue(outside.list()!!.isEmpty())
        assertEquals("module.exports = 1", File(p, "node_modules/left-pad/index.js").readText())
    }

    /** SHOULD 7: a run paused « En pause · réseau » does not hold the only slot: the next queued run starts. */
    @Test fun s7_aRunPausedOnTheNetwork_givesItsSlotToTheNextRun() = runBlocking {
        val a = FakeAdapter()
        val h = RunHostImpl(FileRunJournal(tmp.newFolder()), scope(), maxLive = 1).also { it.register(a) }
        h.online = { false }
        h.resumePolicy = ResumePolicy(maxTries = 1, baseMs = 1, maxMs = 2)
        a.onStart = { s, emit ->
            emit(RuntimeEvent.SessionStarted(s.runId))
            if (s.runId == "r1") emit(RuntimeEvent.SessionFailed(s.runId, "x", StopReason.UNREACHABLE))
        }
        h.submit(spec("r1"))
        waitUntil("paused") { h.status("r1")!!.detail == "En pause · réseau" }
        h.submit(spec("r2"))
        waitUntil("r2 started") { "r2" in a.starts }
        assertEquals(RunState.WAITING_NETWORK, h.status("r1")!!.state)
    }
}
