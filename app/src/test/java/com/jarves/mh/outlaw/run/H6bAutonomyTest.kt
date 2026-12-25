package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.tools.ApprovalKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

/** H6b (R2) units: TaskQueue, PowerGovernor, NetworkWeather, ResumePolicy, OfflineQueue, EnvSnapshot, Schedules. */
class H6bAutonomyTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun status(id: String, state: RunState = RunState.QUEUED, conds: Set<RunCondition> = setOf(RunCondition.NETWORK), end: RunEnd? = null, project: String = "p") =
        RunStatus(RunSpec(id, EngineId.OUTLAW, project, "c-$id", "do $id", ProjectApprovalMode.DEMANDER, conds), state, end = end)

    // ---------------------------------------------------------------- TaskQueue + PowerGovernor

    @Test fun queue_unmeteredWaitsOnMobileData_andStartsOnWifi() {
        var c = DeviceConditions(unmetered = false)
        val q = TaskQueue({ c })
        val s = status("a", conds = setOf(RunCondition.NETWORK, RunCondition.UNMETERED))
        assertEquals(Admission.Wait(setOf(QueueBlocker.UNMETERED)), q.admit(s, listOf(s)))
        c = DeviceConditions(unmetered = true)
        assertEquals(Admission.Start, q.admit(s, listOf(s)))
        c = DeviceConditions(online = false, unmetered = false)
        assertEquals(Admission.Wait(setOf(QueueBlocker.NETWORK)), q.admit(s, listOf(s)))
    }

    @Test fun afterPrevious_waitsForThePreviousTaskOfTheSameProject_andPassedCancelsOnFailure() {
        val q = TaskQueue({ DeviceConditions() })
        val prevRunning = status("a", state = RunState.RUNNING)
        val other = status("x", state = RunState.RUNNING, project = "other")
        val next = status("b", conds = setOf(RunCondition.AFTER_PREVIOUS_PASSED))
        assertEquals(Admission.Wait(setOf(QueueBlocker.PREVIOUS)), q.admit(next, listOf(prevRunning, other, next)))
        assertEquals(Admission.Start, q.admit(next, listOf(prevRunning.copy(state = RunState.DONE, end = RunEnd.VERIFIED), other, next)))
        assertEquals(Admission.PreviousFailed, q.admit(next, listOf(prevRunning.copy(state = RunState.FAILED, end = RunEnd.FAILED), next)))
        assertEquals(Admission.PreviousFailed, q.admit(next, listOf(prevRunning.copy(state = RunState.DONE, end = RunEnd.UNVERIFIED), next)))
        val plain = status("b", conds = setOf(RunCondition.AFTER_PREVIOUS))
        assertEquals(Admission.Start, q.admit(plain, listOf(prevRunning.copy(state = RunState.FAILED), plain)))
        assertEquals(Admission.Start, q.admit(next, listOf(next)))
    }

    @Test fun governor_lowBatteryOrHotPhone_noNewRun_earlierCompaction_noBestOfTwo() {
        val g = PowerGovernor()
        val ok = g.verdict(DeviceConditions(batteryPercent = 80))
        assertTrue(ok.allowNewRuns); assertEquals(1.0, ok.compactionFactor, 0.0)
        val low = g.verdict(DeviceConditions(batteryPercent = 19))
        assertFalse(low.allowNewRuns); assertEquals(QueueBlocker.BATTERY_LOW, low.blocker); assertTrue(low.compactionFactor < 1.0)
        assertTrue(g.verdict(DeviceConditions(batteryPercent = 19, charging = true)).allowNewRuns)
        val hot = g.verdict(DeviceConditions(thermalHeadroom = 1.0f))
        assertFalse(hot.allowNewRuns); assertEquals(QueueBlocker.THERMAL, hot.blocker)
        val saver = g.verdict(DeviceConditions(powerSave = true))
        assertTrue(saver.allowNewRuns); assertTrue(saver.compactionFactor < 1.0)
        val q = TaskQueue({ DeviceConditions(batteryPercent = 10) }, g)
        val s = status("a")
        assertEquals(Admission.Wait(setOf(QueueBlocker.BATTERY_LOW)), q.admit(s, listOf(s)))
    }

    // ---------------------------------------------------------------- NetworkWeather + ResumePolicy

    private val cfg = ProviderConfig(ProviderId.entries.first(), "m", "k")

    @Test fun weather_badLink_shrinksTokens_dropsImages_goodLinkKeepsTheRequest() {
        val w = NetworkWeather()
        val req = ModelRequest("m", "sys", listOf(ModelMessage.User("look", listOf("/a.png")), ModelMessage.ToolReply("1", "shot", "ok", false, listOf("/b.png"))), emptyList(), 8_192)
        assertEquals(NetQuality.GOOD, w.quality())
        assertSame(req, w.adapt(req))
        w.onNetwork(online = true, unmetered = false, downKbps = 300)
        assertEquals(NetQuality.POOR, w.quality())
        val bad = w.adapt(req)
        assertEquals(NetworkWeather.POOR_MAX_TOKENS, bad.maxOutputTokens)
        val u = bad.messages[0] as ModelMessage.User
        assertTrue(u.imagePaths.isEmpty()); assertTrue(u.text.contains("not sent"))
        assertTrue((bad.messages[1] as ModelMessage.ToolReply).imagePaths.isEmpty())
        w.onNetwork(online = true, unmetered = false, downKbps = 1_500)
        assertEquals(NetQuality.FAIR, w.quality())
        assertEquals(NetworkWeather.FAIR_MAX_TOKENS, w.adapt(req).maxOutputTokens)
        assertTrue("a fair metered link still sends images (no « Mode Sobre »)", w.allowImages())
    }

    @Test fun weather_rttAndFailures_makeTheLinkPoor() {
        var now = 0L
        val w = NetworkWeather { now }
        w.recordRtt(3_000)
        assertEquals(NetQuality.POOR, w.quality())
        val w2 = NetworkWeather { now }
        w2.recordFailure(); w2.recordFailure()
        assertEquals(NetQuality.POOR, w2.quality())
        now += NetworkWeather.FAILURE_WINDOW_MS + 1
        assertEquals(NetQuality.GOOD, w2.quality())
    }

    @Test fun weatherAwareProvider_sendsTheAdaptedRequest_andMeasuresTheRoundTrip() = runBlocking {
        var now = 0L
        val w = NetworkWeather { now }
        w.onNetwork(true, false, 200)
        var seen: ModelRequest? = null
        val inner = object : ModelProvider {
            override val config = cfg
            override fun stream(request: ModelRequest): Flow<ModelEvent> { seen = request; now += 1_200; return flowOf(ModelEvent.Finished(FinishReason.entries.first())) }
        }
        WeatherAwareProvider(inner, w) { now }.stream(ModelRequest("m", "s", emptyList(), emptyList(), 8_192)).toList()
        assertEquals(NetworkWeather.POOR_MAX_TOKENS, seen!!.maxOutputTokens)
        assertEquals(1_200L, w.rtt())
    }

    @Test fun resumePolicy_backoff5sTo2min_tenTries_spreadOnBad4G() {
        val p = ResumePolicy()
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 80_000L, 120_000L, 120_000L), (0..6).map(p::delayMs))
        assertFalse(p.exhausted(9)); assertTrue(p.exhausted(10))
        val good = NetworkWeather()
        val pg = ResumePolicy(weather = good, random = Random(1))
        repeat(20) { assertTrue(pg.delayMs(0) in 4_500L..5_000L) }
        val bad = NetworkWeather().apply { onNetwork(true, false, 100) }
        val pb = ResumePolicy(weather = bad, random = Random(2))
        val spread = (0 until 50).map { pb.delayMs(1) }
        assertTrue(spread.all { it in 5_000L..15_000L })
        assertTrue(spread.toSet().size > 10)
        assertTrue((0 until 50).all { pb.delayMs(9) <= 120_000L })
    }

    // ---------------------------------------------------------------- OfflineQueue

    @Test fun offlineQueue_schema1_survivesARestart_flushesInOrder_keepsWhatCannotGo() = runBlocking {
        val f = File(tmp.root, "q/offline_queue.json")
        val q = OfflineQueue(f)
        q.enqueue("r1", "c", "one"); q.enqueue("r1", "c", "two"); q.enqueue("r2", "c", "three")
        val again = OfflineQueue(f)
        assertEquals(listOf("one", "two", "three"), again.items.value.map { it.text })
        assertTrue(f.readText().contains("\"schema\":1"))
        val sent = mutableListOf<String>()
        val n = again.flush { m -> if (m.runId == "r2") false else { sent += m.text; true } }
        assertEquals(2, n); assertEquals(listOf("one", "two"), sent)
        assertEquals(listOf("three"), OfflineQueue(f).items.value.map { it.text })
        f.writeText("""{"schema":0,"queuedSends":[{"text":"old"}]}""")
        assertTrue(OfflineQueue(f).items.value.isEmpty())
    }

    // ---------------------------------------------------------------- EnvSnapshot

    private fun nodeProject(): File {
        val p = File(tmp.root, "proj").apply { mkdirs() }
        File(p, "package-lock.json").writeText("""{"v":1}""")
        val nm = File(p, "node_modules/left-pad").apply { mkdirs() }
        File(nm, "index.js").writeText("module.exports = 1")
        val bin = File(p, "node_modules/.bin").apply { mkdirs() }
        File(nm, "cli.sh").apply { writeText("#!/bin/sh\necho hi"); setExecutable(true) }
        Files.createSymbolicLink(File(bin, "left-pad").toPath(), File("../left-pad/cli.sh").toPath())
        return p
    }

    @Test fun envSnapshot_capturedOnce_restoredWithLinksAndExecBits_neverOutsideTheProject() {
        val p = nodeProject()
        val env = EnvSnapshot(File(tmp.root, "store"))
        assertFalse(env.hasSnapshot(p))
        assertTrue(env.capture(p))
        assertTrue(env.hasSnapshot(p))
        File(p, "node_modules").deleteRecursively()
        assertEquals(EnvRestore.RESTORED, env.restore(p))
        assertEquals("module.exports = 1", File(p, "node_modules/left-pad/index.js").readText())
        assertTrue(File(p, "node_modules/left-pad/cli.sh").canExecute())
        val link = File(p, "node_modules/.bin/left-pad").toPath()
        assertTrue(Files.isSymbolicLink(link)); assertEquals("../left-pad/cli.sh", Files.readSymbolicLink(link).toString())
        assertEquals(EnvRestore.UP_TO_DATE, env.restore(p))
        assertFalse(File(p, "store").exists())
    }

    @Test fun envSnapshot_shellRewind_followsTheRestoredLockFile() {
        val p = nodeProject()
        val env = EnvSnapshot(File(tmp.root, "store"))
        env.capture(p)
        // The agent upgrades the dependency: new lock file, new folder content, captured too.
        File(p, "package-lock.json").writeText("""{"v":2}""")
        File(p, "node_modules/left-pad/index.js").writeText("module.exports = 2")
        assertFalse(env.upToDate(p))
        env.capture(p)
        // A checkpoint restore puts the old lock file back (the checkpoints ignore node_modules): rewind follows it.
        File(p, "package-lock.json").writeText("""{"v":1}""")
        assertEquals(EnvRestore.RESTORED, env.rewind(p))
        assertEquals("module.exports = 1", File(p, "node_modules/left-pad/index.js").readText())
        File(p, "package-lock.json").writeText("""{"v":3}""")
        assertEquals(EnvRestore.NO_SNAPSHOT, env.restore(p))
    }

    @Test fun installCommands_areRecognised_butNotAddingAPackage() {
        listOf("npm ci", "npm install", "cd app && npm i", "yarn", "pnpm install", "pip install -r requirements.txt", "poetry install", "flutter pub get")
            .forEach { assertTrue(it, EnvSnapshot.isInstall(it)) }
        listOf("npm install left-pad", "npm run build", "pip install requests", "yarn add x", "ls").forEach { assertFalse(it, EnvSnapshot.isInstall(it)) }
    }

    private class FakeShell : Tool, CallAccess {
        var runs = 0
        override val spec = ToolSpec("shell", "sh", "{}", ToolAccess.EXEC)
        override fun accessFor(call: ToolCall) = if (call.argumentsJson.contains("curl")) ToolAccess.NETWORK else ToolAccess.EXEC
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.COMMAND, "sh", "sh")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome { runs++; return ToolOutcome("installed", "ok") }
    }

    @Test fun envAwareShell_on4G_restoresInsteadOfDownloading_onWifiRunsAndCaptures_accessUnchanged() = runBlocking {
        val p = nodeProject()
        val env = EnvSnapshot(File(tmp.root, "store"))
        val inner = FakeShell()
        var metered = false
        val reg = EnvAwareRegistry(ToolRegistry(listOf(inner)), env) { metered }
        val shell = reg["shell"]!!
        val ctx = ToolContext("r", "p", "proj", p, "/workspace/proj")
        assertEquals(ToolAccess.NETWORK, shell.accessFor(ToolCall("1", "shell", """{"command":"curl x"}""")))
        val install = ToolCall("2", "shell", """{"command":"npm ci"}""")
        shell.run(install, ctx)
        assertEquals(1, inner.runs); assertTrue(env.hasSnapshot(p))
        File(p, "node_modules").deleteRecursively()
        metered = true
        val out = shell.run(install, ctx)
        assertEquals(1, inner.runs)
        assertTrue(out.content.contains("restored"))
        assertTrue(File(p, "node_modules/left-pad/index.js").isFile)
        shell.run(ToolCall("3", "shell", """{"command":"ls"}"""), ctx)
        assertEquals(2, inner.runs)
    }

    // ---------------------------------------------------------------- Schedules

    private val zone = ZoneId.of("Europe/Paris")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private fun sched(repeat: ScheduleRepeat, h: Int = 7, m: Int = 0, last: Long? = null) =
        TaskSchedule("s", "p", "c", "t", "run tests", ProjectApprovalMode.DEMANDER, h, m, repeat, lastFiredAt = last)

    @Test fun scheduleMath_daily_weekdays_hourly_once() {
        val fri = at(2026, 10, 16, 8, 0)
        assertEquals(at(2026, 10, 17, 7, 0), ScheduleMath.nextAt(sched(ScheduleRepeat.DAILY), fri, zone))
        assertEquals(at(2026, 10, 19, 7, 0), ScheduleMath.nextAt(sched(ScheduleRepeat.WEEKDAYS), fri, zone))
        assertEquals(at(2026, 10, 16, 8, 30), ScheduleMath.nextAt(sched(ScheduleRepeat.HOURLY, m = 30), fri, zone))
        assertEquals(at(2026, 10, 16, 9, 0), ScheduleMath.nextAt(sched(ScheduleRepeat.HOURLY, m = 0), fri, zone))
        assertEquals(at(2026, 10, 16, 9, 0), ScheduleMath.nextAt(sched(ScheduleRepeat.ONCE, h = 9), fri, zone))
        assertNull(ScheduleMath.nextAt(sched(ScheduleRepeat.ONCE, h = 9, last = fri), fri, zone))
        assertEquals(at(2026, 10, 21, 7, 0), ScheduleMath.nextAt(sched(ScheduleRepeat.WEEKLY).copy(dayOfWeek = 3), fri, zone))
    }

    @Test fun schedules_stricterOfModes_neverUpgradeToAuto_fireOnce_persist_arm() = runBlocking {
        var now = at(2026, 10, 16, 6, 0)
        var projectMode = ProjectApprovalMode.DEMANDER
        val submitted = mutableListOf<RunSpec>()
        val armed = mutableListOf<Long?>()
        val file = File(tmp.root, "schedules.json")
        val s = Schedules(ScheduleStore(file), { submitted += it }, { projectMode }, { armed += it }, { now }, { zone })
        val daily = s.add("p", "c", "tests", "run the tests", ProjectApprovalMode.AUTO, 7, 0, ScheduleRepeat.DAILY)
        assertEquals(ProjectApprovalMode.DEMANDER, daily.mode)
        val once = s.add("p", "c", "", "deploy", ProjectApprovalMode.DEMANDER, 6, 30, ScheduleRepeat.ONCE)
        assertEquals(at(2026, 10, 16, 6, 30), armed.last())
        // The project switches to Auto later: the scheduled run still starts in « Demander ».
        projectMode = ProjectApprovalMode.AUTO
        now = at(2026, 10, 16, 7, 1)
        val fired = s.fireDue()
        assertEquals(2, fired.size)
        assertTrue(submitted.all { it.startMode == ProjectApprovalMode.DEMANDER && it.engine == EngineId.OUTLAW && RunCondition.NETWORK in it.conditions })
        val reloaded = ScheduleStore(file).load()
        assertFalse(reloaded.first { it.id == once.id }.enabled)
        assertEquals(at(2026, 10, 17, 7, 0), reloaded.first { it.id == daily.id }.nextAt)
        assertEquals(at(2026, 10, 17, 7, 0), armed.last())
        assertTrue(s.fireDue().isEmpty())
        assertTrue(file.readText().contains("\"schema\":1"))
        s.remove(daily.id)
        assertNull(armed.last())
    }

    @Test fun scheduleTaskTool_isExec_createsAStricterSchedule_rejectsBadTime() = runBlocking {
        val s = Schedules(ScheduleStore(File(tmp.root, "s.json")), {}, { ProjectApprovalMode.PLAN })
        val tool = ScheduleTaskTool({ s }, { ProjectApprovalMode.DEMANDER })
        assertEquals(ToolAccess.EXEC, tool.spec.access)
        val ctx = ToolContext("r", "p", "proj", tmp.root, "/workspace/proj")
        val ok = tool.run(ToolCall("1", "schedule_task", """{"prompt":"run tests","time":"07:30","repeat":"weekdays","wifi_only":true}"""), ctx)
        assertFalse(ok.content, ok.isError)
        val created = s.list.value.single()
        assertEquals(ProjectApprovalMode.PLAN, created.mode)
        assertEquals(ScheduleRepeat.WEEKDAYS, created.repeat)
        assertTrue(RunCondition.UNMETERED in created.conditions)
        assertTrue(tool.run(ToolCall("2", "schedule_task", """{"prompt":"x","time":"25:00","repeat":"daily"}"""), ctx).isError)
    }
}
