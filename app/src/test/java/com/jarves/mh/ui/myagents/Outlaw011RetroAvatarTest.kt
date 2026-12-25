package com.jarves.mh.ui.myagents

import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Outlaw 0.1.1 (Guest's Stitch review: « donner un vrai avatar 3D à Rétro-ingénierie, fini le rond gris 01 10 »): the
 * ready-made Rétro-ingénierie agent is drawn as a 3D character like the six others; a look the person picked still wins.
 * RED on fee097c7 (no mascot: the glyph disc).
 */
class Outlaw011RetroAvatarTest {
    private val retro = PersonalAgent(id = "r", name = "Rétro-ingénierie", role = "Analyse", glyph = "BINARY", hue = "GRAPHITE", brain = "retro-ingenierie-autorisee")

    @Test fun retroIsA3dCharacter() {
        // 0.2.0 audit A2 (one shape per agent, Todd's rule): still a character, no longer Astra's pill — its own diamond.
        val look = AgentLook.of(retro)
        assertEquals(true, look.retro)
        assertNull(look.mascot)
        assertEquals(AgentHue.GRAPHITE, look.tint)
    }

    @Test fun aLookThePersonPickedWins_andOtherAgentsAreUntouched() {
        assertEquals(AgentMascot.WHISK, AgentLook.of(retro.copy(mascot = "WHISK")).mascot)
        assertNull(AgentLook.of(retro.copy(brain = null)).mascot)
    }
}
