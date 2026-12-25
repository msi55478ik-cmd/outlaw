package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.run.adapters.CliEngineAdapter
import com.jarves.mh.outlaw.run.adapters.CliLauncher
import com.jarves.mh.runtime.RuntimeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList

/**
 * F5 S7 (root decision 2026-10-27): a routine's real run — and its « Tester » — uses its agent's own engine and model,
 * reaches that engine's adapter, and waits « En file · moteur occupé » while that engine runs a chat. Never Outlaw instead.
 * Red on b61f3be5: there RunSpec had no model, Schedules hard-coded EngineId.OUTLAW and no CLI adapter was registered.
 */
class F5S7RoutineEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scopes = CopyOnWriteArrayList<CoroutineScope>()
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private val zone = ZoneId.of("Europe/Paris")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 10, 27, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private class Bridge : RuntimeBridge {
        val flow = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
        override val events = flow
        val prompts = CopyOnWriteArrayList<String>()
        override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String {
            prompts += prompt; return "cli-" + prompts.size
        }
        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
        override suspend fun stopSession(sessionId: String) {}
        override suspend fun stopActiveSession() {}
    }

    /** A CLI adapter whose launcher records each run it started (engine, model, prompt). */
    private class Recorded(val engine: EngineId, scope: CoroutineScope) {
        val bridge = Bridge()
        val started = CopyOnWriteArrayList<RunSpec>()
        val adapter = CliEngineAdapter(engine, bridge, scope, CliLauncher { b, s, prompt, _, _ ->
            started += s
            b.startSession(s.projectId, "p", ProjectKind.PROJECT, prompt, emptyList(), ProviderProfile(com.jarves.mh.model.ProviderKind.entries.first()))
        })
    }

    private fun waitUntil(ms: Long = 5_000, what: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!what()) { check(System.currentTimeMillis() < end) { "timed out" }; Thread.sleep(10) }
    }

    private fun schedules(now: () -> Long, submit: suspend (RunSpec) -> Unit, engineOf: (String) -> RoutineEngine?, default: EngineId = EngineId.OUTLAW) =
        Schedules(
            ScheduleStore(File(tmp.root, "schedules.json")), submit, { ProjectApprovalMode.DEMANDER }, {}, now, { zone },
            agentEngine = engineOf, defaultEngine = { default },
        )

    @Test fun theFiredSpecCarriesTheAgentsEngineAndModel_andTesterTakesTheSamePath() = runBlocking {
        var now = at(6, 0)
        val submitted = CopyOnWriteArrayList<RunSpec>()
        val s = schedules({ now }, { submitted += it }, { id -> if (id == "agy-agent") RoutineEngine(EngineId.ANTIGRAVITY, "gemini-3-pro") else null }, EngineId.CLAUDE_CODE)
        val agy = s.add("p", "c", "Nuit", "relis le README", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY, agentId = "agy-agent")
        val plain = s.add("p", "c", "Plain", "lance les tests", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY)

        now = at(7, 1)
        s.fireDue()
        val fired = submitted.single { it.prompt == "relis le README" }
        assertEquals("the agent's own engine, never a hard-coded Outlaw", EngineId.ANTIGRAVITY, fired.engine)
        assertEquals("the agent's own model", "gemini-3-pro", fired.model)
        val other = submitted.single { it.prompt == "lance les tests" }
        assertEquals("no agent choice: the engine chosen now", EngineId.CLAUDE_CODE, other.engine)
        assertNull(other.model)

        val nextBefore = ScheduleStore(File(tmp.root, "schedules.json")).load().single { it.id == agy.id }.nextAt
        val testId = s.runNow(agy.id)
        assertNotNull("« Tester » runs", testId)
        val tested = submitted.single { it.runId == testId }
        assertEquals("« Tester » = the same engine as the real run", fired.engine, tested.engine)
        assertEquals("« Tester » = the same model as the real run", fired.model, tested.model)
        assertEquals("« Tester » = the same masked brief and mode", fired.copy(runId = tested.runId), tested)
        assertEquals("« Tester » leaves the slot alone", nextBefore, ScheduleStore(File(tmp.root, "schedules.json")).load().single { it.id == agy.id }.nextAt)
        assertNotNull(plain)
    }

    @Test fun aCliEngineRoutineReachesThatEnginesAdapter_notOutlaw() = runBlocking {
        val host = RunHostImpl(FileRunJournal(File(tmp.root, "runs")), scope())
        val claude = Recorded(EngineId.CLAUDE_CODE, scope())
        val outlaw = Recorded(EngineId.OUTLAW, scope())
        host.register(claude.adapter); host.register(outlaw.adapter)
        var now = at(6, 0)
        val s = schedules({ now }, { host.submit(it) }, { RoutineEngine(EngineId.CLAUDE_CODE, null) })
        s.add("p", "c", "Nuit", "corrige le build", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY, agentId = "claude-agent")
        now = at(7, 1)
        s.fireDue()
        // v23-int: the launcher records the spec before it calls the bridge; wait for both (v1 saw started set, prompts empty).
        waitUntil { claude.started.isNotEmpty() && claude.bridge.prompts.isNotEmpty() }
        assertEquals("the routine's prompt reached the Claude Code bridge", listOf("corrige le build"), claude.bridge.prompts.toList())
        assertEquals(EngineId.CLAUDE_CODE, claude.started.single().engine)
        assertTrue("never Outlaw instead", outlaw.started.isEmpty())
    }

    @Test fun aBusyEngineKeepsTheRoutineQueued_withNoFallback_thenRunsItWhenFree() = runBlocking {
        val host = RunHostImpl(FileRunJournal(File(tmp.root, "runs")), scope())
        val claude = Recorded(EngineId.CLAUDE_CODE, scope())
        val outlaw = Recorded(EngineId.OUTLAW, scope())
        host.register(claude.adapter); host.register(outlaw.adapter)
        // A chat turn holds the Claude Code bridge (one session per bridge).
        val chat = host.track(RunSpec("", EngineId.CLAUDE_CODE, "p", "chat-1", "salut", ProjectApprovalMode.DEMANDER))

        val routine = RunSpec("sched-1", EngineId.CLAUDE_CODE, "p", "c", "corrige le build", ProjectApprovalMode.DEMANDER)
        host.submit(routine)
        host.pump()
        Thread.sleep(200)
        val st = host.status("sched-1")
        assertEquals("waits in the queue", RunState.QUEUED, st?.state)
        assertTrue("says why: « moteur occupé »", st?.detail.orEmpty().contains(host.texts.engineBusy))
        assertTrue("the busy bridge got no second session", claude.started.isEmpty())
        assertTrue("never Outlaw instead", outlaw.started.isEmpty())

        host.finishTracked(chat, completed = true)
        host.pump()
        waitUntil { claude.started.isNotEmpty() }
        assertEquals("sched-1", claude.started.single().runId)
        assertTrue(outlaw.started.isEmpty())
    }
}
