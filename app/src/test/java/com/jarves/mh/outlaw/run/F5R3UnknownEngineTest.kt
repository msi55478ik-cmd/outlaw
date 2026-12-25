package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.ui.VmRunHost
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
 * F5 R3 S-R2-3 (CRITIC_F5_R2): an agent — or « Par défaut » — on an engine the run host does not know (a Gemini agent
 * before the F3 merge, any future engine) ran its routine silently on Claude Code. Now it fails « Moteur indisponible »
 * and nothing is submitted. Red on cffdb3b7: engineOfChoice returned null for an unknown id (= « Par défaut ») and
 * VmRunHost.engineOf fell back to Claude Code.
 */
class F5R3UnknownEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneId.of("Europe/Paris")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 10, 27, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private fun schedules(now: () -> Long, submitted: MutableList<RunSpec>, engineOf: (String) -> RoutineEngine?, default: () -> EngineId?) =
        Schedules(
            ScheduleStore(File(tmp.root, "schedules.json")), { submitted += it }, { ProjectApprovalMode.DEMANDER }, {}, now, { zone },
            agentEngine = engineOf, defaultEngine = default,
        )

    @Test fun anAgentOnAnUnknownEngineFailsLoudly_neverRunsElsewhere() = runBlocking {
        val submitted = CopyOnWriteArrayList<RunSpec>()
        var now = at(6, 0)
        val choice = com.jarves.mh.outlaw.agents.AgentEngineChoice(engine = "gemini")
        val s = schedules({ now }, submitted, { ScheduleWiring.engineOfChoice(choice) }, { EngineId.CLAUDE_CODE })
        s.add("p", "c", "Nuit", "corrige le build", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY, agentId = "gem-agent")
        now = at(7, 1)
        s.fireDue()
        assertTrue("nothing ran on another engine", submitted.isEmpty())
        val run = s.list.value.single().history.last()
        assertEquals(ScheduleRunState.FAILED, run.state)
        assertEquals(Schedules.ENGINE_UNAVAILABLE, run.detail)
        assertTrue("the routine stays on for when the engine is back", s.list.value.single().enabled)
        assertNull("« Tester » is refused too", s.runNow(s.list.value.single().id))
        assertTrue(submitted.isEmpty())
    }

    @Test fun parDefautOnAnUnknownEngineFailsLoudly() = runBlocking {
        val submitted = CopyOnWriteArrayList<RunSpec>()
        var now = at(6, 0)
        val s = schedules({ now }, submitted, { null }, { VmRunHost.defaultRoutineEngine("gemini") })
        s.add("p", "c", "Nuit", "corrige", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY)
        now = at(7, 1)
        s.fireDue()
        assertTrue(submitted.isEmpty())
        assertEquals(Schedules.ENGINE_UNAVAILABLE, s.list.value.single().history.last().detail)
    }

    @Test fun theDefaultEngineIsReadStrictly() {
        assertNull("an engine the app does not know", VmRunHost.defaultRoutineEngine("gemini"))
        assertEquals(EngineId.CLAUDE_CODE, VmRunHost.defaultRoutineEngine("claude-code"))
        assertEquals(EngineId.OUTLAW, VmRunHost.defaultRoutineEngine("outlaw"))
        assertEquals(EngineId.ANTIGRAVITY, VmRunHost.defaultRoutineEngine("antigravity"))
    }
}
