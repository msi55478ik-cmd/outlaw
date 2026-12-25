package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.0 audit A3: an agent's emoji reaction, read from its reply, lands on the person's message it answers. */
class AgentReactions020Test {
    private val thumbs = "\uD83D\uDC4D"
    private val heart = "\u2764\uFE0F"

    @Test fun oneEmojiNeverWords() {
        assertEquals(thumbs, AgentReactions.of("C’est fait.\n```outlaw-react\n$thumbs\n```"))
        assertEquals(heart, AgentReactions.of("```outlaw-react\n$heart\n```\nMerci !"))
        assertNull("words are not a reaction", AgentReactions.of("```outlaw-react\nbravo\n```"))
        assertNull("nor a number", AgentReactions.of("```outlaw-react\n10\n```"))
        assertNull("nor a long string", AgentReactions.of("```outlaw-react\n" + thumbs.repeat(9) + "\n```"))
        assertNull(AgentReactions.of("pas de bloc"))
        assertFalse(AgentReactions.valid(":)"))
    }

    @Test fun itAnswersThePersonsLastMessageBeforeTheReply() {
        val a = ChatMessage(fromUser = true, text = "Tu peux trier mes mails ?")
        val auto = ChatMessage(fromUser = true, text = "reconnecté", auto = true)
        val reply = ChatMessage(fromUser = false, text = "Avec plaisir.\n```outlaw-react\n$thumbs\n```")
        val b = ChatMessage(fromUser = true, text = "Merci")
        val map = AgentReactions.byUserMessage(listOf(a, auto, reply, b))
        assertEquals(mapOf(a.id to thumbs), map)
    }

    @Test fun agentsAreToldTheyMayReactAndSendAGif() {
        val hints = AgentCards.briefHints(emptyList())
        assertTrue(hints.contains("outlaw-react"))
        assertTrue(hints.contains("GIF"))
    }
}
