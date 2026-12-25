package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.PersonalAgentStore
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

/**
 * v21 — hf2 critic S4 (storage half): an agent's routine stored the whole composed brief, with the agent's memory frozen
 * at creation, in the Schedules JSON. It now stores what was typed plus the agent's id; the brief (with the memory of
 * that moment) is composed when it fires.
 */
class V21AgentRoutineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneId.of("Europe/Paris")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 10, 26, h, m, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun aRoutineStoresTheInstructionAndAgentId_andComposesTheBriefWithTodaysMemoryWhenItFires() = runBlocking {
        val agentsDir = File(tmp.root, "outlaw-agents")
        val agents = PersonalAgentStore(agentsDir)
        val jules = agents.create("Jules", "Relecteur", AgentGlyph.BOT, AgentHue.INDIGO)
        agents.setMemory(jules.id, "Ancienne note.")
        var now = at(6, 0)
        val submitted = mutableListOf<RunSpec>()
        val file = File(tmp.root, "schedules.json")
        val s = Schedules(
            ScheduleStore(file), { submitted += it }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone },
            agentPrompt = { id, instruction -> ScheduleWiring.agentPrompt(agentsDir, id, instruction) },
        )
        val r = s.add("p", "c", "Jules · Matin", "relis le README", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY, agentId = jules.id)
        val saved = ScheduleStore(file).load().single { it.id == r.id }
        assertEquals("only what was typed is stored", "relis le README", saved.prompt)
        assertEquals(jules.id, saved.agentId)
        assertFalse("no brief in the schedules file", file.readText().contains("Tu es l’agent"))

        agents.setMemory(jules.id, "Note du jour.")
        now = at(7, 1)
        s.fireDue()
        val prompt = submitted.single().prompt
        assertEquals(AgentBrief.compose(agents.all().single { it.id == jules.id }, "Note du jour.", "relis le README"), prompt)
        assertTrue("the memory is today\u2019s, not the one frozen at creation", prompt.contains("Note du jour.") && !prompt.contains("Ancienne note."))
        assertEquals("the run is titled by what was asked", "relis le README", AgentBrief.splitComposed(prompt)?.second)
    }

    @Test fun anAgentDeletedSinceRunsTheInstructionAlone_andOldRoutinesAndPlainSchedulesAreUnchanged() = runBlocking {
        val agentsDir = File(tmp.root, "outlaw-agents")
        var now = at(6, 0)
        val submitted = mutableListOf<RunSpec>()
        val file = File(tmp.root, "schedules.json")
        val s = Schedules(
            ScheduleStore(file), { submitted += it }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone },
            agentPrompt = { id, instruction -> ScheduleWiring.agentPrompt(agentsDir, id, instruction) },
        )
        s.add("p", "c", "", "fais les tests", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.ONCE, agentId = "gone")
        s.add("p", "c", "", "Tu es l’agent « X » d’Outlaw. (brief 2.0.0-beta2)", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.ONCE)
        now = at(7, 1)
        s.fireDue()
        assertEquals(setOf("fais les tests", "Tu es l’agent « X » d’Outlaw. (brief 2.0.0-beta2)"), submitted.map { it.prompt }.toSet())
        // A file without agentId (every schedule before v21) reads as null; a non-string value is ignored.
        val legacy = ScheduleStore(file).load()
        assertEquals(1, legacy.count { it.agentId == null })
        file.writeText(file.readText().replace("\"agentId\":\"gone\"", "\"agentId\":42"))
        assertTrue(ScheduleStore(file).load().all { it.agentId == null })
        assertNull(ScheduleWiring.agentPrompt(agentsDir, "gone", "x"))
    }

    /** Code critic B1 R3 SHOULD: « Supprimer l’agent » archives it — its routines stop (turn off) instead of running. */
    @Test fun anArchivedAgentsRoutinesStop() = runBlocking {
        val agentsDir = File(tmp.root, "outlaw-agents")
        val agents = PersonalAgentStore(agentsDir)
        val jules = agents.create("Jules", "Relecteur", AgentGlyph.BOT, AgentHue.INDIGO)
        val ada = agents.create("Ada", "Testeuse", AgentGlyph.BOT, AgentHue.INDIGO)
        var now = at(6, 0)
        val submitted = mutableListOf<RunSpec>()
        val file = File(tmp.root, "schedules.json")
        val s = Schedules(
            ScheduleStore(file), { submitted += it }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone },
            agentPrompt = { id, instruction -> ScheduleWiring.agentPrompt(agentsDir, id, instruction) },
            agentArchived = { id -> ScheduleWiring.agentArchived(agentsDir, id) },
        )
        val r = s.add("p", "c", "Jules · Matin", "relis le README", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY, agentId = jules.id)
        s.add("p", "c", "Ada · Matin", "lance les tests", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY, agentId = ada.id)
        agents.archive(jules.id)
        assertTrue(ScheduleWiring.agentArchived(agentsDir, jules.id))
        assertFalse(ScheduleWiring.agentArchived(agentsDir, ada.id))
        now = at(7, 1)
        s.fireDue()
        assertEquals("only the live agent's routine ran", 1, submitted.size)
        assertTrue(submitted.single().prompt.contains("lance les tests"))
        val off = ScheduleStore(file).load().single { it.id == r.id }
        assertFalse("the archived agent's routine is turned off", off.enabled)
        assertEquals(Schedules.AGENT_ARCHIVED, off.history.last().detail)
    }

    // STOP critic R2 S3: the composed routine prompt goes to the run journal on every fire: masked like the chat path.
    @Test fun aKeyInTheAgentsMemoryIsMaskedInTheRoutinePrompt() {
        val agentsDir = File(tmp.root, "outlaw-agents")
        val agents = PersonalAgentStore(agentsDir)
        val jules = agents.create("Jules", "Relecteur", AgentGlyph.BOT, AgentHue.INDIGO)
        val key = "sk-ant-api03-AAAAAAAAAAAAAAAAAAAAAAAA"
        agents.setMemory(jules.id, "La clé du projet : $key")
        val prompt = ScheduleWiring.agentPrompt(agentsDir, jules.id, "relis le README")!!
        assertFalse("no key in the routine prompt", prompt.contains(key))
        assertTrue(prompt.endsWith("relis le README"))
    }
}
