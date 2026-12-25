package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one downgrade rule, exactly: p90 > 16.6 ms in 2 consecutive 3 s windows → one tier down for the session. */
class FrameTimeGovernorTest {
    private val g = FrameTimeGovernor()

    /** Feeds [ms] of frames every 16 ms from [startMs]; returns the times the rule fired. */
    private fun run(startMs: Long, ms: Long, frame: (Int) -> Float, visible: Boolean = true): List<Long> {
        val fired = mutableListOf<Long>()
        var t = startMs; var i = 0
        while (t < startMs + ms) { if (g.onFrame(t, frame(i), visible)) fired += t; t += 16; i++ }
        return fired
    }

    @Test fun constantsAreTheTokens() {
        assertEquals(16.6f, g.budgetMs, 0f); assertEquals(3_000L, g.windowMs); assertEquals(2, g.windows)
        assertEquals(OutlawGlass.FRAME_BUDGET_MS, g.budgetMs, 0f)
    }

    @Test fun twoConsecutiveSlowWindowsFireOnceAtTheStartOfTheThird() {
        val fired = run(0, 6_100, { 20f })
        assertEquals(listOf(6_000L), fired)
    }

    @Test fun oneSlowWindowIsNotEnough() {
        assertTrue(run(0, 3_000, { 20f }).isEmpty())
        assertTrue(run(3_000, 3_100, { 10f }).isEmpty())
        assertEquals(0, g.consecutiveBreaches)
    }

    @Test fun exactly16_6IsNotABreach() {
        assertTrue(run(0, 9_100, { 16.6f }).isEmpty())
    }

    @Test fun p90NotMean() {
        // 85 % fast + 15 % very slow: mean 13.6 ms but p90 is slow → breach
        assertEquals(listOf(6_000L), run(0, 6_100, { if (it % 20 < 3) 40f else 9f }))
        g.reset()
        // 95 % fast + 5 % very slow: p90 fast → no breach
        assertTrue(run(0, 9_100, { if (it % 20 == 0) 60f else 9f }).isEmpty())
    }

    @Test fun slowFastSlowDoesNotFire() {
        val fired = run(0, 3_000, { 20f }) + run(3_000, 3_000, { 10f }) + run(6_000, 3_000, { 20f }) + run(9_000, 100, { 10f })
        assertTrue(fired.isEmpty())
    }

    @Test fun framesWithoutGlassAreIgnoredAndAGapBreaksTheStreak() {
        run(0, 3_000, { 20f })
        run(3_000, 4_000, { 50f }, visible = false) // glass off screen: ignored
        // next glass frame closes window 1 (breach) but a whole window passed without glass: streak reset
        val fired = run(7_000, 3_100, { 20f })
        assertTrue(fired.isEmpty())
        assertEquals(1, g.consecutiveBreaches)
    }

    @Test fun afterFiringItNeedsTwoMoreWindows() {
        assertEquals(listOf(6_000L, 12_000L), run(0, 12_100, { 25f }))
    }

    @Test fun aSparseWindowNeverBreaches() {
        // an idle screen: 3 slow frames (screen openings, IME) per 3 s window, in 2 consecutive windows
        val fired = mutableListOf<Long>()
        for (w in 0 until 3) for (k in 0 until 3) {
            val ts = w * 3_000L + k * 900L
            if (g.onFrame(ts, 40f, glassVisible = true)) fired += ts
        }
        assertTrue(fired.isEmpty())
        assertEquals(0, g.consecutiveBreaches)
        assertEquals(40f, g.lastWindowP90, 0f) // still measured, just not judged
        // a dense slow window right after counts from zero: closing it gives a streak of 1, no fire
        assertTrue(run(9_000, 3_000, { 20f }).isEmpty())
        assertFalse(g.onFrame(12_000, 20f, glassVisible = true))
        assertEquals(1, g.consecutiveBreaches)
        assertEquals(20f, g.lastWindowP90, 0f)
        assertEquals(30, FrameTimeGovernor.MIN_FRAMES_PER_WINDOW)
    }

    @Test fun aSlowSparseWindowStillBreaches() {
        // sustained severe jank: 20 frames of 120 ms per 3 s window (< 30 frames, but 2.4 s of frame time)
        val fired = mutableListOf<Long>()
        for (w in 0 until 3) for (k in 0 until 20) {
            val ts = w * 3_000L + k * 150L
            if (g.onFrame(ts, 120f, glassVisible = true)) fired += ts
            if (w == 2) break // the first frame of window 3 closes window 2
        }
        assertEquals(listOf(6_000L), fired)
    }

    @Test fun sessionCapOnlyGoesDown() {
        val cap = GlassSessionCap()
        assertEquals(GlassTier.B_BLUR, cap.downgradeFrom(GlassTier.A_LENS))
        assertEquals(GlassTier.C_LOOK, cap.downgradeFrom(GlassTier.B_BLUR))
        // a stale report from a richer tier never raises the floor
        assertEquals(GlassTier.C_LOOK, cap.downgradeFrom(GlassTier.A_LENS))
        assertEquals(listOf(GlassTier.B_BLUR, GlassTier.C_LOOK), cap.downgrades)
        assertFalse(cap.cap == GlassTier.A_LENS)
    }

    /** INT1 (REVIEW_M3 nit 1): the busy rule's boundary - 20 x 75 ms fill exactly half a window (judged), 20 x 74 ms do not. */
    private fun sparseWindows(frameMs: Float): List<Long> {
        val gov = FrameTimeGovernor(); val fired = mutableListOf<Long>()
        for (w in 0 until 2) for (k in 0 until 20) { val t = w * 3_000L + k * 140L; if (gov.onFrame(t, frameMs, true)) fired += t }
        if (gov.onFrame(6_000L, frameMs, true)) fired += 6_000L
        return fired
    }

    @Test fun busyRuleBoundaryExactlyHalfAWindowIsJudged() {
        assertEquals(listOf(6_000L), sparseWindows(75f))
        assertTrue(sparseWindows(74f).isEmpty())
    }
}
