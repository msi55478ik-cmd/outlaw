package com.jarves.mh.outlaw.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.6 item 1a (Guest 7 nov. 14:48 « 1 » : les agents qui se parlent; ORDERS_026: respect « Les agents peuvent s’écrire
 * entre eux », max hops, no ping-pong). Paperclip's round cap (DEFAULT_MAX_REVIEW_ROUNDS = 3, reset by the person, then
 * handed to the person) on the room's agent-to-agent wakes.
 */
class V026AgentRelayTest {
    private val jules = BuzzRoom.Member("j", "Jules")
    private val mia = BuzzRoom.Member("m", "Mia")
    private val noor = BuzzRoom.Member("n", "Noor")

    @Test fun thePersonAlwaysWakesAndAnAgentNeverWakesItself() {
        val r = AgentRelay(talk = { false })
        assertEquals(AgentRelay.Verdict.WAKE, r.check(null, "j"))
        assertEquals(AgentRelay.Verdict.SELF, AgentRelay().check("j", "j"))
        assertEquals(AgentRelay.Verdict.TALK_OFF, r.check("j", "m"))
    }

    @Test fun theThirdReturnBetweenTheSameTwoAgentsIsHandedToThePerson() {
        val r = AgentRelay()
        assertTrue(r.relay("j", "m"))   // Jules → Mia
        assertTrue(r.relay("m", "j"))   // back: round 1
        assertTrue(r.relay("j", "m"))   // round 2
        assertFalse(r.relay("m", "j"))  // round 3 = Paperclip's cap: not relayed
        assertEquals(listOf(setOf("j", "m")), r.escalations())
        assertTrue("each pair is handed over once", r.escalations().isEmpty())
        assertFalse(r.relay("m", "j"))
        assertTrue("a third agent is not held by their loop", r.relay("j", "n"))
        r.onPerson()
        assertTrue("the person spoke: a fresh start", r.relay("m", "j"))
        assertEquals(0, r.roundsOf("j", "m"))
    }

    @Test fun withTheSwitchOffAnAgentsMessageWakesNobodyInTheRoom() {
        var on = false
        val room = BuzzRoom.Room(listOf(jules, mia, noor), relay = AgentRelay(talk = { on }))
        room.post(null, "Qui s’occupe de l’écran de connexion ?")
        var turns = 0
        while (turns < 10) {
            val t = room.nextTurn() ?: break
            assertTrue("only the person's message is drained", t.events.all { it.authorId == null })
            room.complete(t, "Je prends une partie ; @Noor @Mia @Jules vous faites le reste ? (${t.member.name})")
            turns++
        }
        assertEquals("each member answered the person once, nobody answered an agent", 3, turns)
        on = true
        room.post(null, "Allez-y, parlez-vous")
        val t = room.nextTurn()!!
        room.complete(t, "@Noor @Mia @Jules à vous (${t.member.name})")
        assertTrue("switch on: the others are woken by the agent", listOf("j", "m", "n").filter { it != t.member.id }.all { id -> room.pendingFor(id).any { it.authorId == t.member.id } })
    }

    @Test fun twoAgentsBouncingInARoomStopAndTheRoomSaysWho() {
        val room = BuzzRoom.Room(listOf(jules, mia), BuzzRoom.Config(agentChainBudget = 20))
        room.post(null, "Mettez-vous d’accord sur le nom de l’app")
        var spoken = 0
        while (spoken < 30) {
            val t = room.nextTurn() ?: break
            room.complete(t, "Non, je préfère un autre nom, numéro ${spoken + 1}")
            spoken++
        }
        assertTrue("they answer each other: $spoken", spoken >= 3)
        assertTrue("but the ping-pong stops long before the hop budget: $spoken", spoken <= 6)
        assertNull(room.nextTurn())
        assertEquals(listOf(setOf("j", "m")), room.escalations())
        room.post(null, "Bon, on garde Outlaw.")
        assertNotNull(room.nextTurn())
    }

    @Test fun groupRoomsReadTheSwitchAndReportTheLoopOnce() {
        val rooms = GroupRooms(agentChainBudget = 20)
        rooms.talk = { true }
        var d = rooms.onPerson("g1", listOf(jules, mia), emptyList(), emptyMap(), "Choisissez une couleur")
        var n = 0
        while (d != null && n < 30) { d = rooms.onTurnEnded("g1", "Je ne suis pas d’accord, autre couleur ${n++}") }
        assertEquals(listOf(listOf("Jules", "Mia")), rooms.takeLoops("g1").map { p -> p.map { it.name }.sorted() })
        assertTrue(rooms.takeLoops("g1").isEmpty())
        rooms.talk = { false }
        val off = rooms.onPerson("g2", listOf(jules, mia), emptyList(), emptyMap(), "Salut")!!
        val second = rooms.onTurnEnded("g2", "Bonjour, je regarde ça (${off.member.name})")
        assertNotNull("the other member still answers the person", second)
        assertTrue(second!!.member.id != off.member.id)
        assertNull("switch off: nobody answers an agent", rooms.onTurnEnded("g2", "Bonjour à toi aussi (${second.member.name})"))
    }
}
