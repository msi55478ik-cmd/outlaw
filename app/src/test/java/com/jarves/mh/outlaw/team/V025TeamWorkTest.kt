package com.jarves.mh.outlaw.team

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.5 item 9: Paperclip in Équipe — tickets, threaded comments and the watchdog. */
class V025TeamWorkTest {
    private val t0 = 1_800_000_000_000L

    @Test fun ticketsAndComments() {
        var b = TeamWork.Board(goal = "Sortir le site de la boulangerie avant vendredi")
        b = TeamWork.create(b, "t1", "Page d'accueil", "jules", t0)
        b = TeamWork.create(b, "t2", "Photos des pains", null, t0)
        assertEquals(TeamWork.State.EN_COURS, b.tickets[0].state)
        assertEquals("unassigned is À faire", TeamWork.State.A_FAIRE, b.tickets[1].state)
        b = TeamWork.comment(b, "t1", "jules", "Maquette prête, je code.", t0 + 1)
        b = TeamWork.comment(b, "t1", TeamWork.PERSON, "Mets le logo en haut.", t0 + 2)
        b = TeamWork.comment(b, "t1", TeamWork.PERSON, "   ", t0 + 3)
        assertEquals(2, b.tickets[0].comments.size)
        b = TeamWork.move(b, "t1", TeamWork.State.FINI, t0 + 4)
        assertEquals(listOf("t1"), b.of(TeamWork.State.FINI).map { it.id })
        val back = TeamWork.fromJson(TeamWork.toJson(b))
        assertEquals(b, back)
        assertEquals(TeamWork.Board(), TeamWork.fromJson("pas du json"))
    }

    @Test fun doneWords() {
        assertTrue(TeamWork.saysDone("Terminé."))
        assertTrue(TeamWork.saysDone("C’est fait, la page est en ligne"))
        assertTrue(TeamWork.saysDone("Done — tests pass."))
        assertFalse(TeamWork.saysDone("Ce n'est pas encore fini, il manque le footer"))
        assertFalse(TeamWork.saysDone("Je finis la page"))
        assertFalse(TeamWork.saysDone(null))
    }

    @Test fun watchdogTellsFinishedFromSilentlyBlocked() {
        var b = TeamWork.Board()
        b = TeamWork.create(b, "a", "Formulaire de contact", "jules", t0)
        b = TeamWork.create(b, "b", "Plan du site", "ada", t0)
        b = TeamWork.create(b, "c", "Traduction", "leon", t0)
        b = TeamWork.create(b, "d", "Logo", "iris", t0)
        val later = t0 + 30 * 60_000
        val runs = mapOf(
            "jules" to TeamWork.AgentRun(false, false, t0 + 60_000, "C'est fait : le formulaire envoie bien les messages."),
            "ada" to TeamWork.AgentRun(false, false, t0 + 60_000, "Je regarde la structure…"),
            "leon" to TeamWork.AgentRun(true, false, t0 + 60_000, null),
            "iris" to TeamWork.AgentRun(false, true, t0 + 60_000, "Tu préfères quelle couleur ?"),
        )
        val v = TeamWork.watchdog(b, runs, later)
        assertEquals(listOf("a" to TeamWork.Verdict.FINISHED, "b" to TeamWork.Verdict.SILENTLY_BLOCKED), v.map { it.first.id to it.second })
        assertTrue("not quiet long enough yet", TeamWork.watchdog(b, runs, t0 + 5 * 60_000).none { it.second == TeamWork.Verdict.SILENTLY_BLOCKED })
        val (b2, pings) = TeamWork.applyWatchdog(b, v, later) { verdict, _ -> verdict.name }
        assertEquals(TeamWork.State.FINI, b2.tickets.first { it.id == "a" }.state)
        assertEquals(TeamWork.WATCHDOG, b2.tickets.first { it.id == "a" }.comments.last().author)
        assertEquals(listOf("ada"), pings.map { it.first })
        assertEquals(1, b2.tickets.first { it.id == "b" }.pings)
        // Pinged twice and still silent: Bloqué, the person is told.
        var b3 = b2
        repeat(2) { i ->
            val t = later + (i + 1) * 40 * 60_000L
            b3 = TeamWork.applyWatchdog(b3, TeamWork.watchdog(b3, runs, t), t) { verdict, _ -> verdict.name }.first
        }
        assertEquals(TeamWork.State.BLOQUE, b3.tickets.first { it.id == "b" }.state)
    }
}
