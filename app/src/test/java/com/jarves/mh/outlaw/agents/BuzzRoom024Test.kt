package com.jarves.mh.outlaw.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.4 (Guest 5 nov. 14:12 « les agents s'arrêtent après chaque tour, pas d'emoji, la conversation n'est pas continue…
 * regarde Buzz by Block »): the group room runs the Buzz harness loop (block/buzz, crates/buzz-acp, Apache-2.0) —
 * every message in the room is an event each other member may answer, agents answer each other, a member who has nothing
 * new stays silent, 👀 then 💬 mark who is on it, and a short chain budget lets the room rest until the person speaks.
 */
class BuzzRoom024Test {
    private val fizz = BuzzRoom.Member("f", "Fizz")
    private val honey = BuzzRoom.Member("h", "Honey")
    private val pollen = BuzzRoom.Member("p", "Pollen")
    private fun room(budget: Int = 6) = BuzzRoom.Room(listOf(fizz, honey, pollen), BuzzRoom.Config(agentChainBudget = budget))

    @Test fun thePersonsMessageWakesEveryMemberWithASeenReaction() {
        val r = room()
        val ev = r.post(null, "On organise un pique-nique samedi ?")
        assertEquals(setOf("f", "h", "p"), r.pendingMembers())
        assertEquals(setOf("👀"), r.reactionsOn(ev.id).values.toSet())
        assertEquals(3, r.reactionsOn(ev.id).size)
    }

    @Test fun aMentionOnlyWakesTheNamedMember() {
        val r = room()
        r.post(null, "@Honey tu peux écrire l'invitation ?")
        assertEquals(setOf("h"), r.pendingMembers())
    }

    @Test fun agentsAnswerEachOtherUntilTheChainBudgetThenTheRoomRests() {
        val r = room(budget = 3)
        r.post(null, "Idées pour samedi ?")
        var spoken = 0
        while (true) {
            val t = r.nextTurn() ?: break
            assertEquals("the speaker shows 💬 while working", "💬", r.reactionsOn(t.events.last().id)[t.member.id])
            assertTrue(r.typing().contains(t.member.id))
            r.complete(t, "Moi je propose un truc différent, numéro ${spoken + 1} 🧺")
            spoken++
            if (spoken > 20) break
        }
        // the 3 first answers each wake the other members (agents talk to agents); after the budget nobody is woken.
        assertTrue("the conversation goes past one round: $spoken", spoken > 3)
        assertTrue("but it rests: $spoken", spoken <= 3 + 3 * 2)
        assertTrue(r.typing().isEmpty())
        assertNull(r.nextTurn())
        // the person speaks again: a fresh chain
        r.post(null, "Et s'il pleut ?")
        assertNotNull(r.nextTurn())
    }

    @Test fun aMemberNeverAnswersItself() {
        val r = room()
        r.post(null, "Salut")
        val t = r.nextTurn()!!
        val out = r.complete(t, "Salut à tous 👋")
        assertNotNull(out.posted)
        assertFalse(r.pendingFor(t.member.id).any { it.id == out.posted!!.id })
    }

    @Test fun silenceAndBareAcknowledgementsPostNothingAndWakeNobody() {
        assertTrue(BuzzRoom.isSilence(""))
        assertTrue(BuzzRoom.isSilence("[silence]"))
        assertTrue(BuzzRoom.isBareAck("Compris !"))
        assertTrue(BuzzRoom.isBareAck("Got it."))
        assertFalse(BuzzRoom.isBareAck("Compris, je prends les boissons 🥤"))
        val r = room()
        r.post(null, "Salut")
        val a = r.nextTurn()!!; r.complete(a, "Salut ! On fait quoi ?")
        // an agent's message woke the others; one answers with a bare « D'accord » — nothing posted, nobody woken.
        val b = r.nextTurn()!!
        val before = r.pendingMembers()
        val out = r.complete(b, "D'accord.")
        assertNull(out.posted)
        assertEquals(before - b.member.id, r.pendingMembers())
    }

    @Test fun aReactionOnlyReplyLandsOnTheMessageAndPostsNoBubble() {
        val r = room()
        val ev = r.post(null, "J'ai eu mon permis !")
        val t = r.nextTurn()!!
        val out = r.complete(t, "```outlaw-react\n🎉\n```")
        assertNull(out.posted)
        assertEquals("🎉", r.reactionsOn(ev.id)[t.member.id])
    }

    @Test fun aMessageArrivingWhileAMemberWorksIsSteeredIntoItsNextTurn() {
        val r = room()
        r.post(null, "On part où ?")
        val t = r.nextTurn()!!
        r.post(null, "Plutôt la mer")
        r.complete(t, "La montagne ? ⛰️")
        var steered: BuzzRoom.Turn? = null
        while (true) { val n = r.nextTurn() ?: break; if (n.member.id == t.member.id) { steered = n; break }; r.complete(n, "") }
        assertNotNull(steered)
        assertTrue(steered!!.steer)
        val prompt = BuzzRoom.prompt(steered, r.history(), r.members)
        assertTrue(prompt.contains("<new-message-arrived-while-you-were-working"))
        assertTrue(prompt.contains("Plutôt la mer"))
    }

    @Test fun thePromptCarriesTheRoomTheRulesAndTheRecentHistoryByName() {
        val r = room()
        r.post(null, "On fait un pique-nique samedi")
        while (r.nextTurn()?.also { r.complete(it, "") } != null) Unit
        r.post(null, "Qui ramène quoi ?")
        val a = r.nextTurn()!!; r.complete(a, "Je prends le pain 🥖")
        val b = r.nextTurn()!!
        val p = BuzzRoom.prompt(b, r.history(), r.members)
        assertTrue("earlier messages are context", p.contains("<conversation-context>\nLa personne : On fait un pique-nique samedi"))
        assertTrue("what to answer, by name", p.contains("<messages>") && p.contains("${a.member.name} : Je prends le pain"))
        assertTrue(p.contains("emoji"))
        assertTrue("silence is allowed", p.contains("[silence]"))
        assertTrue("addressing by @name", p.contains("@"))
        assertFalse("no internal ids", p.contains("\"f\"") || p.contains("id="))
    }

    @Test fun turnsRotateSoTheSameMemberDoesNotAlwaysOpen() {
        val r = room()
        r.post(null, "Un"); val t1 = r.nextTurn()!!; val first1 = t1.member.id; r.complete(t1, "")
        while (r.nextTurn()?.also { r.complete(it, "") } != null) Unit
        r.post(null, "Deux"); val first2 = r.nextTurn()!!.member.id
        assertTrue(first1 != first2)
    }
}
