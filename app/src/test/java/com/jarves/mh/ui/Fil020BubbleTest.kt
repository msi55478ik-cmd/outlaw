package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.design.ChatDensity
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OUTLAW 0.2.0 F1 « fil plus doux » (Dot / Muse refs, agent side only — Guest 11:55): in an agent's chat the bubbles are
 * rounder (24 dp), breathe a little more (10 × 14 dp) and the agent's own bubble is a flat soft grey (#F3F3F3 / #262628).
 * The main and code chats keep their 20 dp bubbles; the 92 % width cap and the 4/12 dp gaps (FinesseV22Beta2Test) stay.
 */
class Fil020BubbleTest {
    private fun code(path: String): String {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        return File(main, "java/com/jarves/mh/$path").readText()
    }
    private fun ratio(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return (maxOf(la, lb) / minOf(la, lb)).toDouble()
    }

    @Test fun agentChatTokens() {
        assertEquals(24.dp, ObsidianFinesse.agentChatBubbleRadius)
        assertEquals(20.dp, ObsidianFinesse.bubbleRadius)
        assertEquals(14.dp, ChatDensity.agentBubblePadH)
        assertEquals(10.dp, ChatDensity.agentBubblePadV)
        assertEquals(Color(0xFFF3F3F3), ObsidianFinesse.AGENT_BUBBLE_LIGHT)
        assertEquals(Color(0xFF303030), ObsidianFinesse.AGENT_BUBBLE_DARK) // 0.2.0 G1 (Muse dark): #303030 on the black agent page
        assertEquals(0.92f, ObsidianFinesse.agentBubbleMaxFraction)
    }

    @Test fun agentBubbleTextIsAAOnItsFill() {
        // The agent's text and its hour on the soft grey, light and dark palettes of the app.
        val light = com.jarves.mh.ui.theme.GraphiteLight
        // 0.2.0 G1: an agent's chat in dark reads its own palette (black page, #9A9AA3 secondary text).
        val dark = com.jarves.mh.ui.theme.AgentDark.colors(com.jarves.mh.ui.theme.GraphiteDark)
        assertTrue(ratio(light.textPrimary, ObsidianFinesse.AGENT_BUBBLE_LIGHT) >= 4.5)
        assertTrue(ratio(light.textSecondary, ObsidianFinesse.AGENT_BUBBLE_LIGHT) >= 4.5)
        assertTrue(ratio(dark.textPrimary, ObsidianFinesse.AGENT_BUBBLE_DARK) >= 4.5)
        assertTrue(ratio(dark.textSecondary, ObsidianFinesse.AGENT_BUBBLE_DARK) >= 4.5)
    }

    @Test fun onlyTheAgentChatTakesTheRounderBubble() {
        val src = code("ui/ChatScreen.kt")
        val agentBody = src.substringAfter("if (chatAgent != null) {\n                // 2.2.0-beta2 (Guest 2026-10-26 09:47Z, Espresso").substringBefore("} else {")
        assertTrue("agent answer bubble 24 dp", agentBody.contains("agentChatBubbleRadius") && agentBody.contains("agentBubblePadV"))
        val user = src.substringAfter("private fun UserMessage(").substringBefore("\nprivate fun ")
        assertTrue("person's bubble: 24 dp only in an agent's chat", user.contains("if (agentFill != null) com.jarves.mh.ui.obsidian.ObsidianFinesse.agentChatBubbleRadius else com.jarves.mh.ui.obsidian.ObsidianFinesse.bubbleRadius"))
        val typing = src.substringAfter("if (indicator == ChatPolish.LiveIndicator.TYPING && listAgent) {").substringBefore("} else if (indicator == ChatPolish.LiveIndicator.TYPING)")
        assertTrue("typing dots in the same soft grey bubble", typing.contains("agentChatBubbleRadius") && typing.contains("agentBubbleFill()"))
    }
}
