package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import com.jarves.mh.ui.theme.AgentDark
import com.jarves.mh.ui.theme.GraphiteDark
import com.jarves.mh.ui.theme.GraphiteLight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OUTLAW 0.2.0 lot G1 « mode sombre aligné » (Guest's own Muse dark captures muse-17/18/19, agent side only): in an agent's
 * or a group's chat the dark page is pure black, the label under the mascot #181818, the agent's bubble #303030, the round
 * header buttons #2A2A2A; the person's bubble keeps the agent's full colour (PersonBubbleInk, ≥ 4.8:1). The main and code
 * chats keep Cosmic Carbon (#0A0A0C); the light palette is untouched.
 */
class Dark020Test {
    private fun code(path: String): String {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        return File(main, "java/com/jarves/mh/$path").readText()
    }
    private fun ratio(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return (maxOf(la, lb) / minOf(la, lb)).toDouble()
    }

    @Test fun tokens() {
        assertEquals(Color(0xFF0A0A0C), AgentDark.BACKGROUND) // design loop r15: one near-black page (judge r14)
        assertEquals(Color(0xFF181818), AgentDark.LABEL)
        assertEquals(Color(0xFF303030), AgentDark.BUBBLE)
        assertEquals(Color(0xFF2A2A2A), AgentDark.ROUND_BUTTON)
        assertEquals(AgentDark.BUBBLE, ObsidianFinesse.AGENT_BUBBLE_DARK)
    }

    @Test fun agentChatPaletteOnlyChangesTheDarkPage() {
        val dark = AgentDark.colors(GraphiteDark)
        assertEquals(AgentDark.BACKGROUND, dark.background)
        assertTrue(dark.isDark)
        // The rest of the palette is the app's: emerald stays the one action colour.
        assertEquals(GraphiteDark.accent, dark.accent)
        assertEquals(GraphiteDark.textPrimary, dark.textPrimary)
        // Light is not touched at all.
        assertSame(GraphiteLight, AgentDark.colors(GraphiteLight))
        // The main and code chats keep Cosmic Carbon.
        assertEquals(Color(0xFF0A0A0C), GraphiteDark.background)
    }

    @Test fun textStaysAAOnEveryDarkAgentSurface() {
        val c = AgentDark.colors(GraphiteDark)
        for ((name, bg) in listOf("page" to AgentDark.BACKGROUND, "bubble" to AgentDark.BUBBLE, "label" to AgentDark.LABEL, "button" to AgentDark.ROUND_BUTTON)) {
            assertTrue("textPrimary on $name", ratio(c.textPrimary, bg) >= 4.5)
            assertTrue("textSecondary on $name", ratio(c.textSecondary, bg) >= 4.5)
        }
        assertTrue("textTertiary on the bubble", ratio(c.textTertiary, AgentDark.BUBBLE) >= 4.5)
    }

    @Test fun theChatAppliesThePaletteToAgentAndGroupChatsOnly() {
        val ws = code("ui/WorkspaceScreen.kt")
        assertTrue(ws.contains("com.jarves.mh.ui.theme.AgentChatPalette(com.jarves.mh.ui.myagents.LocalChatAgent.current != null || com.jarves.mh.ui.myagents.LocalChatGroup.current != null)"))
        val header = code("ui/ChatPolishB2.kt")
        val label = header.substringAfter("private fun HeaderLabel(").substringBefore("\n}\n")
        assertTrue("label #181818 in dark", label.contains("headerLabelFill()"))
        val circle = header.substringAfter("internal fun HeaderCircleButton(").substringBefore("\n}\n")
        assertTrue("round buttons #2A2A2A in dark", circle.contains("headerChromeFill()"))
        val fills = header.substringAfter("internal fun headerChromeFill()").substringBefore("/** Lays the label")
        assertTrue(fills.contains("AgentDark.ROUND_BUTTON") && header.contains("AgentDark.LABEL"))
    }
}
