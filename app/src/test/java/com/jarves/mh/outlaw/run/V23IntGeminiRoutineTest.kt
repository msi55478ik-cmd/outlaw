package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.agents.AgentEngineChoice
import com.jarves.mh.outlaw.run.adapters.CliEngineAdapter
import com.jarves.mh.outlaw.run.adapters.CliLauncher
import com.jarves.mh.runtime.RuntimeBridge
import com.jarves.mh.ui.VmRunHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList

/**
 * v23-int (F3 × F5): F3 added Gemini CLI as an engine; F5 runs an agent's routine on that agent's own engine and fails
 * « Moteur indisponible » when the run host has no adapter for it. A routine on a Gemini agent must run on Gemini CLI —
 * the run host registers an adapter for every engine in [VmRunHost.ROUTINE_CLI_KINDS], as for the other ACP engines.
 * Red before Gemini joined that list: the run failed « Moteur indisponible ».
 */
class V23IntGeminiRoutineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scopes = CopyOnWriteArrayList<CoroutineScope>()
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private val zone = ZoneId.of("Europe/Paris")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 10, 27, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private class Bridge : RuntimeBridge {
        override val events = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
        val prompts = CopyOnWriteArrayList<String>()
        override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String {
            prompts += prompt; return "cli-" + prompts.size
        }
        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
        override suspend fun stopSession(sessionId: String) {}
        override suspend fun stopActiveSession() {}
    }

    private class Recorded(engine: EngineId, scope: CoroutineScope) {
        val bridge = Bridge()
        val started = CopyOnWriteArrayList<RunSpec>()
        val adapter = CliEngineAdapter(engine, bridge, scope, CliLauncher { b, s, prompt, _, _ ->
            started += s
            b.startSession(s.projectId, "p", ProjectKind.PROJECT, prompt, emptyList(), ProviderProfile(com.jarves.mh.model.ProviderKind.entries.first()))
        })
    }

    private fun waitUntil(ms: Long = 5_000, what: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (!what()) { if (System.currentTimeMillis() > end) return false; Thread.sleep(10) }
        return true
    }

    @Test fun aGeminiAgentsRoutineRunsOnGeminiCli() = runBlocking {
        val choice = AgentEngineChoice(engine = "gemini-cli", model = "gemini-2.5-pro")
        assertEquals(RoutineEngine(EngineId.GEMINI_CLI, "gemini-2.5-pro"), ScheduleWiring.engineOfChoice(choice))

        // The run host as the app builds it: one CLI adapter per routine engine (plus the native Outlaw one).
        val host = RunHostImpl(FileRunJournal(File(tmp.root, "runs")), scope())
        val adapters = (VmRunHost.ROUTINE_CLI_KINDS.map { VmRunHost.engineOf(it) } + EngineId.OUTLAW).distinct()
            .associateWith { Recorded(it, scope()) }
        adapters.values.forEach { host.register(it.adapter) }

        var now = at(6, 0)
        val s = Schedules(
            ScheduleStore(File(tmp.root, "schedules.json")), { host.submit(it) }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone },
            agentEngine = { ScheduleWiring.engineOfChoice(choice) }, defaultEngine = { EngineId.CLAUDE_CODE },
        )
        s.add("p", "c", "Nuit", "relis le README", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY, agentId = "gem-agent")
        now = at(7, 1)
        val fired = s.fireDue()
        assertEquals(1, fired.size)
        waitUntil { host.status(fired.single())?.let { it.state != RunState.QUEUED } == true }
        val st = host.status(fired.single())
        assertNotEquals("not « Moteur indisponible »: ${st?.detail}", host.texts.engineUnavailable, st?.detail)
        val gemini = adapters[EngineId.GEMINI_CLI]
        assertTrue("Gemini CLI has a routine adapter", gemini != null)
        assertTrue("the prompt reached Gemini CLI", waitUntil { gemini!!.bridge.prompts.isNotEmpty() })
        assertEquals("gemini-2.5-pro", gemini!!.started.single().model)
        assertTrue("never another engine instead", adapters.filterKeys { it != EngineId.GEMINI_CLI }.values.all { it.started.isEmpty() })
    }
}
