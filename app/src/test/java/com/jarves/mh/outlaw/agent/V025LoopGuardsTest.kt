package com.jarves.mh.outlaw.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.tool.ToolRegistry
import kotlinx.coroutines.runBlocking

/**
 * 0.2.5 item 7 (LOOP_STUDY_025 §7: Buzz reply guard + OpenMausBot « announced an action without doing it » + Hermes
 * 3-strike tool validation): no more silent stops, no more « je vais le faire » without a tool, no endless bad calls.
 */
class V025LoopGuardsTest {
    @Test fun silentEndGetsOneNudge() {
        assertNotNull(LoopGuards.nudge("", nudgesSoFar = 0))
        assertNotNull(LoopGuards.nudge("  \n ", nudgesSoFar = 0))
        assertNotNull("a card alone is not a word", LoopGuards.nudge("```outlaw-task\n{\"title\":\"x\"}\n```", nudgesSoFar = 0))
        assertNull("bounded", LoopGuards.nudge("", nudgesSoFar = LoopGuards.MAX_NUDGES))
        assertNull(LoopGuards.nudge("C’est fait : la page est en ligne.", nudgesSoFar = 0))
    }

    @Test fun announcedButNotDone() {
        assertTrue(LoopGuards.announcesAction("Ok, je vais lancer les tests maintenant."))
        assertTrue(LoopGuards.announcesAction("Je m’en occupe tout de suite."))
        assertTrue(LoopGuards.announcesAction("Let me check the logs."))
        assertTrue(LoopGuards.announcesAction("I'll run the build now."))
        assertTrue(LoopGuards.announcesAction("Je lance la recherche…"))
        assertFalse(LoopGuards.announcesAction("J’ai lancé les tests : 12 passent."))
        assertFalse("a question to the person is fine", LoopGuards.announcesAction("Je vais le faire si tu veux — je lance ?"))
        assertFalse(LoopGuards.announcesAction("Voici le résumé de la réunion."))
        val n = LoopGuards.nudge("Je vais lancer les tests maintenant.", nudgesSoFar = 0)
        assertNotNull(n); assertTrue(n!!.contains("tool"))
    }

    @Test fun threeBadCallsInARow() {
        val s = LoopGuards.Strikes()
        assertNull(s.bad("no such tool"))
        assertNull(s.bad("bad json"))
        s.good()
        assertNull(s.bad("again"))
        assertNull(s.bad("again"))
        assertNotNull("third in a row ends the run", s.bad("again"))
        assertEquals(3, LoopGuards.MAX_STRIKES)
    }

    @Test fun argumentsMustBeAnObject() {
        assertNull(LoopGuards.badArguments("""{"path":"a.txt"}"""))
        assertNull(LoopGuards.badArguments(""))
        assertNotNull(LoopGuards.badArguments("""{"path":"a.txt""""))
        assertNotNull(LoopGuards.badArguments("""["a"]"""))
        val m = LoopGuards.unknownTool("raed_file", listOf("read_file", "write_file", "shell"))
        assertTrue(m.contains("read_file"))
    }

    @Test fun theLoopSendsASilentEndBack() = runBlocking {
        // A blank answer is already retried by the loop; a card with no word for the person was not.
        val cardOnly = "```outlaw-task\n{\"title\":\"Page\",\"status\":\"done\"}\n```"
        val loop = H4.loop(FakeProvider(listOf(H4.say(cardOnly), H4.say("C’est fait, la page est en ligne."))), ToolRegistry(emptyList()), H4Port())
        val events = mutableListOf<EngineEvent>()
        val r = loop.run(H4.input()) { events += it }
        assertEquals(RunEnd.DONE, r.end)
        assertTrue(r.transcript.any { it is ModelMessage.User && it.text == LoopGuards.SILENT_NUDGE })
        assertTrue(events.any { it is EngineEvent.Note && it.title == OutlawAgentLoop.GUARD_TITLE })
    }

    @Test fun theLoopEndsAfterThreeUnknownTools() = runBlocking {
        val loop = H4.loop(
            FakeProvider(listOf(H4.call("a", "nope", "{}"), H4.call("b", "nope", "{}"), H4.call("c", "nope", "{}"), H4.say("fini"))),
            ToolRegistry(emptyList()), H4Port(),
        )
        val r = loop.run(H4.input()) { }
        assertEquals(RunEnd.FAILED, r.end)
        assertTrue(r.detail.contains("invalides"))
    }

    @Test fun aFailedCallCarriesTheReflection() = runBlocking {
        val failing = com.jarves.mh.outlaw.testing.FakeTool("read_file", com.jarves.mh.outlaw.core.ToolAccess.READ) {
            com.jarves.mh.outlaw.tool.ToolOutcome("error: no such file", "Échec", isError = true)
        }
        val loop = H4.loop(FakeProvider(listOf(H4.call("a", "read_file", "{}"), H4.say("Le fichier n’existe pas."))), ToolRegistry(listOf(failing)), H4Port())
        val r = loop.run(H4.input()) { }
        val reply = r.transcript.filterIsInstance<ModelMessage.ToolReply>().single()
        assertTrue(reply.content.endsWith(LoopGuards.REFLECTION))
    }
}
