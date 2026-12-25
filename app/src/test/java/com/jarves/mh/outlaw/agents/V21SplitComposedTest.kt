package com.jarves.mh.outlaw.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** v21 (beta2.1 hf2 critic S1): a message the person typed that merely contains a brief's words is never split. RED on 9efe27a7. */
class V21SplitComposedTest {
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Écrit les mails")

    @Test fun aRealComposedBriefStillSplits() {
        val composed = AgentBrief.compose(jules, "", "fais le devis")
        val (_, shown) = assertNotNullPair(AgentBrief.splitComposed(composed))
        assertEquals("fais le devis", shown)
    }

    @Test fun aPastedMessageWithTheWordsIsLeftWhole() {
        val pasted = "Tu es l’agent « X » d’Outlaw. Sois bref.\n\nTâche :\nfais Y"
        assertNull(AgentBrief.splitComposed(pasted))
        val withProse = "Regarde ce prompt :\n" + AgentBrief.compose(jules, "", "fais Y")
        assertNull("prose before the brief: typed by the person", AgentBrief.splitComposed(withProse))
    }

    // STOP critic R1 S2: a memory note that itself contains « Tâche : » still splits at the real task line.
    @Test fun aMemoryNoteWithTheTaskWordStillSplits() {
        val composed = AgentBrief.compose(jules, "Rappel\n\nTâche :\nancienne note", "fais le devis")
        val (_, shown) = assertNotNullPair(AgentBrief.splitComposed(composed))
        assertEquals("fais le devis", shown)
    }

    // STOP critic R1 N5: 2.0.0-beta2 saved these exact bytes (curly ’) in front of composed briefs; a copy edit here would
    // stop old chats from splitting. Pinned byte for byte.
    @Test fun theConnectorsHeaderKeepsTheBeta2Bytes() {
        assertEquals("Connecteurs d\u2019Outlaw :", com.jarves.mh.outlaw.connect.AgentConnectBrief.HEADER)
    }

    private fun <A, B> assertNotNullPair(p: Pair<A, B>?): Pair<A, B> { assertNotNull(p); return p!! }
}
