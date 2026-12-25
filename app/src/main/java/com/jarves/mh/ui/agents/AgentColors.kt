package com.jarves.mh.ui.agents

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent

/**
 * 2.2 (Guest 2026-10-26 09:55Z / 09:57Z, dots: Todd green, Jojo pink, Alfred yellow, Puck teal): in an agent's chat the
 * person's bubbles take the agent's own colour — its mascot's clay, its tint, or its avatar's colour — and the agent's
 * bubbles stay neutral grey. The main chat keeps its neutral bubble (the design bible); only agent chats are coloured.
 */
object AgentColors {
    // Each bubble colour is deep enough for white text at 4.5:1 (WCAG AA): white text always (merge rule 11:12Z). Amber and
    // Opal's yellow become a deep orange (#B45309, hue kept) — never the darkened mustard Guest rejected (« bulles jaunes »).
    /** The agent's colour: its avatar colour, its tint, its mascot's clay, else its hue. */
    fun of(agent: PersonalAgent): Color {
        agent.faceLook?.let { return it.color.bubble() }
        agent.tint?.let { t -> AgentHue.entries.firstOrNull { it.name == t } }?.let { return it.bubble() }
        AgentMascot.of(agent.mascot)?.let { return it.bubble() }
        return (AgentHue.entries.firstOrNull { it.name == agent.hue } ?: AgentHue.INDIGO).bubble()
    }

    /** Text on [fill]: white unless the fill is light (then near-black), so a yellow bubble stays readable. */
    fun onColor(fill: Color): Color = if (contrast(fill, Color.White) >= contrast(fill, Ink)) Color.White else Ink

    private val Ink = Color(0xFF15151A)

    /** Contrast ratio (WCAG) between two colours. */
    fun contrast(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return if (la > lb) la / lb else lb / la
    }

    /** The agent's grey bubble (iMessage received): light grey on light, dark grey on dark. */
    fun agentBubble(dark: Boolean): Color = if (dark) Color(0xFF26262B) else Color(0xFFE9E9EB)

    /** A hue's swatch colour in the avatar editor (the avatar's own clay colour: amber stays amber). */
    fun hue(h: AgentHue): Color = if (h == AgentHue.AMBER) Color(0xFFF2B53A) else h.bubble()

    /** The deep orange that stands in for every yellow on a bubble (white text 5.0:1). */
    val DeepOrange = Color(0xFFB45309)

    // beta-3 merge: every bubble colour takes white text at ≥ 4.8:1, the shared bubble path's bar since 2.2.0-beta2
    // (critic R4 N2), so the path leaves them as they are. Emerald, coral and pink were 4.70–4.72: each is darkened in
    // OKLab lightness only (hue kept) to 4.83 / 4.88 / 4.84 (#23844A → #208248, #D13F2F → #CE3C2C, #C83D82 → #C63B80).
    private fun AgentHue.bubble(): Color = when (this) {
        AgentHue.INDIGO -> Color(0xFF5B5BD6)
        AgentHue.BLUE -> Color(0xFF1E6AE0)
        AgentHue.TEAL -> Color(0xFF0F7F7C)
        AgentHue.EMERALD -> Color(0xFF208248)
        AgentHue.AMBER -> DeepOrange
        AgentHue.CORAL -> Color(0xFFCE3C2C)
        AgentHue.PINK -> Color(0xFFC63B80)
        AgentHue.GRAPHITE -> Color(0xFF5E6066)
        AgentHue.VIOLET -> Color(0xFF7C3AED)
        AgentHue.SKY -> Color(0xFF0369A1)
    }

    private fun AgentMascot.bubble(): Color = when (this) {
        AgentMascot.JULES, AgentMascot.STITCH -> Color(0xFF1E6AE0)
        AgentMascot.MARINER -> Color(0xFFCE3C2C)
        AgentMascot.ASTRA, AgentMascot.WHISK -> Color(0xFF208248)
        AgentMascot.OPAL -> DeepOrange
    }
}
