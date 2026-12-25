package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.PersonalAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** v21 — hf2 critic S3: the brief an unacknowledged recovered turn is resent with (the bubble is read off the main thread). */
class V21RecoveredWrapTest {
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", glyph = AgentGlyph.BOT.name, hue = AgentHue.INDIGO.name)
    private val wrap = AgentBrief.wrap(jules, "m")

    @Test fun theSavedBubblesBriefGoesBack_whenItIsTheSameText() {
        val bubble = ChatMessage(fromUser = true, text = "salut", brief = wrap)
        assertEquals(wrap to "salut", VmRunHost.recoveredWrapOf("salut", bubble))
        assertEquals("another text: no brief borrowed", null to "autre", VmRunHost.recoveredWrapOf("autre", bubble))
    }

    @Test fun aBeta2ComposedPromptIsSplit_andAPlainOneHasNoBrief() {
        val (w, shown) = VmRunHost.recoveredWrapOf(AgentBrief.compose(jules, "m", "salut"), null)
        assertEquals("salut", shown)
        assertEquals(AgentBrief.compose(jules, "m", "salut"), w!!.around(shown))
        assertEquals(null to "Ajoute le panier", VmRunHost.recoveredWrapOf("Ajoute le panier", null))
    }

    @Test fun lastTypedSkipsAnswersAndAutomaticTurns() {
        val typed = ChatMessage(fromUser = true, text = "salut", brief = wrap)
        val list = listOf(typed, ChatMessage(fromUser = true, text = "reprise", auto = true), ChatMessage(fromUser = false, text = "ok"))
        assertEquals(typed.id, VmRunHost.lastTyped(list)?.id)
        assertNull(VmRunHost.lastTyped(emptyList()))
    }
}
