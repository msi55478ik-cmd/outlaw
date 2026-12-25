package com.jarves.mh.outlaw.agents

import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.motion.StreamStepHaptics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 2.0 Agents (Guest 2026-10-24): the store, the brief, the action-card parser, and the small 2.0 pure helpers. */
class PersonalAgentsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun createListRecordDeleteRoundTrip() {
        var now = 1_000L
        val store = PersonalAgentStore(tmp.newFolder("agents"), clock = { now })
        val a = store.create("  Relecteur  ", "Relit le code", AgentGlyph.EYE, AgentHue.BLUE)
        assertEquals("Relecteur", a.name)
        assertEquals(1_000L, a.createdAt)
        now = 2_000L
        store.recordTask(a.id, AgentTask("p1", "c1", "Relire le panier", now))
        val back = store.all().single()
        assertEquals(listOf("Relire le panier"), back.tasks.map { it.title })
        store.archive(a.id)
        assertTrue(store.all().isEmpty())
        assertEquals(listOf("Relire le panier"), store.archived().single().tasks.map { it.title })
    }

    @Test fun tasksAreCappedNewestKept() {
        val store = PersonalAgentStore(tmp.newFolder("agents"))
        val a = store.create("A", "r", AgentGlyph.BOT, AgentHue.INDIGO)
        repeat(PersonalAgentStore.MAX_TASKS + 5) { i -> store.recordTask(a.id, AgentTask("p", "c$i", "t$i", i.toLong())) }
        val tasks = store.all().single().tasks
        assertEquals(PersonalAgentStore.MAX_TASKS, tasks.size)
        assertEquals("t${PersonalAgentStore.MAX_TASKS + 4}", tasks.last().title)
    }

    @Test fun memoryIsPerAgentAndAppendIsDatedAndBounded() {
        val root = tmp.newFolder("agents")
        val store = PersonalAgentStore(root)
        val a = store.create("A", "r", AgentGlyph.BOT, AgentHue.INDIGO)
        val b = store.create("B", "r", AgentGlyph.BOT, AgentHue.INDIGO)
        store.setMemory(a.id, "JUnit 4")
        store.appendMemory(a.id, "Robolectric 4.16", "2026-10-25")
        assertEquals("JUnit 4\n\n## 2026-10-25\nRobolectric 4.16", store.memory(a.id))
        assertEquals("", store.memory(b.id))
        store.setMemory(a.id, "x".repeat(PersonalAgentStore.MEMORY_FILE_MAX + 100))
        assertEquals(PersonalAgentStore.MEMORY_FILE_MAX, store.memory(a.id).length)
    }

    @Test fun anIdNeverEscapesTheStoreFolder() {
        val root = tmp.newFolder("agents")
        val store = PersonalAgentStore(root)
        store.setMemory("../../evil", "x")
        assertFalse(java.io.File(root.parentFile, "evil").exists())
        assertTrue(root.walkTopDown().any { it.name == "MEMORY.md" })
    }

    @Test fun aCorruptListReadsAsEmptyNeverThrows() {
        val root = tmp.newFolder("agents")
        java.io.File(root, "agents.json").writeText("{not json")
        assertTrue(PersonalAgentStore(root).all().isEmpty())
    }

    @Test fun briefCarriesPersonaMemoryActionFormatThenTheTask() {
        val agent = PersonalAgent("id", "Testeur", "Écrit les tests.")
        val brief = AgentBrief.compose(agent, "Projet en JUnit 4", "Teste le panier")
        assertTrue(brief.startsWith("Tu es l’agent « Testeur » d’Outlaw."))
        assertTrue(brief.contains("Ton rôle : Écrit les tests."))
        assertTrue(brief.contains("Projet en JUnit 4"))
        assertTrue(brief.contains("```outlaw-action"))
        assertTrue(brief.endsWith("Tâche :\nTeste le panier"))
        // Same inputs, same bytes (a frozen prefix stays cacheable).
        assertEquals(brief, AgentBrief.compose(agent, "Projet en JUnit 4", "Teste le panier"))
    }

    @Test fun briefMemoryKeepsTheNewestEndWithinTheCap() {
        val agent = PersonalAgent("id", "A", "r")
        val mem = "old".repeat(3_000) + "NEWEST"
        val brief = AgentBrief.compose(agent, mem, "t")
        assertTrue(brief.contains("NEWEST"))
        assertTrue(brief.length < AgentBrief.MEMORY_MAX_CHARS + 1_500)
    }

    // Gauntlet (root steer): the long card how-to rides only when the message is about it — the bound above holds.
    @Test fun theLongCardHowToComesOnlyWhenTheMessageIsAboutIt() {
        val agent = PersonalAgent("id", "A", "r")
        val plain = AgentBrief.compose(agent, "", "Relis le README")
        assertFalse(plain.contains(Shop.BRIEF.trimEnd()))
        assertFalse(plain.contains(AgentLookChange.BRIEF.trimEnd()))
        assertTrue(AgentBrief.compose(agent, "", "Trouve-moi un casque et achète le moins cher").contains(Shop.BRIEF.trimEnd()))
        assertTrue(AgentBrief.compose(agent, "", "Change ta couleur").contains(AgentLookChange.BRIEF.trimEnd()))
        assertTrue(AgentBrief.compose(agent, "", "Connecte-toi au site des impôts").contains("outlaw-login {\"site\""))
        // Every card stays named in one line, whatever the message.
        listOf("outlaw-question", "outlaw-idea", "outlaw-wake", "outlaw-rule", "outlaw-goal", "outlaw-look", "outlaw-keep", "outlaw-login",
            "outlaw-form", "outlaw-task", "outlaw-products", "outlaw-react", "\"kind\":\"pay\"").forEach { assertTrue(it, plain.contains(it)) }
    }

    @Test fun actionBlocksParseAndBadOnesAreDropped() {
        val text = "Voici.\n```outlaw-action\n{\"kind\":\"Email\",\"title\":\"Réponse à Awa\",\"to\":\"awa@x.ci\",\"body\":\"Bonjour\"}\n```\n" +
            "```outlaw-action\n{\"body\":\"no title\"}\n```\n```outlaw-action\nnot json\n```\n```kotlin\nval x = 1\n```"
        val actions = AgentActions.parseAll(text)
        assertEquals(1, actions.size)
        val a = actions.single()
        assertEquals("email", a.kind)
        assertEquals("Réponse à Awa", a.title)
        assertEquals("awa@x.ci", a.to)
        assertNull(a.primary)
        assertNull(AgentActions.parseBlock("[1,2]"))
    }

    @Test fun memoryNotesAreCollected() {
        val text = "a\n```outlaw-memory\nAwa préfère le tutoiement\n```\nb\n```outlaw-memory\nLivraison 2 jours\n```"
        assertEquals("Awa préfère le tutoiement\nLivraison 2 jours", AgentActions.memoryNotes(text))
    }

    @Test fun settingsTileColoursAreStableAndMeaningful() {
        assertEquals(IosTileColors.blue(false), IosTileColors.forName("Outlined.VerifiedUser", false))
        assertEquals(IosTileColors.orange(true), IosTileColors.forName("server", true))
        assertEquals(IosTileColors.indigo(false), IosTileColors.forName("Outlined.Hub", false))
        assertEquals(IosTileColors.forName("zzz-unknown", false), IosTileColors.forName("zzz-unknown", false))
        assertNotEquals(IosTileColors.blue(false), IosTileColors.blue(true))
    }

    @Test fun reasonNetworkIsAnOptInRemotePresetOffByDefault() {
        val p = com.jarves.mh.outlaw.tool.builtin.RemotePresets.REASON
        assertEquals(com.jarves.mh.v2arch.reason.ReasonNetwork.URL, p.url)
        assertTrue(p in com.jarves.mh.outlaw.tool.builtin.RemotePresets.all)
        assertNull("no key, no OAuth", p.keyHeader)
    }

    @Test fun streamStepTickOnlyWhileRunningAndGrowing() {
        assertTrue(StreamStepHaptics.shouldTick(running = true, before = 2, now = 3))
        assertFalse(StreamStepHaptics.shouldTick(running = true, before = 3, now = 3))
        assertFalse(StreamStepHaptics.shouldTick(running = false, before = 0, now = 5))
    }
}
