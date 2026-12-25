package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.ChatMessage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.5 (Guest 6 nov. 10:55 « regarde pour les calculs et autres comme ça n'est pas bon », x-refs/guest-bugs-025/):
 * in the group room, a member's bubble repeated its own name (« Mariner : … », copied from the room's « Nom : » lines),
 * a member said « le dossier est vide » because it was never told which project the room works in, and a stopped turn
 * showed no reason.
 */
class V025RoomFixesTest {
    private val members = listOf(BuzzRoom.Member("m", "Mariner"), BuzzRoom.Member("a", "Astra"))
    private val key = "p:c"
    private val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test fun aMembersOwnNameIsTakenOffItsMessage() {
        val rooms = GroupRooms(agentChainBudget = 4)
        val d1 = rooms.onPerson(key, members, emptyList(), emptyMap(), "Calcule le pas de temps")!!
        val name = d1.member.name
        val d2 = rooms.onTurnEnded(key, "$name : Δt = 1/60 s")!!
        assertTrue(d2.room, d2.room.contains("$name : Δt = 1/60 s"))
        assertFalse("never « $name : $name : »", d2.room.contains("$name : $name"))
        // Bold and colon variants, and a reopened room's history.
        val again = GroupRooms()
        val r = ChatMessage(fromUser = false, text = "**Mariner** : la boucle tourne à 60 Hz")
        val d = again.onPerson("x:y", members, listOf(ChatMessage(fromUser = true, text = "Salut"), r), mapOf(r.id to "m"), "Et ensuite ?")!!
        assertTrue(d.room, d.room.contains("Mariner : la boucle tourne à 60 Hz"))
        assertFalse(d.room, d.room.contains("Mariner : **Mariner**") || d.room.contains("Mariner : Mariner"))
    }

    @Test fun theNameAloneOnItsFirstLineGoesToo() {
        // salon-mariner-latex.jpg: « **Mariner :** » on its own line, then the answer.
        assertEquals("@Jules @Astra on part sur un pas fixe", BuzzRoom.stripOwnName("**Mariner :**\n@Jules @Astra on part sur un pas fixe", "Mariner"))
        assertEquals("Astra le dit", BuzzRoom.stripOwnName("Astra le dit", "Astra"))
    }

    @Test fun theRoomRulesSayNotToWriteItsName() {
        assertTrue(BuzzRoom.rules("Mariner", listOf("Astra")).contains("ton propre nom"))
    }

    @Test fun theChatShowsTheBubbleWithoutTheName() {
        val code = File(main, "com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue("the group view takes the name off", code.contains("BuzzRoom.stripOwnName("))
    }

    @Test fun membersAreToldWhichProjectTheRoomWorksIn() {
        val line = GroupRooms.workspaceLine("Simulation", listOf("main.py", "physics.py", "README.md"))
        assertTrue(line, line.contains("Simulation") && line.contains("physics.py"))
        val free = GroupRooms.workspaceLine(null, null)
        assertTrue("a free chat says so instead of « le dossier est vide »: $free", free.contains("discussion libre"))
        val bridge = File(main, "com/jarves/mh/ui/myagents/AgentCardsBridge.kt").readText()
        assertTrue("every member's turn carries it", bridge.substringAfter("private fun roomWrap(").contains("GroupRooms.workspaceLine("))
    }

    @Test fun aStoppedTurnAlwaysSaysWhy() {
        val code = File(main, "com/jarves/mh/ui/ChatScreen.kt").readText()
        val card = code.substringAfter("private fun InterruptionCard(").substringBefore("\n@Composable")
        assertTrue("the engine's own human reason comes before « Interrompu par Android »", card.contains("s.detail"))
    }
}
