package com.jarves.mh.outlaw.agents

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.4 (Guest 5 nov. 14:12, « il n'utilise pas d'emoji… ça ne ressemble même pas à des discussions humaines »): every
 * agent speaks with the human voice of Buzz's built-in personas (Fizz, Honey, Pollen: « add occasional emoji — keep it
 * charming, never distracting »), in its 1:1 chat as in a group.
 */
class AgentVoice024Test {
    @Test fun everyBriefCarriesTheHumanVoiceWithOccasionalEmoji() {
        val a = PersonalAgent(id = "a", name = "Fizz", role = "Idées")
        val brief = AgentBrief.wrap(a, "").before
        assertTrue(brief, brief.contains(AgentBrief.VOICE))
        assertTrue(AgentBrief.VOICE.contains("emoji"))
        assertTrue("never a wall of emoji", AgentBrief.VOICE.contains("jamais"))
    }
}
