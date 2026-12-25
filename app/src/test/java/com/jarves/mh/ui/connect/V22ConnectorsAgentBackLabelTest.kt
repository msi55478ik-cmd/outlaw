package com.jarves.mh.ui.connect

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * v22-mcp R4 (critic R3 S-1): Connecteurs opened from an agent's page goes back to that page, so its back link names that
 * page (the agent's name, the page's title), never « Discussion ». No name reads « Agents »; F2 (critic R4 N-6): a name
 * too long for the back link is shortened with « … » instead of falling back to « Agents ».
 */
class V22ConnectorsAgentBackLabelTest {
    @Test fun theBackTargetFollowsWhereConnecteursWasOpened() {
        assertEquals(ConnectorsEntry.BackTo.CHAT, ConnectorsEntry.backTo(openedDirect = true))
        assertEquals(ConnectorsEntry.BackTo.SETTINGS, ConnectorsEntry.backTo(openedDirect = false))
        assertEquals(ConnectorsEntry.BackTo.AGENT, ConnectorsEntry.backTo(openedDirect = true, fromAgent = true))
        // reached inside Réglages, back is Réglages' list whatever opened Réglages
        assertEquals(ConnectorsEntry.BackTo.SETTINGS, ConnectorsEntry.backTo(openedDirect = false, fromAgent = true))
    }

    @Test fun theAgentBackLabelIsTheAgentsNameOrAgents() {
        assertEquals("Léa", ConnectorsEntry.agentBackLabel("Léa", "Agents"))
        assertEquals("Léa", ConnectorsEntry.agentBackLabel("  Léa ", "Agents"))
        assertEquals("Agents", ConnectorsEntry.agentBackLabel("", "Agents"))
        assertEquals("Agents", ConnectorsEntry.agentBackLabel(null, "Agents"))
        assertEquals("Agents", ConnectorsEntry.agentBackLabel("  ", "Agents"))
        assertEquals("x".repeat(ConnectorsEntry.AGENT_BACK_MAX), ConnectorsEntry.agentBackLabel("x".repeat(ConnectorsEntry.AGENT_BACK_MAX), "Agents"))
        assertEquals("x".repeat(ConnectorsEntry.AGENT_BACK_MAX - 1) + "…", ConnectorsEntry.agentBackLabel("x".repeat(ConnectorsEntry.AGENT_BACK_MAX + 1), "Agents"))
    }

    @Test fun aLongNameIsShortenedBetweenWholeCharacters() {
        assertEquals("Assistante de rec…", ConnectorsEntry.agentBackLabel("Assistante de recherche juridique", "Agents"))
        // a space before the cut is not kept before « … »
        assertEquals("Assistante de…", ConnectorsEntry.agentBackLabel("Assistante de      recherche", "Agents"))
        // 20 emoji: 17 whole ones, then « … » (no half surrogate pair)
        val label = ConnectorsEntry.agentBackLabel("🎨".repeat(20), "Agents")
        assertEquals("🎨".repeat(ConnectorsEntry.AGENT_BACK_MAX - 1) + "…", label)
        assertEquals("Agents", ConnectorsEntry.agentBackLabel("   ", "Agents"))
    }
}
