package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.4 group chat on screen (Buzz room): a member's [silence] or bare « D'accord » is no bubble; a member's reaction lands
 * on the message it answered — the person's or another member's — and several members' reactions stack on one message;
 * while a turn runs, the member answering is named (« Honey écrit… »).
 */
class GroupView024Test {
    private val party = "\uD83C\uDF89"
    private val laugh = "\uD83D\uDE02"

    @Test fun silenceAndBareAcksAreNoBubbles() {
        val p = ChatMessage(fromUser = true, text = "On y va ?")
        val a = ChatMessage(fromUser = false, text = "[silence]")
        val b = ChatMessage(fromUser = false, text = "D'accord.")
        val c = ChatMessage(fromUser = false, text = "Oui, je prends la voiture 🚗")
        val reactOnly = ChatMessage(fromUser = false, text = "```outlaw-react\n$party\n```")
        val v = BuzzRoom.groupView(listOf(p, a, b, c, reactOnly), mapOf(a.id to "f", b.id to "h", c.id to "p", reactOnly.id to "f"))
        assertEquals(setOf(a.id, b.id, reactOnly.id), v.hidden)
    }

    @Test fun reactionsLandOnTheMessageAnsweredEvenAnotherMembersAndStack() {
        val p = ChatMessage(fromUser = true, text = "J'ai eu mon permis !")
        val f = ChatMessage(fromUser = false, text = "```outlaw-react\n$party\n```")
        val h = ChatMessage(fromUser = false, text = "Bravo !! Premier trajet : la plage ? 🏖️")
        val turn = ChatMessage(fromUser = true, text = "Bravo", auto = true, autoKind = AutoKind.GROUP_TURN)
        val pol = ChatMessage(fromUser = false, text = "Haha oui 😄\n```outlaw-react\n$laugh\n```")
        val v = BuzzRoom.groupView(listOf(p, f, turn, h, turn.copy(id = "t2"), pol), mapOf(f.id to "f", h.id to "h", pol.id to "p"))
        assertEquals(listOf("f" to party), v.reactions[p.id])
        assertEquals("Pollen's reaction answers Honey's message, the last visible one before it", listOf("p" to laugh), v.reactions[h.id])
        val p2 = ChatMessage(fromUser = true, text = "Merci !")
        val r1 = ChatMessage(fromUser = false, text = "```outlaw-react\n$party\n```")
        val r2 = ChatMessage(fromUser = false, text = "```outlaw-react\n$laugh\n```")
        val v2 = BuzzRoom.groupView(listOf(p2, r1, r2), mapOf(r1.id to "f", r2.id to "h"))
        assertEquals(listOf("f" to party, "h" to laugh), v2.reactions[p2.id])
    }

    @Test fun theMemberAnsweringIsNamedWhileATurnRuns() {
        val turn = ChatMessage(fromUser = true, text = "x", auto = true, autoKind = AutoKind.GROUP_TURN, brief = com.jarves.mh.model.PromptWrap("", speaker = "h", silent = true))
        assertEquals("h", BuzzRoom.answering(listOf(turn), running = true))
        assertEquals(null, BuzzRoom.answering(listOf(turn), running = false))
        assertTrue(BuzzRoom.answering(emptyList(), running = true) == null)
    }
}
