package com.jarves.mh.ui.agents

import com.jarves.mh.outlaw.agents.AgentMascot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** OUTLAW 0.2.0 mascot animations (AN1–AN8): the pure curves and the brain, on a fake clock. */
class MascotAnim020Test {
    private val t0 = 1_000_000L

    @Test fun an1MorphKeepsTheOldEyesUntilTheMiddleThenTheNewOnes() {
        val b = MascotBrain(AgentMascot.JULES, 3)
        for (t in 0L..2_000L step 33L) b.tick(t0 + t, MascotMood.IDLE, false)
        val at = t0 + 2_000L
        b.tick(at, MascotMood.DONE, false)
        val early = b.tick(at + 60L, MascotMood.DONE, false)
        assertEquals(MascotMood.IDLE, early.eyesMood)
        assertEquals("no « ^^ » before the middle", 0f, early.squint, 0f)
        val mid = b.tick(at + 130L, MascotMood.DONE, false)
        assertTrue("eyes narrow at the middle", mid.eyeOpen < 0.3f)
        val late = b.tick(at + 300L, MascotMood.DONE, false)
        assertNull(late.eyesMood)
        assertEquals(1f, late.squint, 0f)
        assertEquals(0f, MascotBrain.morphAmount(0f), 0f)
        assertEquals(0.85f, MascotBrain.morphAmount(MascotBrain.MORPH_HALF_MS), 1e-4f)
        assertEquals(0f, MascotBrain.morphAmount(2f * MascotBrain.MORPH_HALF_MS), 0f)
    }

    @Test fun aMascotFirstShownInAMoodDoesNotMorph() {
        val b = MascotBrain(AgentMascot.OPAL, 5)
        val first = b.tick(t0, MascotMood.NEEDS_YOU, false)
        assertNull(first.eyesMood)
        assertTrue(first.eyeScale > 1f)
    }

    @Test fun an2HopCrouchesStretchesLandsAndSettles() {
        val (l0, x0, y0) = MascotBrain.hopShape(100f)
        assertTrue(y0 < 0.92f && x0 > 1.05f && l0 == 0f)
        val (l1, x1, y1) = MascotBrain.hopShape(160f)
        assertTrue("stretched at take-off", y1 > 1.05f && x1 < 0.97f && l1 > 0f)
        val top = MascotBrain.hopShape(320f)
        assertEquals(0.16f, top.first, 0.005f)
        val land = MascotBrain.hopShape(590f)
        assertTrue("squashed on landing", land.third < 0.92f && land.second > 1.05f)
        assertEquals(Triple(0f, 1f, 1f), MascotBrain.hopShape(MascotBrain.HOP_MS))
    }

    @Test fun an3ThreeBlinks() {
        assertEquals(MascotBrain.BlinkKind.SINGLE, MascotBrain.blinkKindFor(0.1f))
        assertEquals(MascotBrain.BlinkKind.DOUBLE, MascotBrain.blinkKindFor(0.7f))
        assertEquals(MascotBrain.BlinkKind.SLOW, MascotBrain.blinkKindFor(0.95f))
        assertEquals(1f, MascotBrain.blinkAmountOf(200f, MascotBrain.BlinkKind.SLOW), 0f)
        assertEquals(0f, MascotBrain.blinkAmountOf(200f, MascotBrain.BlinkKind.SINGLE), 0f)
        assertTrue(MascotBrain.blinkAmountOf(300f, MascotBrain.BlinkKind.DOUBLE) > 0.5f)
        assertEquals(0f, MascotBrain.blinkAmountOf(600f, MascotBrain.BlinkKind.SLOW), 0f)
        // Over a long run the brain uses all three.
        val kinds = (0 until 2_000).map { MascotBrain.blinkKindFor(it / 2_000f) }.toSet()
        assertEquals(3, kinds.size)
    }

    @Test fun an5TapSquishesThenBouncesWithHappyEyes() {
        val b = MascotBrain(AgentMascot.OPAL, 5)
        for (t in 0L..1_000L step 33L) b.tick(t0 + t, MascotMood.IDLE, false)
        b.tap(t0 + 1_000L)
        val p = b.tick(t0 + 1_320L, MascotMood.IDLE, false)
        assertEquals(1f, p.squint, 0f)
        assertTrue("bounces", p.lift > 0.04f)
    }

    @Test fun an6An8ArrivalTurnsOnceAndPops() {
        assertEquals(0f, MascotArrival.spin(0f), 0f)
        assertEquals(0f, MascotArrival.spin(MascotArrival.ARRIVAL_MS), 0f)
        var last = -1f
        for (t in 1..599 step 10) { val s = MascotArrival.spin(t.toFloat()); assertTrue(s >= last); last = s }
        assertEquals(0.9f, MascotArrival.scale(0f), 1e-4f)
        assertEquals(1.025f, (0..600).maxOf { MascotArrival.scale(it.toFloat()) }, 1e-3f)
        assertEquals(1f, MascotArrival.scale(MascotArrival.ARRIVAL_MS), 0f)
        MascotArrival.fresh("a1")
        assertTrue(MascotArrival.take("a1"))
        assertTrue("only once", !MascotArrival.take("a1"))
    }

    @Test fun reducedMotionIsStillAcrossMoods() {
        val b = MascotBrain(AgentMascot.STITCH, 9)
        val a = b.tick(t0, MascotMood.IDLE, reduced = true, blinkWhenReduced = false)
        val d = b.tick(t0 + 100L, MascotMood.DONE, reduced = true, blinkWhenReduced = false)
        val d2 = b.tick(t0 + 400L, MascotMood.DONE, reduced = true, blinkWhenReduced = false)
        assertEquals(1f, a.sy, 0f); assertEquals(0f, a.lift, 0f)
        assertEquals("no hop, no morph", d, d2)
        assertEquals(0f, d.lift, 0f)
    }

    @Test fun wiringFrameCapOffScreenTypingAndArrival() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        fun src(p: String) = File(main, "java/com/jarves/mh/ui/$p").readText()
        val mascot = src("agents/Mascots.kt")
        assertTrue("stops off-screen", mascot.contains("boundsInWindow()") && mascot.contains("snapshotFlow { onScreen.value }.first { it }"))
        assertTrue("30 fps", mascot.contains("MascotFrames.due(drawnAt, now)") && src("agents/MascotArrival.kt").contains("MascotFrames.due(drawnAt, now)"))
        assertTrue("arrival read in the draw phase only", src("agents/MascotArrival.kt").contains("graphicsLayer {"))
        val chat = src("ChatScreen.kt")
        assertTrue("eyes follow the caret", chat.contains("typingGaze.glance(fieldOrigin[0] + layout.getCursorRect(at).center)"))
        assertTrue("the chat sees the finger", src("WorkspaceScreen.kt").contains("MascotGazeHost(Modifier.fillMaxSize())"))
        assertTrue("header swap", src("ChatPolishB2.kt").contains("arrivalPop(agent.id)"))
        assertTrue("new agent", src("myagents/MyAgentsHost.kt").contains("MascotArrival.fresh(created.id)") && src("myagents/AgentPageV25.kt").contains("playOnStart = arrives"))
    }
}
