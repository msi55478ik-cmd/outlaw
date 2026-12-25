package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.4: the group chat runs on the Buzz room loop. One engine turn at a time in the group's chat: the person's message is
 * the first member's visible turn, every next member's turn is silent, and each finished answer wakes the others, so the
 * members keep talking to each other after the person's message instead of stopping after one round.
 */
class GroupRooms024Test {
    private val members = listOf(BuzzRoom.Member("f", "Fizz"), BuzzRoom.Member("h", "Honey"))
    private val key = "p:c"

    @Test fun thePersonsMessageIsTheFirstVisibleTurnAndCarriesTheRoom() {
        val rooms = GroupRooms(agentChainBudget = 4)
        val d = rooms.onPerson(key, members, emptyList(), emptyMap(), "On mange où ce soir ?")!!
        assertFalse(d.silent)
        assertEquals("On mange où ce soir ?", d.bubble)
        assertTrue(d.room.startsWith(BuzzRoom.MARK))
        assertTrue(d.room.contains("<messages>"))
        assertEquals(setOf(d.member.id), rooms.typing(key))
    }

    @Test fun eachAnswerWakesTheOthersSoTheConversationGoesOn() {
        val rooms = GroupRooms(agentChainBudget = 4)
        val d1 = rooms.onPerson(key, members, emptyList(), emptyMap(), "On mange où ?")!!
        val d2 = rooms.onTurnEnded(key, "Pizza ? 🍕")!!
        assertTrue(d2.silent)
        assertNotEquals(d1.member, d2.member)
        assertTrue(d2.room.contains("${d1.member.name} : Pizza ?"))
        val d3 = rooms.onTurnEnded(key, "Plutôt sushi 🍣 @${d1.member.name}")
        assertNotNull("the first member answers the second one", d3)
        assertEquals(d1.member, d3!!.member)
    }

    @Test fun aPersonMessageDuringATurnWaitsForItThenIsSteered() {
        val rooms = GroupRooms()
        val d1 = rooms.onPerson(key, members, emptyList(), emptyMap(), "On part où ?")!!
        assertNull("never two engine turns at once in one chat", rooms.onPerson(key, members, emptyList(), emptyMap(), "Plutôt la mer"))
        var next = rooms.onTurnEnded(key, "La montagne ⛰️")
        while (next != null && next.member != d1.member) next = rooms.onTurnEnded(key, BuzzRoom.SILENCE)
        assertNotNull(next)
        assertTrue(next!!.room.contains("<new-message-arrived-while-you-were-working"))
    }

    @Test fun aFailedTurnStopsTheLoop() {
        val rooms = GroupRooms()
        rooms.onPerson(key, members, emptyList(), emptyMap(), "Salut")
        assertNull(rooms.onTurnEnded(key, "", failed = true))
        assertTrue(rooms.typing(key).isEmpty())
    }

    @Test fun aReopenedGroupRemembersItsThread() {
        val hello = ChatMessage(fromUser = true, text = "Salut")
        val reply = ChatMessage(fromUser = false, text = "Coucou 👋")
        val silent = ChatMessage(fromUser = false, text = BuzzRoom.SILENCE)
        val rooms = GroupRooms()
        val d = rooms.onPerson(key, members, listOf(hello, reply, silent), mapOf(reply.id to "f", silent.id to "h"), "Ça va ?")!!
        assertTrue(d.room.contains("La personne : Salut"))
        assertTrue(d.room.contains("Fizz : Coucou"))
        assertFalse(d.room.contains("Honey : [silence]"))
    }

    @Test fun anUnknownChatsTurnEndIsIgnored() {
        assertNull(GroupRooms().onTurnEnded("x:y", "bonjour"))
    }
}
