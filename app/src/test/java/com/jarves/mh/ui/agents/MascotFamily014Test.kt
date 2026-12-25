package com.jarves.mh.ui.agents

import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.FaceExpression
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs

/**
 * 0.1.4 (Guest 2026-11-01 10:59 « Change les design de nos mascottes … prends exemple sur les références », 12:35
 * « … vraiment commercial », 13:22 « Pourquoi tes mascottes brillent autant… Copie plutôt Grok Bot. Les mêmes. »): one
 * family drawn like Grok Bot — one flat shape in one solid colour per agent, two cream pill eyes; what it does shows in
 * the eyes (pills, looking aside, « ^^ », wide) and the motion; Dot's idle loop (6 s float ≈ 1.6 %, sway ± 0.045 rad),
 * a 30 fps cap and nothing moving under reduced motion.
 */
class MascotFamily014Test {
    private fun src(f: String) = File("src/main/java/com/jarves/mh/ui/agents/$f").readText()

    @Test fun everyMascotHasItsOwnShape() {
        val shapes = AgentMascot.entries.map { it.silhouette() }
        assertEquals("shapes $shapes", AgentMascot.entries.size, shapes.toSet().size)
        // Root 2026-11-01: a person's agent (Todd, a green cloud) must never share a built-in's shape — no built-in uses a
        // shape the face editor offers.
        val editor = com.jarves.mh.outlaw.agents.FaceShape.entries.map { it.name }.toSet() + setOf("CIRCLE", "SQUARE", "ROUNDED_SQUARE", "SQUIRCLE")
        assertTrue("built-ins outside the editor's shapes: $shapes", shapes.none { it.name in editor })
        // The two greens are told apart by their shape (a pill and a hexagon) and by their lightness.
        assertEquals(MascotSilhouette.STADIUM, AgentMascot.ASTRA.silhouette())
        assertEquals(MascotSilhouette.HEXAGON, AgentMascot.WHISK.silhouette())
        for (dark in listOf(false, true)) {
            val a = AgentMascot.ASTRA.flatColor(dark); val w = AgentMascot.WHISK.flatColor(dark)
            fun lum(c: androidx.compose.ui.graphics.Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
            assertTrue("greens apart (dark=$dark)", abs(lum(a) - lum(w)) > 0.15f)
        }
        assertEquals("one colour each", AgentMascot.entries.size, AgentMascot.entries.map { it.flatColor(false) }.toSet().size)
    }

    @Test fun fourStatesFourPairsOfEyes() {
        assertEquals(MascotEyes.PILLS, MascotMood.IDLE.eyes())
        assertEquals(MascotEyes.LOOK_ASIDE, MascotMood.WORKING.eyes())
        assertEquals(MascotEyes.ARCHES, MascotMood.DONE.eyes())
        assertEquals(MascotEyes.WIDE, MascotMood.NEEDS_YOU.eyes())
        assertEquals(4, listOf(MascotMood.IDLE, MascotMood.WORKING, MascotMood.DONE, MascotMood.NEEDS_YOU).map { it.eyes() }.toSet().size)
        assertEquals(MascotEyes.LOOK_ASIDE, AgentMotion.moodFor(AgentMotion.State.WORKING).eyes())
        assertEquals(MascotEyes.WIDE, AgentMotion.moodFor(AgentMotion.State.WAITING).eyes())
    }

    @Test fun everyFaceIsItsOwnPairOfEyes() {
        // The ten faces a person can choose stay ten different faces, in Grok's eyes-only style.
        assertEquals(FaceExpression.entries.size, FaceExpression.entries.map { eyeLookOf(it) }.toSet().size)
        assertEquals(MascotEyes.WIDE, eyeLookOf(FaceExpression.SURPRISED).eyes)
        // « ^^ » is « fini » for the whole family: no resting face wears both arches (gauntlet R1).
        assertTrue(FaceExpression.entries.none { eyeLookOf(it).eyes == MascotEyes.ARCHES })
    }

    @Test fun flatLikeGrokNoShine() {
        // No gradient, sheen, rim light, shadow, feet, laptop or accessory of their own: one fill and the eyes.
        listOf("FlatKit.kt", "Mascots.kt", "ClayShapes.kt", "FlatAvatar.kt", "MascotOutfit.kt").forEach { f ->
            val s = src(f)
            listOf("radialGradient", "linearGradient", "verticalGradient", "Brush.").forEach { assertTrue("$f: $it", !s.contains(it)) }
        }
        listOf("Mascots.kt", "ClayShapes.kt", "FlatAvatar.kt").forEach { f -> assertTrue("$f uses the flat figure", src(f).contains("drawFlatFigure(")) }
        assertTrue(!File("src/main/java/com/jarves/mh/ui/agents/PlushKit.kt").exists())
    }

    @Test fun idleLoopIsDots() {
        assertEquals(6_000f, MascotBrain.FLOAT_PERIOD_MS, 0f)
        assertEquals(0.016f, MascotBrain.FLOAT_SHARE, 0f)
        assertEquals(0.045 * 180 / PI, MascotBrain.SWAY_DEG.toDouble(), 0.01)
        val b = MascotBrain(AgentMascot.JULES, 11)
        val poses = (0..12_000L step 16L).map { b.tick(1_000L + it, MascotMood.IDLE, reduced = false) }
        assertTrue("floats up to ~1.6 %: ${poses.maxOf { it.lift }}", poses.maxOf { it.lift } in 0.012f..0.03f)
        assertTrue("sways ± 0.045 rad: ${poses.maxOf { abs(it.rot) }}", poses.maxOf { abs(it.rot) } in 2.0f..3.2f)
    }

    @Test fun waitingPulsesSlowly() {
        val b = MascotBrain(AgentMascot.OPAL, 5)
        val poses = (0..3_200L step 16L).map { b.tick(1_000L + it, MascotMood.NEEDS_YOU, reduced = false) }
        assertTrue("pulses: ${poses.maxOf { it.sx }}", poses.maxOf { it.sx } > 1.02f)
        assertTrue("eyes wide", poses.all { it.eyeScale > 1f })
    }

    @Test fun reducedMotionIsStaticForEveryMoodAndAgent() {
        AgentMascot.entries.forEach { k ->
            MascotMood.entries.forEach { m ->
                val b = MascotBrain(k, 3)
                val poses = (0..8_000L step 16L).map { b.tick(1_000L + it, m, reduced = true, blinkWhenReduced = false) }
                assertTrue("$k $m still", poses.all { it.sx == 1f && it.sy == 1f && it.rot == 0f && it.lift == 0f && it.eyeOpen == 1f })
                assertEquals("$k $m one pose", 1, poses.toSet().size)
            }
        }
    }

    @Test fun framesAreCappedAtThirtyASecond() {
        assertEquals(33L, MascotFrames.FRAME_MS)
        assertTrue(MascotFrames.due(last = -1L, now = 0L))
        assertTrue(!MascotFrames.due(last = 1_000L, now = 1_016L))
        assertTrue(MascotFrames.due(last = 1_000L, now = 1_033L))
        // 60, 90 and 120 Hz frames in: about 30 poses a second out (one in 2, 3 or 4).
        for ((hz, step) in listOf(60 to 16.667, 90 to 11.111, 120 to 8.333)) {
            var last = -1L; var drawn = 0
            var x = 0.0
            while (x < 1_000.0) { val t = x.toLong(); if (MascotFrames.due(last, t)) { drawn++; last = t }; x += step }
            assertTrue("$hz Hz: drawn $drawn", drawn in 28..31)
        }
        assertTrue("the mascot loop goes through the 30 fps gate", src("Mascots.kt").contains("MascotFrames.due("))
        // Review 0.1.4 R1: the outline is built once per size, not per frame: the real modifier call, comments stripped,
        // builds the cache and only draws from it.
        val code = src("Mascots.kt").replace(Regex("(?s)/\\*.*?\\*/"), "").replace(Regex("//[^\n]*"), "")
        assertTrue("drawWithCache", Regex("\\.drawWithCache\\s*\\{\\s*val cache = mascotCache\\(").containsMatchIn(code))
        assertTrue("draws from the cache", Regex("onDrawBehind\\s*\\{\\s*drawMascotWith\\(cache").containsMatchIn(code))
    }

    @Test fun theOutfitTheyChoseSitsOnTheNewShapes() {
        assertTrue(!FlatKit.drawsOutfit(com.jarves.mh.outlaw.agents.AgentOutfit()))
        assertTrue(FlatKit.drawsOutfit(com.jarves.mh.outlaw.agents.AgentOutfit(hat = com.jarves.mh.outlaw.agents.OutfitHat.CAP)))
        AgentMascot.entries.forEach { k ->
            assertEquals(k.name, mascotShares(k).second, MascotOutfitGeometry.headTop(k, null), 0f)
            assertEquals(k.name, mascotShares(k).third, MascotOutfitGeometry.bodyBottom(k), 0f)
        }
    }

    @Test fun talkBackSaysWhatItDoesInEveryLanguage() {
        assertEquals(MascotMood.entries.size, MascotMood.entries.map { moodLabelRes(it) }.toSet().size)
        assertTrue("no internal mood name read aloud", !src("Mascots.kt").contains("stateDescription = mood.name"))
        listOf("values", "values-fr", "values-ar", "values-es", "values-hi", "values-ru", "values-zh").forEach { d ->
            val xml = File("src/main/res/$d/strings_o14m.xml").readText()
            listOf("idle", "thinking", "working", "done", "needs_you", "error").forEach { k -> assertTrue("$d $k", xml.contains("name=\"o14m_mood_$k\"")) }
        }
    }

    @Test fun drawnInCodeNoBitmaps() {
        listOf("Mascots.kt", "FlatKit.kt", "FlatAvatar.kt", "ClayShapes.kt").forEach { f ->
            val s = src(f)
            assertTrue("$f draws, no images", !s.contains("ImageBitmap") && !s.contains("painterResource") && !s.contains("R.drawable"))
        }
    }
}
