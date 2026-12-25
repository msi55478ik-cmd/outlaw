package com.jarves.mh.ui.connect

/**
 * v22-mcp (root decision 2): where the one Connecteurs entry lives. Guest chose the drawer (12:55: « dans le menu »);
 * Réglages keeps no Connecteurs/MCP row. This is the only switch. Exactly one of the two places shows the row (UxV1VisibilityTest).
 */
object ConnectorsEntry {
    enum class Place { SETTINGS, DRAWER }

    val PLACE: Place = Place.DRAWER

    val inSettings: Boolean get() = PLACE == Place.SETTINGS
    val inDrawer: Boolean get() = PLACE == Place.DRAWER

    /** What the page's back link names: the page it really goes back to. */
    enum class BackTo { SETTINGS, CHAT, AGENT }

    /**
     * v22-mcp R2: opened straight from its one entry (the drawer, or a chat card, both over the chat), back pops to the chat,
     * so the link reads « Discussion », never « Réglages ». Only a page reached inside Réglages goes back to Réglages.
     */
    fun backTo(openedDirect: Boolean, fromAgent: Boolean = false): BackTo = when {
        !openedDirect -> BackTo.SETTINGS
        // v22-mcp R4 (critic R3 S-1): opened from an agent's page (« Boîte mail »), back pops to that page.
        fromAgent -> BackTo.AGENT
        else -> BackTo.CHAT
    }

    /** Longest agent name the back link carries whole (in characters as read); a longer one is shortened with « … ». */
    const val AGENT_BACK_MAX = 18

    /**
     * The back link to an agent's page: that page's title (the agent's name), [fallback] (« Agents ») only when there is
     * no name. F2 (critic R4 N-6): a long name is shortened with « … » rather than replaced, cut between whole
     * characters (an emoji or an accented letter is never split).
     */
    fun agentBackLabel(name: String?, fallback: String): String {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return fallback
        val chars = java.text.BreakIterator.getCharacterInstance().apply { setText(n) }
        val ends = generateSequence { chars.next().takeIf { it != java.text.BreakIterator.DONE } }.take(AGENT_BACK_MAX + 1).toList()
        if (ends.size <= AGENT_BACK_MAX) return n
        // AGENT_BACK_MAX - 1 whole characters, then « … »: the label stays AGENT_BACK_MAX characters long.
        return n.substring(0, ends[AGENT_BACK_MAX - 2]).trimEnd() + "…"
    }
}
