package com.jarves.mh.ui.poste

import com.jarves.mh.mission.MissionState
import com.jarves.mh.mission.MissionSummary
import com.jarves.mh.mission.RunSlots
import com.jarves.mh.outlaw.agents.AgentChats
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 2.2 (Guest 2026-10-26 09:52Z « enlève les discussions avec les agents dans la partie normale, fais comme Grok Bot »):
 * an existing mixed index — normal chats and agent chats side by side — ends up with the normal part (Récent, the project
 * counts, the first-run test, the search) free of agent chats, while every agent chat is still on disk, still in the
 * index and still listed under its agent. Nothing is deleted.
 */
class AgentChatsSeparationRedTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_792_920_600_000L
    private val projects = listOf(ProjectChip("p1", "App"), ProjectChip("q", "Bonjour", free = true))
    private fun m(id: String, project: String, ago: Long, title: String = "Conversation $id") =
        MissionSummary(id = id, projectId = project, title = title, state = MissionState.Done(), updatedAt = now - ago, preview = "aperçu $id")

    private val mixed = listOf(
        m("n1", "p1", 60_000), m("j1", "p1", 120_000, "Jules : relis la PR"), m("n2", "q", 180_000),
        m("w1", "q", 240_000, "Whisk : veille"), m("g1", "p1", 300_000, "Groupe : point du lundi"),
    )

    private fun agentsOnDisk(): PersonalAgentStore {
        val store = PersonalAgentStore(tmp.newFolder("agents"))
        val jules = store.create("Jules", "r", AgentGlyph.BOT, AgentHue.BLUE)
        val whisk = store.create("Whisk", "r", AgentGlyph.EYE, AgentHue.EMERALD)
        store.recordTask(jules.id, AgentTask("p1", "j1", "relis la PR", now))
        store.recordTask(whisk.id, AgentTask("q", "w1", "veille", now))
        // A group message is one ordinary task per member, recorded on each member (AgentGroups).
        store.recordTask(jules.id, AgentTask("p1", "g1", "point du lundi", now, origin = "group:g"))
        return store
    }

    private fun build(agentChats: Set<String>, query: String? = null) = PosteModel.build(
        PosteModel.Inputs(missions = mixed, projects = projects, selectedProjectId = "p1", slot = RunSlots.Slot.Free, now = now, agentChats = agentChats, searchQuery = query),
    )

    @Test fun normalPartShowsOnlyNormalChats() {
        val ids = AgentChats.of(agentsOnDisk().all())
        assertEquals(setOf("j1", "w1", "g1"), ids)
        val s = build(ids)
        assertEquals(listOf("n1", "n2"), s.recent.map { it.missionId })
        assertEquals(listOf("n1", "n2"), s.recentGroups.flatMap { g -> g.rows.map { it.missionId } })
        // The project's count is of its normal chats only (p1: n1; the agent chats j1 and g1 are not counted).
        assertEquals(1, s.projects.first { it.id == "p1" }.missions)
        assertEquals(0, s.recentMore)
    }

    @Test fun searchInTheNormalPartFindsNoAgentChat() {
        val ids = AgentChats.of(agentsOnDisk().all())
        val s = build(ids, query = "conversation")
        assertEquals(listOf("n1", "n2"), s.search!!.results.map { it.missionId })
        assertTrue(build(ids, query = "Jules").search!!.results.isEmpty())
    }

    @Test fun everyAgentChatStaysReachableUnderItsAgent() {
        val store = agentsOnDisk()
        val byAgent = store.all().associate { a -> a.name to a.tasks.map { it.chatId }.toSet() }
        assertEquals(setOf("j1", "g1"), byAgent["Jules"])
        assertEquals(setOf("w1"), byAgent["Whisk"])
        // Nothing left the index: hiding is a filter, not a delete.
        assertEquals(5, mixed.size)
        assertEquals(mixed.map { it.id }.toSet() - AgentChats.of(store.all()), build(AgentChats.of(store.all())).recent.map { it.missionId }.toSet())
    }

    @Test fun firstRunIsNotFooledByAgentChatsAlone() {
        val onlyAgents = PosteModel.build(
            PosteModel.Inputs(missions = mixed.filter { it.id in setOf("j1", "w1") }, projects = projects, selectedProjectId = "p1", slot = RunSlots.Slot.Free, now = now, agentChats = setOf("j1", "w1")),
        )
        assertTrue("only agent chats: the normal part is still empty (first-run hello)", onlyAgents.firstRun)
        assertTrue(onlyAgents.recent.isEmpty())
    }
}
