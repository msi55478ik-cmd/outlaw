package com.jarves.mh.outlaw.agents

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * « Supprimer l’agent » ARCHIVES the agent (Guest 09:52Z: agent chats live only in Agents, hidden, never deleted; code
 * critic B1 R2 M3). After it: the agent leaves the list; its folder and MEMORY.md are still on disk; its chats are still
 * an agent's (out of Récent, search and the counts) and are listed under Agents › « Archivés »; the chat files are not
 * touched; the other agents keep theirs. The dialog says exactly that (f22h_delete_body, 7 locales).
 */
class AgentDeleteB1Test {
    private val tmp: File = Files.createTempDirectory("agentdel").toFile()
    @After fun tearDown() { tmp.deleteRecursively(); AgentChats.publish(emptyList()) }

    @Test fun deletingAnAgentArchivesItAndKeepsItsFolderMemoryAndChatsInAgents() {
        val root = File(tmp, "outlaw-agents")
        val store = PersonalAgentStore(root, clock = { 42L })
        val todd = store.create("Todd", "Organise ta semaine.", AgentGlyph.BOT, AgentHue.EMERALD)
        val jules = store.create("Jules", "Relis mes textes.", AgentGlyph.BOT, AgentHue.INDIGO)
        store.recordTask(todd.id, AgentTask("p1", "chat-todd", "Planifie lundi", 1L))
        store.recordTask(jules.id, AgentTask("p1", "chat-jules", "Relis", 2L))
        store.setMemory(todd.id, "Guest préfère le lundi matin.")
        val chatFile = File(tmp, "projects/p1/chats/chat-todd.json").apply { parentFile?.mkdirs(); writeText("{}") }
        val folder = File(root, todd.id)
        assertTrue(folder.isDirectory)

        store.archive(todd.id)

        assertEquals("it leaves the list", listOf("Jules"), store.all().map { it.name })
        assertEquals("it is listed as archived", listOf(todd.id), store.archived().map { it.id })
        assertEquals(42L, store.archived().single().archivedAt)
        assertTrue("its folder is kept", folder.isDirectory)
        assertEquals("its memory is kept", "Guest préfère le lundi matin.", store.memory(todd.id))
        assertTrue("its chats stay out of Récent", "chat-todd" in AgentChats.ids.value)
        assertTrue("the other agent keeps its chats", "chat-jules" in AgentChats.ids.value)
        assertTrue("nothing erased", chatFile.isFile)
        assertEquals("its tasks are kept for « Archivés »", listOf("chat-todd"), store.archived().single().tasks.map { it.chatId })
    }

    @Test fun anArchivedAgentSurvivesLaterWritesAndAppStart() {
        val root = File(tmp, "outlaw-agents")
        val store = PersonalAgentStore(root)
        val todd = store.create("Todd", "r", AgentGlyph.BOT, AgentHue.EMERALD)
        store.recordTask(todd.id, AgentTask("p1", "chat-todd", "t", 1L))
        store.archive(todd.id)
        // Later writes (a new agent, an update of another) never drop the archived one.
        val opal = store.create("Opal", "r", AgentGlyph.BOT, AgentHue.INDIGO)
        store.update(opal.id) { it.copy(title = "Design") }
        store.update(todd.id) { it.copy(name = "Renamed") }
        assertEquals(listOf(todd.id), store.archived().map { it.id })
        assertFalse(store.all().any { it.id == todd.id })
        // App start: a fresh store publishes every agent's chats, the archived ones included.
        AgentChats.publish(emptyList())
        PersonalAgentStore(root).publishChats()
        assertTrue("chat-todd" in AgentChats.ids.value)
    }
}
