package com.jarves.mh.ui.f5

import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import com.jarves.mh.ui.myagents.agentRows
import com.jarves.mh.ui.myagents.runningChats
import com.jarves.mh.ui.poste.PosteRow
import com.jarves.mh.ui.poste.RowStatus
import com.jarves.mh.ui.poste.RowTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * AUDIT A P1 #11: the green « Travaille » dot was only right when the agent's task was the OPEN chat of the open project;
 * an agent running in another chat (or a routine) read « Au repos ». Red on beta 3: only the open chat counted.
 */
class F5AgentRunningTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun anAgentRunningInAChatThatIsNotOpenIsWorking() {
        val store = PersonalAgentStore(tmp.newFolder())
        val a = store.create("Rex", "Relit les PR.", AgentGlyph.BOT, AgentHue.INDIGO, null)
        val b = store.create("Lina", "Traduit.", AgentGlyph.BOT, AgentHue.TEAL, null)
        store.recordTask(a.id, AgentTask("p2", "c-rex", "Relire", 1L))
        store.recordTask(b.id, AgentTask("p1", "c-lina", "Traduire", 2L))
        // The open chat is Lina's (not running); the run slot holds Rex's chat in another project.
        val slot = PosteRow(missionId = "c-rex", projectId = "p2", title = "Relire", status = RowStatus.Running(null, 1, null), tone = RowTone.Running)
        val (rows, tasks) = agentRows(store.all(), runningChats(null, slot))
        assertTrue(rows.first { it.agent.id == a.id }.running)
        assertFalse(rows.first { it.agent.id == b.id }.running)
        assertEquals(listOf(true), tasks.filter { it.chatId == "c-rex" }.map { it.running })
        // Nothing runs: nobody works.
        assertTrue(agentRows(store.all(), runningChats(null, null)).first.none { it.running })
    }
}
