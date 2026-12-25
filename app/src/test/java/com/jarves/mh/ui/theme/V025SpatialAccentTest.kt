package com.jarves.mh.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.ios.IosColors
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import com.jarves.mh.ui.obsidian.OutlawLogoGeometry
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.5 (Guest, Nov 6 10:54 AM: « enlève l'émeraude comme le point on va prendre une sorte de couleur spatial »):
 * emerald is no longer the action colour. The one action colour is a « spatial » accent from a cited real palette,
 * three candidates A / B / C, one token set each, switched by ONE line (Spatial.current; C, Guest's pick). Every role
 * emerald held as the action / brand colour takes it: buttons, send disc, accent text, needs-you dot, switches, the
 * person's bubble, the logo dot. Diff « + » and success keep their green (a state, not the brand).
 */
class V025SpatialAccentTest {
    @After fun back() { Spatial.current = SpatialAccents.C }

    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance().toDouble(), b.luminance().toDouble()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun isEmerald(c: Color): Boolean {
        val mx = maxOf(c.red, c.green, c.blue); val mn = minOf(c.red, c.green, c.blue); val d = mx - mn
        if (mx == 0f || d / mx <= 0.25f) return false
        val h = when (mx) { c.red -> 60f * (((c.green - c.blue) / d) % 6f); c.green -> 60f * ((c.blue - c.red) / d + 2f); else -> 60f * ((c.red - c.green) / d + 4f) }
        return (if (h < 0) h + 360f else h) in 135f..175f
    }

    /** Guest picked C « Bleu NASA » (Nov 6 11:32 AM, « C »): #0B3D91 in Light, a lighter NASA tint in Dark. */
    @Test fun guestsPickCNasaBlueIsTheDefaultAndOneLineSwitchesIt() {
        assertEquals(SpatialAccents.C, Spatial.current)
        assertEquals(listOf("A", "B", "C"), SpatialAccents.ALL.map { it.key })
        assertEquals(Color(0xFF0B3D91), GraphiteLight.primary)
        assertEquals(Color(0xFF0B3D91), GraphiteLight.composerDisc())
        assertEquals(SpatialAccents.C.darkAction, GraphiteDark.primary)
        // Dark: NASA blue is 2:1 on the dark page; its tint comes from NASA's own palette and passes AA there.
        assertEquals(Color(0xFF8BA6CA), GraphiteDark.primary)
        assertTrue(ratio(GraphiteDark.primary, GraphiteDark.background) >= 4.5)
        assertTrue("C cites NASA's palette", SpatialAccents.C.source.contains("NASA Web Design System"))
        Spatial.current = SpatialAccents.B
        assertEquals(SpatialAccents.B.lightAction, GraphiteLight.primary)
        assertEquals(SpatialAccents.B.darkAction, GraphiteDark.send)
        assertEquals(SpatialAccents.B.lightDisc, GraphiteLight.composerDisc())
    }

    @Test fun noEmeraldIsLeftInTheActionRoles() {
        for (s in SpatialAccents.ALL) {
            Spatial.current = s
            for (p in listOf(GraphiteLight, GraphiteDark)) {
                val roles = listOf(p.primary, p.send, p.accent, p.accentText, p.accentContainer, p.needsYouDot, p.composerDisc(),
                    IosColors.switchOn(p), IosTileColors.blue(p.isDark), OutlawLogoGeometry.dot(p.isDark), OutlawLogoGeometry.busyFrom(p.isDark),
                    ObsidianFinesse.personBubbleInk(p.isDark).fill)
                roles.forEach { assertFalse("${s.key} ${if (p.isDark) "dark" else "light"} $it is emerald", isEmerald(it)) }
            }
        }
    }

    @Test fun everyCandidatePassesAA() {
        for (s in SpatialAccents.ALL) {
            assertTrue("${s.key} light action on white", ratio(s.lightAction, Color.White) >= 4.5)
            assertTrue("${s.key} light action on the grey surface", ratio(s.lightAction, GraphiteLight.surface) >= 4.0)
            assertTrue("${s.key} white label on the light action", ratio(Color.White, s.lightAction) >= 4.5)
            assertTrue("${s.key} white glyph on the light disc", ratio(Color.White, s.lightDisc) >= 4.5)
            assertTrue("${s.key} dark action on the dark page", ratio(s.darkAction, GraphiteDark.background) >= 4.5)
            assertTrue("${s.key} dark action on the dark surface", ratio(s.darkAction, GraphiteDark.surface) >= 4.5)
            assertTrue("${s.key} dark label on the dark action", ratio(s.darkOnAction, s.darkAction) >= 4.5)
            assertTrue("${s.key} glyph on the dark disc", ratio(s.darkOnAction, s.darkDisc) >= 4.5)
            assertTrue("${s.key} light bubble text", ratio(s.lightBubbleText, s.lightBubble) >= 4.5)
            assertTrue("${s.key} light bubble hour", ratio(s.lightBubbleMeta, s.lightBubble) >= 4.5)
            assertTrue("${s.key} dark bubble text", ratio(s.darkBubbleText, s.darkBubble) >= 4.5)
            assertTrue("${s.key} dark bubble hour", ratio(s.darkBubbleMeta, s.darkBubble) >= 4.5)
            assertTrue("${s.key} names its source", s.source.isNotBlank() && s.name.isNotBlank())
        }
    }

    @Test fun thePersonsBubbleTakesTheSpatialTint() {
        assertEquals(SpatialAccents.C.lightBubble, ObsidianFinesse.personBubbleInk(false).fill)
        assertEquals(SpatialAccents.C.darkBubble, ObsidianFinesse.personBubbleInk(true).fill)
        assertEquals(SpatialAccents.C.lightBubbleText, ObsidianFinesse.personBubbleInk(false).text)
    }

    @Test fun diffAddAndSuccessKeepTheirGreen() {
        assertEquals(Color(0xFF047857), GraphiteLight.diffAddText)
        assertEquals(Color(0xFF10B981), GraphiteDark.diffAddText)
        assertEquals(Color(0xFF047857), GraphiteLight.success)
    }

    @Test fun noEmeraldHexIsLeftOutsideTheStateRoles() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val banned = Regex("(?i)0xFF(059669|34D399|065F46|A7F3D0|D1FAE5|064E3B|ECFDF5|E3F4EC)")
        val hits = src.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l -> if (banned.containsMatchIn(l)) "${f.name}:${i + 1}: ${l.trim()}" else null }
        }.toList()
        assertTrue(hits.joinToString("\n"), hits.isEmpty())
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val icons = listOf("drawable/ic_launcher_foreground.xml", "drawable/logo_outlaw.xml").map { File(res, it).readText() }
        icons.forEach { assertFalse("the launcher / logo dot is no longer emerald", Regex("(?i)#(FF)?(10B981|059669|047857)").containsMatchIn(it)) }
        icons.forEach { assertTrue("the launcher / logo dot is C's Dark tint (dark plate)", it.contains("#FF8BA6CA")) }
    }
}
