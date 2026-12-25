package com.jarves.mh.ui

import com.jarves.mh.ui.motion.ChatEdgeToEdge
import com.jarves.mh.ui.obsidian.McpPill
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta3 chantier 1 (Guest 2026-10-24 15:54 PDT): « Revenir en bas » band, MCP smart pill; the header, since 2.2: opaque (Guest 2026-10-25 « Opaque »). Pure. */
class Beta3UiTest {
    /**
     * OWNER SPEC CHANGE, not a loosened test: Guest replaced his beta3 header spec (88 % behind the pills, then a 32 dp fade)
     * on 2026-10-25 22:49Z with « Opaque » (like ChatGPT): the bar is the page colour, whole, with no fade below it, and its
     * pills never frost the Fil scrolling under it.
     */
    @Test fun headerBar_isOpaque_withNoFadeBelow_andItsPillsDoNotFrostTheFil() {
        assertEquals(1f, ChatEdgeToEdge.HEADER_SCRIM_ALPHA, 0f)
        assertEquals("no fade below the bar", 0.dp, ChatEdgeToEdge.HEADER_SCRIM)
        // The drawn bar itself (the page colour in the gaps between the pills, the hairline only when scrolled) is checked
        // on pixels in FinesseV22ProR3Test.theTopBarIsOpaque_*.
        assertFalse("the bar's pills draw their fill; no blurred list text inside them", ChatEdgeToEdge.HEADER_FROSTS)
        assertEquals("the edge is the whole chrome hairline, shown only when scrolled", 1f, chatHeaderEdgeAlpha(scrolledUnder = true), 0f)
        assertEquals(0f, chatHeaderEdgeAlpha(scrolledUnder = false), 0f)
    }

    @Test fun scrollPill_sits12dpAboveTheFooter_andItsBandIsFadedOut() {
        assertEquals(12.dp, ChatEdgeToEdge.SCROLL_PILL_GAP)
        assertEquals(ChatEdgeToEdge.SCROLL_PILL_HEIGHT + 12.dp, ChatEdgeToEdge.SCROLL_PILL_BAND)
        assertEquals("composer alone: the beta2 15 %", 0.15f, ChatEdgeToEdge.edgeAlpha(0f), 1e-6f)
        assertEquals("pill shown: nothing readable under it", 0f, ChatEdgeToEdge.edgeAlpha(1f), 1e-6f)
    }

    @Test fun agyCallMcpTool_becomesServerFileAndSummary_evenWhenTheJsonWasCut() {
        val detail = """{"ServerName":"outlaw_config","ToolName":"write_file","Arguments":"{\"path\":\"/workspace/outlaw-web/.outlaw-harness/live/theme.json\",\"content\":\"{\\\"accent\\\":\\\"#10B9"""
        val p = McpPill.parse("Call mcp tool", detail)!!
        assertEquals("Outlaw Studio", p.serverLabel)
        assertTrue(p.isOutlawStudio)
        assertEquals("theme.json (write file)", p.target)
        assertFalse("never a raw path", "/workspace" in p.target || "/root" in p.target)
    }

    @Test fun claudeMcpName_andOtherServers_areGeneric() {
        val p = McpPill.parse("mcp__rea__inspect_android_package", """{"apk":"x","file_path":"/root/build/app-debug.apk"}""")!!
        assertEquals("Rea", p.serverLabel)
        assertEquals("app-debug.apk (inspect android package)", p.target)
        assertFalse(p.isOutlawStudio)
        assertEquals("Outlaw Studio", McpPill.label("outlaw-config"))
        assertEquals("My server", McpPill.label("my_server"))
    }

    @Test fun notAnMcpCall_keepsTheNormalCard() {
        assertNull(McpPill.parse("Bash", """{"CommandLine":"ls"}"""))
        assertNull(McpPill.parse("Edit", "app/page.tsx"))
        assertNull("no server named: not guessed", McpPill.parse("Call mcp tool", "{}"))
    }
}
