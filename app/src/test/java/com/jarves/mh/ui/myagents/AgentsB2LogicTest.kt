package com.jarves.mh.ui.myagents

import com.jarves.mh.outlaw.agents.AgentDelegation
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentShape
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 2.0.0-beta2 agents B: the delegation sheet's state, the chat reply reader, the home tag and the settings mapping. */
class AgentsB2LogicTest {
    @get:Rule val tmp = TemporaryFolder()

    private val d = AgentDelegation(listOf("Astra", "Opal", "Personne"), "Teste le panier")

    @Test fun delegationStateIsReadNeverMadeUp() {
        val astra = PersonalAgent("a", "Astra", "r", tasks = listOf(AgentTask("p", "c1", "t", 1, origin = d.key)))
        val opal = PersonalAgent("o", "Opal", "r", tasks = listOf(AgentTask("p", "c2", "t", 1, origin = "autre")))
        val jules = PersonalAgent("j", "Jules", "r")
        val replies = mapOf(("p" to "c1") to "Trois tests ajoutés.")
        val s = delegationState(listOf(jules, astra, opal), d, "j") { p, c -> replies[p to c] }
        assertEquals(DelegateeState.REPLIED, s[0].state)
        assertEquals("Trois tests ajoutés.", s[0].reply)
        assertEquals("c1", s[0].chatId)
        // A task from another delegation does not count: Opal has not been sent this one.
        assertEquals(DelegateeState.NOT_SENT, s[1].state)
        assertEquals(DelegateeState.UNKNOWN_AGENT, s[2].state)
        val noReply = delegationState(listOf(astra), d, null) { _, _ -> null }
        assertEquals(DelegateeState.SENT, noReply[0].state)
        assertNull(noReply[0].reply)
    }

    @Test fun lastReplyIsTheAgentsAnswerAfterThePersonsLastMessage() {
        val files = tmp.newFolder("files")
        val dir = java.io.File(java.io.File(files, "chats"), "p").apply { mkdirs() }
        fun write(json: String) = java.io.File(dir, "c.json").writeText(json)
        write("[{\"fromUser\":false,\"welcome\":true,\"text\":\"Bonjour\"},{\"fromUser\":true,\"text\":\"brief\"}]")
        assertNull(lastAgentReply(files, "p", "c"))
        write("[{\"fromUser\":true,\"text\":\"brief\"},{\"fromUser\":false,\"text\":\"**Fait** : 3 tests.\"}]")
        assertEquals("Fait : 3 tests.", lastAgentReply(files, "p", "c"))
        write("[{\"fromUser\":true,\"text\":\"brief\"},{\"fromUser\":false,\"text\":\"ok\"},{\"fromUser\":true,\"text\":\"et ?\"}]")
        assertNull(lastAgentReply(files, "p", "c"))
        write("{broken")
        assertNull(lastAgentReply(files, "p", "c"))
        assertNull(lastAgentReply(files, "../x", "c"))
        assertNull(lastAgentReply(files, "p", "nope"))
    }

    @Test fun lastWordsMarkAnOpenQuestionAsWaiting() {
        val files = tmp.newFolder("files2")
        val dir = java.io.File(java.io.File(files, "chats"), "p").apply { mkdirs() }
        java.io.File(dir, "c.json").writeText(
            "[{\"fromUser\":true,\"text\":\"brief\"},{\"fromUser\":false,\"text\":\"On publie ?\\n```outlaw-question\\n{\\\"question\\\":\\\"On publie ?\\\",\\\"options\\\":[\\\"Oui\\\",\\\"Non\\\"]}\\n```\"}]",
        )
        val a = PersonalAgent("a", "Astra", "r", tasks = listOf(AgentTask("p", "c", "t", 1)))
        val w = agentLastWords(files, listOf(a, PersonalAgent("b", "B", "r")))
        assertEquals(1, w.size)
        assertTrue(w.getValue("a").waiting)
    }

    @Test fun tagIsTheTitleElseTheDefaultSpecialty() {
        assertEquals("Testeur", agentTag(PersonalAgent("a", "Astra", "Testeur · Écrit les tests.")))
        assertEquals("Écrit les tests.", agentTagline(PersonalAgent("a", "Astra", "Testeur · Écrit les tests.")))
        assertEquals("Gmail", agentTag(PersonalAgent("a", "Astra", "Testeur · x", title = "Gmail")))
        assertNull(agentTag(PersonalAgent("a", "Courrier", "Rédige les emails.")))
    }

    @Test fun settingsMapTheLookAndKeepIdAndTasks() {
        val a = PersonalAgent("a", "Astra", "r", mascot = AgentMascot.ASTRA.name, tasks = listOf(AgentTask("p", "c", "t", 1)))
        val shape = a.withSettings("  Nova ", " Designer ", " Dessine ", AgentLook(null, AgentShape.ROUNDED, AgentHue.PINK), hidden = true)
        assertEquals("Nova", shape.name)
        assertEquals("Designer", shape.title)
        assertEquals("Dessine", shape.role)
        assertNull(shape.mascot)
        assertEquals("ROUNDED", shape.shape)
        assertEquals("PINK", shape.tint)
        assertTrue(shape.hidden)
        assertEquals(a.tasks, shape.tasks)
        val mascot = a.withSettings("Astra", "", "r", AgentLook(AgentMascot.OPAL, null, null), hidden = false)
        assertEquals("OPAL", mascot.mascot)
        assertNull(mascot.shape)
        assertNull(mascot.tint)
        assertNull(mascot.title)
        assertEquals("Astra", a.withSettings("   ", "", "r", AgentLook(), false).name)
    }

    @Test fun surpriseIsAlwaysAValidLook() {
        val r = kotlin.random.Random(7)
        repeat(200) {
            val l = AgentLook.surprise(r)
            assertTrue((l.mascot == null) != (l.shape == null))
            if (l.shape != null) assertTrue(l.tint != null)
        }
    }

    @Test fun routineRowReadsTheScheduleAndItsLastRuns() {
        val mode = com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER
        fun run(state: com.jarves.mh.outlaw.run.ScheduleRunState, interrupted: Boolean = false) =
            com.jarves.mh.outlaw.run.ScheduleRun("r", 1, mode, state, interrupted = interrupted)
        val s = com.jarves.mh.outlaw.run.TaskSchedule(
            id = "s1", projectId = "p", chatId = "c", title = "Astra · Revue du matin", prompt = "Tâche :\nRelis", mode = mode,
            hour = 8, minute = 30, repeat = com.jarves.mh.outlaw.run.ScheduleRepeat.WEEKDAYS, enabled = false,
            history = listOf(
                run(com.jarves.mh.outlaw.run.ScheduleRunState.DELIVERED),
                run(com.jarves.mh.outlaw.run.ScheduleRunState.FAILED),
                run(com.jarves.mh.outlaw.run.ScheduleRunState.LAUNCHED, interrupted = true),
                run(com.jarves.mh.outlaw.run.ScheduleRunState.LAUNCHED),
            ),
        )
        val r = routineUi(s, "Astra")
        assertEquals("Revue du matin", r.name)
        assertEquals(false, r.enabled)
        assertEquals(listOf(true, false, false, null), r.runs)
        assertEquals("Autre · x", routineUi(s.copy(title = "Autre · x"), "Astra").name)
    }
}
