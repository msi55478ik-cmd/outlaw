package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.jarves.mh.outlaw.agents.AgentFace
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.FaceExpression
import com.jarves.mh.outlaw.agents.FaceShape
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.agents.AgentColors
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Outlaw 0.1.2 (Guest 2026-11-01 07:37 PT, after 0.1.1 final: « quand j'écris à un agent la bulle doit être à sa couleur »;
 * his refs: ChatGPT « Puck » teal, « Espresso » coral). In a named agent's chat the person's bubble is that agent's own
 * colour, solid, with white or near-black text — whichever passes AA (a colour where neither does is darkened for the
 * bubble only). No agent (main chat, code chat, a group): the pale emerald of 0.1.1 final. RED on aea81288: there was one
 * emerald bubble for every chat and no [ObsidianFinesse.personBubbleInk].
 */
class Outlaw012AgentBubbleColourTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun code(p: String) = File(main, "java/com/jarves/mh/$p").readText()

    private val ink = Color(0xFF15151A)
    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f; val lb = b.luminance() + 0.05f
        return if (la > lb) la / lb else lb / la
    }
    private fun hex(c: Color) = "#%08X".format(c.toArgb())

    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)
    private val todd = PersonalAgent(id = "a5", name = "Todd", role = "Agenda", face = AgentFace(FaceShape.CLOUD, FaceExpression.HAPPY, AgentHue.EMERALD).encode())
    private val mariner = PersonalAgent(id = "a3", name = "Marin", role = "Tests", mascot = AgentMascot.MARINER.name)

    /** Every colour an agent can carry: each hue (as a face, as a tint, as a bare hue) and each mascot. */
    private val palette: List<Pair<String, Color>> =
        AgentHue.entries.flatMap { h ->
            listOf(
                "face $h" to AgentColors.of(PersonalAgent(id = "f$h", name = "F", role = "r", face = AgentFace(color = h).encode())),
                "tint $h" to AgentColors.of(PersonalAgent(id = "t$h", name = "T", role = "r", tint = h.name)),
                "hue $h" to AgentColors.of(PersonalAgent(id = "h$h", name = "H", role = "r", hue = h.name)),
            )
        } + AgentMascot.entries.map { m -> "mascot $m" to AgentColors.of(PersonalAgent(id = "m$m", name = "M", role = "r", mascot = m.name)) }

    @Test fun twoAgents_theBubbleIsEachAgentsOwnColour() {
        for (dark in listOf(false, true)) {
            val j = ObsidianFinesse.personBubbleInk(AgentColors.of(jules), dark)
            val t = ObsidianFinesse.personBubbleInk(AgentColors.of(todd), dark)
            val m = ObsidianFinesse.personBubbleInk(AgentColors.of(mariner), dark)
            assertEquals("Jules (dark $dark): his blue, solid", AgentColors.of(jules), j.fill)
            assertEquals("Todd (dark $dark): his green, solid", AgentColors.of(todd), t.fill)
            assertEquals("Marin (dark $dark): his coral, solid", AgentColors.of(mariner), m.fill)
            assertEquals(Color(0xFF1E6AE0), j.fill)
            assertEquals(Color(0xFF208248), t.fill)
            assertNotEquals(j.fill, t.fill)
            listOf(j, t, m).forEach {
                assertNotEquals("not the no-agent emerald", ObsidianFinesse.PERSON_BUBBLE_LIGHT, it.fill)
                assertNotEquals("not the no-agent emerald", ObsidianFinesse.PERSON_BUBBLE_DARK, it.fill)
            }
        }
    }

    @Test fun everyPaletteColour_lightAndDark_passesAA() {
        for (dark in listOf(false, true)) for ((name, base) in palette) {
            val b = ObsidianFinesse.personBubbleInk(base, dark)
            assertTrue("$name: the text is white or near-black, not ${hex(b.text)}", b.text == Color.White || b.text == ink)
            assertTrue("$name (dark $dark): text ${contrast(b.text, b.fill)} on ${hex(b.fill)}", contrast(b.text, b.fill) >= 4.5f)
            val meta = b.meta.compositeOver(b.fill)
            assertTrue("$name (dark $dark): hour ${contrast(meta, b.fill)} on ${hex(b.fill)}", contrast(meta, b.fill) >= 4.5f)
            assertEquals("$name: the palette needs no darkening (it is the agent's colour)", base, b.fill)
        }
    }

    @Test fun aColourNeitherInkReads_isDarkenedForTheBubbleOnly_hueKept() {
        // #7A7A7A-like mid tones read at ~4.2:1 with white AND with near-black: the bubble is darkened, the text white.
        for (base in listOf(Color(0xFF7A7A7A), Color(0xFF3F8FCF), Color(0xFFCF6F3F))) {
            val b = ObsidianFinesse.personBubbleInk(base, dark = false)
            assertTrue("${hex(base)} → ${hex(b.fill)}: ${contrast(b.text, b.fill)}", contrast(b.text, b.fill) >= 4.5f)
            assertTrue("hour too", contrast(b.meta.compositeOver(b.fill), b.fill) >= 4.5f)
            assertTrue("white or near-black", b.text == Color.White || b.text == ink)
        }
        // A light colour (the amber clay, the dark accent) keeps its colour and takes near-black text.
        for (light in listOf(Color(0xFFF2B53A), Color(0xFF48AAFF))) {
            val b = ObsidianFinesse.personBubbleInk(light, dark = true)
            assertEquals(light, b.fill)
            assertEquals(ink, b.text)
        }
    }

    @Test fun noAgent_theEmeraldOf011Final() {
        val l = ObsidianFinesse.personBubbleInk(null, dark = false)
        val d = ObsidianFinesse.personBubbleInk(null, dark = true)
        assertEquals(ObsidianFinesse.PERSON_BUBBLE_LIGHT, l.fill)
        assertEquals(com.jarves.mh.ui.theme.SpatialAccents.C.lightBubbleText, l.text)
        assertEquals(ObsidianFinesse.PERSON_BUBBLE_DARK, d.fill)
        assertEquals(com.jarves.mh.ui.theme.SpatialAccents.C.darkBubbleText, d.text)
        assertTrue(contrast(l.meta.compositeOver(l.fill), l.fill) >= 4.5f && contrast(d.meta.compositeOver(d.fill), d.fill) >= 4.5f)
    }

    @Test fun theChatTakesTheChatsAgent_groupsHaveNone() {
        val user = code("ui/ChatScreen.kt").substringAfter("private fun UserMessage(").substringBefore("\nprivate fun ")
        assertTrue("the bubble reads the chat's agent", user.contains("personBubbleInk(chatAgent?.let { com.jarves.mh.ui.agents.AgentColors.of(it) }"))
        assertTrue("fill, text and hour from the one ink", user.contains("color = ink.fill") && user.contains("ink.text") && user.contains("ink.meta"))
        // A group chat provides no single agent (its members sign their answers): the person's bubble stays emerald.
        assertTrue(code("ui/PocketDevApp.kt").contains("if (p == null || ch == null || chatGroup != null) null"))
        val speaker = code("ui/ChatScreen.kt").substringAfter("private fun GroupSpeaker(").substringBefore("\n}\n")
        assertTrue("a member's agent is provided only around its own answer", speaker.contains("LocalChatAgent provides speaker"))
    }
}
