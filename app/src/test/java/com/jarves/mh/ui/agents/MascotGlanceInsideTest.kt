package com.jarves.mh.ui.agents

import android.graphics.Region
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidPath
import com.jarves.mh.outlaw.agents.AgentMascot
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.0 (root steer, 0.1.4 leftover): Jules's left eye poked past the blob's edge in the working pose at 110 dp. In the
 * glancing (working) eyes, every built-in mascot keeps both eyes inside its own outline — at the page's 110 dp and the
 * list's 44 dp, left-to-right and Arabic, whatever the pose's sideways nudge.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MascotGlanceInsideTest {
    @Test fun theGlancingEyesStayInsideEveryMascot() {
        val density = 2.625f
        val bad = mutableListOf<String>()
        for (dp in listOf(110f, 44f)) for (kind in AgentMascot.entries) for (rtl in listOf(false, true)) for (nudge in listOf(-1f, 0f, 1f)) {
            val s = dp * density
            val fig = mascotCache(kind, s, s, density, dark = false, rtl = rtl).figure
            val small = FlatKit.eyeBoost(dp) > 1f
            val boost = FlatKit.eyeBoost(dp)
            val mirror = if (rtl) -1f else 1f
            val w = s * 0.11f * boost * fig.eyeW
            val h = s * 0.20f * boost * fig.eyeH * (if (small) 0.82f else 0.92f)
            val gap = s * 0.205f * boost * fig.gapK
            val base = Offset(fig.face.x + mirror * nudge * s * 0.05f, fig.face.y)
            val g = lookAsideCenter(fig, base, mirror, small, gap, w, h)
            val region = Region().apply {
                val b = fig.outline.getBounds()
                setPath(fig.outline.asAndroidPath(), Region(b.left.toInt() - 2, b.top.toInt() - 2, b.right.toInt() + 2, b.bottom.toInt() + 2))
            }
            for (side in listOf(-1f, 1f)) {
                val c = Offset(g.x + side * gap / 2f, g.y)
                // Edges and the rounded corners (where Jules's tapering blob used to cut the left eye).
                listOf(Offset(c.x - w / 2f, c.y), Offset(c.x + w / 2f, c.y), Offset(c.x, c.y - h / 2f), Offset(c.x, c.y + h / 2f),
                    Offset(c.x - w * 0.4f, c.y + h * 0.4f), Offset(c.x + w * 0.4f, c.y + h * 0.4f), Offset(c.x - w * 0.4f, c.y - h * 0.4f), Offset(c.x + w * 0.4f, c.y - h * 0.4f)).forEach { p ->
                    if (!region.contains(p.x.toInt(), p.y.toInt())) bad += "$kind ${dp}dp rtl=$rtl nudge=$nudge eye=$side at (${p.x.toInt()},${p.y.toInt()})"
                }
            }
        }
        assertTrue("eyes outside the body: $bad", bad.isEmpty())
    }

    // 0.2.0 (root steer, 0.1.4 leftover): under reduced motion the mascot sleeps until its next blink — no frame clock
    // ticking in between — and the sleep is never shorter than one frame.
    @Test fun reducedMotionSleepsUntilTheNextBlink() {
        val brain = MascotBrain(AgentMascot.entries.first(), 7)
        brain.tick(1_000L, MascotMood.IDLE, reduced = true)
        val wait = brain.msUntilNextBlink(1_000L)
        assertTrue("first blink 0.6–3.6 s away (was $wait)", wait in 600L..3_600L)
        assertTrue(brain.msUntilNextBlink(1_000L + wait + 5_000L) >= MascotFrames.FRAME_MS)
        val loop = java.io.File(listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }, "com/jarves/mh/ui/agents/Mascots.kt").readText()
        assertTrue(loop.contains("if (reduced && pose.eyeOpen >= 1f) kotlinx.coroutines.delay(brain.msUntilNextBlink(frameAt))"))
    }
}
