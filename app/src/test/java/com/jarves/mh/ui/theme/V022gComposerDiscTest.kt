package com.jarves.mh.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OUTLAW 0.2.2 integration (root, Nov 4, on builder #6's sheets): in the light chat the round send / voice / call disc
 * read as a BLACK disc (#065F46 at 36 dp). Grok / ChatGPT: the disc is visibly emerald, in light and dark, everywhere the
 * composer appears.
 */
class V022gComposerDiscTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test fun theLightDiscReadsEmeraldNotBlack() {
        val d = GraphiteLight.composerDisc()
        // 0.2.5: visibly the spatial accent, never a near-black disc. Guest chose C, the NASA blue #0B3D91, for the send disc
        // (6 nov. 11:32, commit 5e3c2356): a deep blue (luminance ≈ 0.055), so « not black » is now « clearly blue, above black ».
        assertTrue("visibly spatial: $d", d.blue > d.red + 0.2f && d.blue > d.green + 0.2f)
        assertTrue("not a near-black disc (luminance ${d.luminance()})", d.luminance() > 0.04f)
        assertTrue("the white glyph keeps 3:1 on it (WCAG 1.4.11)", contrast(GraphiteLight.onSend, d) >= 3f)
    }

    @Test fun theDarkDiscIsTheDarkEmerald() {
        val d = GraphiteDark.composerDisc()
        assertEquals(GraphiteDark.send, d)
        assertTrue("its glyph keeps 3:1", contrast(GraphiteDark.onSend, d) >= 3f)
    }

    @Test fun anotherPaletteKeepsItsOwnSend() {
        assertEquals(ChaudLight.send, ChaudLight.composerDisc())
    }

    @Test fun everyRoundComposerDiscUsesIt() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui")
        for (path in listOf("ChatScreen.kt", "voice/VoiceCall020.kt", "myagents/MyAgentsScreen.kt", "glass/GlassSettingsContent.kt", "v021/turn/SubAgents.kt")) {
            assertTrue("$path draws its round send / call disc with composerDisc()", "composerDisc()" in root.resolve(path).readText())
        }
    }
}
